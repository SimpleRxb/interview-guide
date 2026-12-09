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
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registry for managing and caching LLM providers.
 * 每类模型（ProviderKind）通过 llm_active_binding 指针选出当前生效的接入点，客户端按该接入点构建并缓存。
 */
@Component
@Slf4j
public class LlmProviderRegistry {

    private final LlmProviderProperties properties;
    private final Map<String, ChatClient> clientCache = new ConcurrentHashMap<>();
    private final Map<String, OpenAiChatModel> chatModelCache = new ConcurrentHashMap<>();
    private final Map<String, EmbeddingModel> embeddingModelCache = new ConcurrentHashMap<>();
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

    /** 无持久层的轻量构造器，供连通性/路径类测试直接验证客户端构建。 */
    public LlmProviderRegistry(KindConfigCodec configCodec,
                               ToolCallingManager toolCallingManager,
                               ObservationRegistry observationRegistry,
                               ToolCallback interviewSkillsToolCallback) {
        this(null, null, null, null, configCodec, toolCallingManager, observationRegistry,
            interviewSkillsToolCallback);
    }

    /**
     * 清空缓存，重新加载所有 provider。
     */
    public void reload() {
        int size = clientCache.size() + chatModelCache.size() + embeddingModelCache.size();
        clientCache.clear();
        chatModelCache.clear();
        embeddingModelCache.clear();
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
        Long bindingId = bindingRepository.findByKind(kind)
            .map(LlmActiveBindingEntity::getBindingId)
            .orElse(null);
        if (bindingId == null) {
            return Optional.empty();
        }
        return providerRepository.findById(bindingId)
            .filter(row -> row.getKind() == kind)
            .filter(row -> !isBlank(row.getBaseUrl()))
            .filter(row -> hasUsableCredential(row))
            .map(this::toResolved);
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
            encryptionService.decrypt(row.getApiKeyNonce(), row.getApiKeyCiphertext()),
            configCodec.parse(row.getKind(), row.getConfig()),
            row.getUpdatedAt()
        );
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
