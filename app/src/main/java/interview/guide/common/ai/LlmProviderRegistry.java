package interview.guide.common.ai;

import com.openai.client.OpenAIClient;
import interview.guide.common.config.LlmProviderProperties;
import interview.guide.common.config.LlmProviderProperties.AdvisorConfig;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.llmprovider.model.ChatConfig;
import interview.guide.modules.llmprovider.model.EmbeddingConfig;
import interview.guide.modules.llmprovider.model.KindConfig;
import interview.guide.modules.llmprovider.model.KindConfigCodec;
import interview.guide.modules.llmprovider.model.LlmActiveBindingEntity;
import interview.guide.modules.llmprovider.model.LlmProviderEntity;
import interview.guide.modules.llmprovider.model.ModelProviderCatalog;
import interview.guide.modules.llmprovider.model.ProviderCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import interview.guide.modules.llmprovider.repository.LlmActiveBindingRepository;
import interview.guide.modules.llmprovider.repository.LlmProviderRepository;
import interview.guide.modules.llmprovider.service.ApiKeyEncryptionService;
import io.micrometer.observation.ObservationRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.client.advisor.SafeGuardAdvisor;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registry for managing and caching LLM providers.
 * 每类模型（ProviderKind）通过 llm_active_binding 指针选出当前生效的接入点，客户端按该接入点构建并缓存。
 */
@Component
@Slf4j
public class LlmProviderRegistry {

    /**
     * 本地推理厂商（Ollama / LM Studio）不需要 API Key，但 openai-java 的
     * {@code BearerTokenCredential.create(token)} 与连通性探测头都拿的是非空参数，
     * null 会直接 NPE。统一用占位符顶替：这类服务端忽略 Authorization 头。
     */
    public static final String KEYLESS_API_KEY = "not-required";

    /** null 或空白明文 key 归一为占位符，避免 null 传进 SDK 凭证。 */
    public static String normalizeApiKey(String apiKey) {
        return (apiKey == null || apiKey.isBlank()) ? KEYLESS_API_KEY : apiKey;
    }

    private final LlmProviderProperties properties;
    private final Map<String, ChatClient> clientCache = new ConcurrentHashMap<>();
    private final Map<String, OpenAiChatModel> chatModelCache = new ConcurrentHashMap<>();
    private final Map<String, EmbeddingModel> embeddingModelCache = new ConcurrentHashMap<>();
    /** 按 kind 缓存已解析的生效配置，键取自激活指针，命中时不再读 provider 行、解密、解析 JSON。 */
    private final Map<ProviderKind, ResolvedSnapshot> resolvedCache = new ConcurrentHashMap<>();
    private final LlmProviderRepository providerRepository;
    private final LlmActiveBindingRepository bindingRepository;
    private final ApiKeyEncryptionService encryptionService;
    private final KindConfigCodec configCodec;

    private final ToolCallingManager toolCallingManager;
    private final ObservationRegistry observationRegistry;
    private final ToolCallback interviewSkillsToolCallback;

    @Autowired
    public LlmProviderRegistry(
            LlmProviderProperties properties,
            LlmProviderRepository providerRepository,
            LlmActiveBindingRepository bindingRepository,
            ApiKeyEncryptionService encryptionService,
            KindConfigCodec configCodec,
            @Autowired(required = false) ToolCallingManager toolCallingManager,
            @Autowired(required = false) ObservationRegistry observationRegistry,
            @Autowired(required = false) @Qualifier("interviewSkillsToolCallback") ToolCallback interviewSkillsToolCallback) {
        this.properties = properties;
        this.providerRepository = providerRepository;
        this.bindingRepository = bindingRepository;
        this.encryptionService = encryptionService;
        this.configCodec = configCodec;
        this.toolCallingManager = toolCallingManager;
        this.observationRegistry = observationRegistry;
        this.interviewSkillsToolCallback = interviewSkillsToolCallback;
    }

    /**
     * 清空缓存，重新加载所有 provider。
     * 写路径在事务提交后调用它，这也是"行被编辑但指针没动"时解析缓存唯一的失效时机。
     */
    public void reload() {
        int size = clientCache.size() + chatModelCache.size() + embeddingModelCache.size()
            + resolvedCache.size();
        clientCache.clear();
        chatModelCache.clear();
        embeddingModelCache.clear();
        resolvedCache.clear();
        log.info("[LlmProviderRegistry] Cache cleared ({} entries). Next access will re-create clients.", size);
    }

    /** 解析某类型当前生效的配置；未配置抛 AI_NOT_CONFIGURED，由入口守卫与调用点共用。 */
    public ResolvedConfig requireActive(ProviderKind kind) {
        return findActive(kind).orElseThrow(() -> new BusinessException(ErrorCode.AI_NOT_CONFIGURED,
            "尚未配置" + kind.label() + "服务，请先在设置页完成配置"));
    }

    public Optional<ResolvedConfig> findActive(ProviderKind kind) {
        if (providerRepository == null || bindingRepository == null || encryptionService == null) {
            return Optional.empty();
        }
        LlmActiveBindingEntity pointer = bindingRepository.findByKind(kind).orElse(null);
        Long bindingId = pointer == null ? null : pointer.getBindingId();
        if (bindingId == null) {
            resolvedCache.remove(kind);
            return Optional.empty();
        }
        LocalDateTime pointerUpdatedAt = pointer.getUpdatedAt();
        ResolvedSnapshot cached = resolvedCache.get(kind);
        if (cached != null && cached.matches(bindingId, pointerUpdatedAt)) {
            return Optional.of(cached.resolved());
        }
        Optional<ResolvedConfig> resolved = providerRepository.findById(bindingId)
            .flatMap(row -> resolveIfUsable(kind, row));
        resolved.ifPresent(config -> resolvedCache.put(kind,
            new ResolvedSnapshot(bindingId, pointerUpdatedAt, config)));
        return resolved;
    }

    /**
     * 行级判据：kind 一致、baseUrl 非空、凭据可用。{@code findActive} 与 {@code activate}
     * 启用前的自检共用，保证不会出现"设置页显示已启用、调用时抛 7006"。
     */
    public Optional<ResolvedConfig> resolveIfUsable(ProviderKind kind, LlmProviderEntity row) {
        if (row == null || row.getKind() != kind || isBlank(row.getBaseUrl())
            || !hasUsableCredential(row)) {
            return Optional.empty();
        }
        return Optional.of(toResolved(row));
    }

    private boolean hasUsableCredential(LlmProviderEntity row) {
        if (row.getApiKeyCiphertext() != null) {
            return true;
        }
        return !ModelProviderCatalog.requiresApiKey(row.getProvider());
    }

    private ResolvedConfig toResolved(LlmProviderEntity row) {
        return new ResolvedConfig(
            row.getId(),
            row.getProvider(),
            row.getName(),
            row.getBaseUrl(),
            normalizeApiKey(encryptionService.decrypt(row.getApiKeyNonce(), row.getApiKeyCiphertext())),
            configCodec.parse(row.getKind(), row.getConfig()),
            row.getUpdatedAt()
        );
    }

    /** 指针快照：binding_id 与指针行的 updated_at 都不变，才认为生效配置没变。 */
    private record ResolvedSnapshot(Long bindingId, LocalDateTime bindingUpdatedAt,
                                    ResolvedConfig resolved) {

        private boolean matches(Long currentBindingId, LocalDateTime currentUpdatedAt) {
            return Objects.equals(bindingId, currentBindingId)
                && Objects.equals(bindingUpdatedAt, currentUpdatedAt);
        }
    }

    public record ResolvedConfig(
        Long id,
        ProviderCode provider,
        String name,
        String baseUrl,
        String apiKey,
        KindConfig config,
        LocalDateTime updatedAt
    ) {
        /** 记录可能被写进日志，明文 key 一律不落 toString。 */
        @Override
        public String toString() {
            return "ResolvedConfig{id=" + id + ", provider=" + provider + ", name=" + name
                + ", baseUrl=" + baseUrl + ", apiKey=" + (apiKey == null ? null : "***")
                + ", config=" + config + ", updatedAt=" + updatedAt + "}";
        }
    }

    /** 生效对话配置的 ChatClient（带 SkillsTool 与默认 Advisor）。 */
    public ChatClient getChatClient() {
        ResolvedConfig config = requireActive(ProviderKind.CHAT);
        return clientCache.computeIfAbsent(clientKey(ProviderKind.CHAT, config),
            key -> createChatClient(config));
    }

    /** 不带工具回调的 ChatClient，用于结构化输出与知识库查询。 */
    public ChatClient getPlainChatClient() {
        ResolvedConfig config = requireActive(ProviderKind.CHAT);
        return clientCache.computeIfAbsent(clientKey(ProviderKind.CHAT, config) + ":plain",
            key -> createPlainChatClient(config));
    }

    /** 语音面试专用：SkillsTool + 流式 ToolCallAdvisor，不挂 Memory。 */
    public ChatClient getVoiceChatClient() {
        ResolvedConfig config = requireActive(ProviderKind.CHAT);
        return clientCache.computeIfAbsent(clientKey(ProviderKind.CHAT, config) + ":voice",
            key -> createVoiceChatClient(config));
    }

    public EmbeddingModel getEmbeddingModel() {
        ResolvedConfig config = requireActive(ProviderKind.EMBEDDING);
        return embeddingModelCache.computeIfAbsent(clientKey(ProviderKind.EMBEDDING, config),
            key -> createEmbeddingModel(config));
    }

    /**
     * 缓存键含 updatedAt：改配置或删后重建同 id 的行都会换键，
     * 否则旧 baseUrl / key 会一直留在客户端里。
     */
    private String clientKey(ProviderKind kind, ResolvedConfig config) {
        return kind.name() + ":" + config.id() + "@" + config.updatedAt();
    }

    /** @deprecated 用无参重载，激活指针决定用哪个接入点。 */
    @Deprecated(forRemoval = true)
    public ChatClient getChatClient(String ignored) {
        return getChatClient();
    }

    @Deprecated(forRemoval = true)
    public ChatClient getDefaultChatClient() {
        return getChatClient();
    }

    @Deprecated(forRemoval = true)
    public ChatClient getChatClientOrDefault(String ignored) {
        return getChatClient();
    }

    @Deprecated(forRemoval = true)
    public ChatClient getPlainChatClient(String ignored) {
        return getPlainChatClient();
    }

    @Deprecated(forRemoval = true)
    public ChatClient getVoiceChatClient(String ignored) {
        return getVoiceChatClient();
    }

    @Deprecated(forRemoval = true)
    public EmbeddingModel getEmbeddingModel(String ignored) {
        return getEmbeddingModel();
    }

    @Deprecated(forRemoval = true)
    public EmbeddingModel getDefaultEmbeddingModel() {
        return getEmbeddingModel();
    }

    private ChatClient createChatClient(ResolvedConfig config) {
        OpenAiChatModel chatModel = getChatModel(config);

        ChatClient.Builder builder = ChatClient.builder(chatModel);
        if (interviewSkillsToolCallback != null) {
            builder.defaultTools(interviewSkillsToolCallback);
        }
        List<Advisor> advisors = buildDefaultAdvisors();
        if (!advisors.isEmpty()) {
            builder.defaultAdvisors(advisors);
            log.info("[LlmProviderRegistry] Applied {} advisors for provider {}",
                advisors.size(), config.name());
        }

        return builder.build();
    }

    private ChatClient createPlainChatClient(ResolvedConfig config) {
        OpenAiChatModel chatModel = getChatModel(config);
        ChatClient.Builder builder = ChatClient.builder(chatModel);
        buildSafeGuardAdvisor().ifPresent(advisor -> builder.defaultAdvisors(List.of(advisor)));
        log.info("[LlmProviderRegistry] Created plain ChatClient (no tools) for {}", config.name());
        return builder.build();
    }

    private ChatClient createVoiceChatClient(ResolvedConfig config) {
        OpenAiChatModel chatModel = getChatModel(config);

        ChatClient.Builder builder = ChatClient.builder(chatModel);
        if (interviewSkillsToolCallback != null) {
            builder.defaultTools(interviewSkillsToolCallback);
        }
        List<Advisor> advisors = new ArrayList<>();
        if (toolCallingManager != null) {
            advisors.add(buildToolCallAdvisor(true));
        }
        buildSafeGuardAdvisor().ifPresent(advisors::add);
        if (!advisors.isEmpty()) {
            builder.defaultAdvisors(advisors);
        }
        log.info("[LlmProviderRegistry] Created voice ChatClient (SkillsTool + streaming ToolCall) for {}",
            config.name());
        return builder.build();
    }

    private OpenAiChatModel getChatModel(ResolvedConfig config) {
        return chatModelCache.computeIfAbsent(clientKey(ProviderKind.CHAT, config),
            key -> buildChatModel(config));
    }

    private OpenAiChatModel buildChatModel(ResolvedConfig config) {
        ChatConfig chat = (ChatConfig) config.config();
        log.info("[LlmProviderRegistry] Building ChatModel - name: {}, BaseUrl: {}, Model: {}",
                 config.name(), config.baseUrl(), chat.model());

        OpenAIClient openAiClient = ApiPathResolver.buildOpenAiClient(config.baseUrl(), config.apiKey());

        OpenAiChatOptions options = OpenAiChatOptions.builder()
                .model(chat.model())
                .temperature(chat.temperature() != null ? chat.temperature() : 0.2)
                .build();

        return OpenAiChatModel.builder()
            .openAiClient(openAiClient)
            .openAiClientAsync(openAiClient.async())
            .options(options)
            .observationRegistry(observationRegistry != null ? observationRegistry : ObservationRegistry.NOOP)
            .build();
    }

    private EmbeddingModel createEmbeddingModel(ResolvedConfig config) {
        EmbeddingConfig embedding = (EmbeddingConfig) config.config();
        log.info("[LlmProviderRegistry] Building EmbeddingModel - name: {}, BaseUrl: {}, Model: {}",
            config.name(), config.baseUrl(), embedding.model());

        OpenAIClient openAiClient = ApiPathResolver.buildOpenAiClient(config.baseUrl(), config.apiKey());
        OpenAiEmbeddingOptions options = OpenAiEmbeddingOptions.builder()
            .model(embedding.model())
            .dimensions(embedding.dimensions())
            .build();

        return OpenAiEmbeddingModel.builder()
            .openAiClient(openAiClient)
            .metadataMode(MetadataMode.EMBED)
            .options(options)
            .observationRegistry(observationRegistry != null ? observationRegistry : ObservationRegistry.NOOP)
            .build();
    }

    private List<Advisor> buildDefaultAdvisors() {
        AdvisorConfig config = properties == null ? null : properties.getAdvisors();
        if (config == null || !config.isEnabled()) {
            return List.of();
        }

        List<Advisor> advisors = new ArrayList<>();

        if (config.isToolCallEnabled()) {
            if (toolCallingManager != null) {
                advisors.add(buildToolCallAdvisor(config.isToolCallConversationHistoryEnabled()));
            } else {
                log.warn("[LlmProviderRegistry] ToolCallAdvisor skipped: ToolCallingManager unavailable");
            }
        }

        if (config.isMessageChatMemoryEnabled()) {
            int maxMessages = Math.max(20, config.getMessageChatMemoryMaxMessages());
            MessageChatMemoryAdvisor memoryAdvisor = MessageChatMemoryAdvisor.builder(
                MessageWindowChatMemory.builder()
                    .maxMessages(maxMessages)
                    .build()
            ).build();
            advisors.add(memoryAdvisor);
        }

        if (config.isSimpleLoggerEnabled()) {
            advisors.add(new SimpleLoggerAdvisor());
        }

        buildSafeGuardAdvisor().ifPresent(advisors::add);

        return advisors;
    }

    private ToolCallingAdvisor buildToolCallAdvisor(boolean conversationHistoryEnabled) {
        return ToolCallingAdvisor.builder()
            .toolCallingManager(toolCallingManager)
            .conversationHistoryEnabled(conversationHistoryEnabled)
            .build();
    }

    private Optional<SafeGuardAdvisor> buildSafeGuardAdvisor() {
        AdvisorConfig config = properties == null ? null : properties.getAdvisors();
        if (config == null || !config.isSafeguardEnabled()) {
            return Optional.empty();
        }
        SafeGuardAdvisor advisor = SafeGuardAdvisor.builder()
            .sensitiveWords(config.getSafeguardWords())
            .failureResponse("抱歉，我只能协助面试相关的任务。")
            .order(100)
            .build();
        return Optional.of(advisor);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
