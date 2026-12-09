package interview.guide.modules.llmprovider.service;

import interview.guide.common.ai.ApiPathResolver;
import interview.guide.common.ai.LlmProviderRegistry;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.llmprovider.dto.ActivateRequest;
import interview.guide.modules.llmprovider.dto.AiStatusResponse;
import interview.guide.modules.llmprovider.dto.KindStatus;
import interview.guide.modules.llmprovider.dto.ProviderConfigDTO;
import interview.guide.modules.llmprovider.dto.ProviderTestResult;
import interview.guide.modules.llmprovider.dto.SaveProviderConfigRequest;
import interview.guide.modules.llmprovider.dto.UpdateProviderConfigRequest;
import interview.guide.modules.llmprovider.dto.VendorTemplateDTO;
import interview.guide.modules.llmprovider.model.AsrConfig;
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
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.Socket;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.InetAddressFilter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 模型接入点的配置管理：按类型（kind）增删改查，用激活指针决定当前生效的接入点。
 * 配置只落库，不再写回 application.yml / .env；客户端缓存的失效时机放在事务提交后。
 */
@Service
@Slf4j
public class LlmProviderConfigService {

  private static final Duration CONNECTIVITY_CONNECT_TIMEOUT = Duration.ofSeconds(5);
  private static final Duration CONNECTIVITY_READ_TIMEOUT = Duration.ofSeconds(10);
  private static final int SOCKET_PROBE_TIMEOUT_MS = 5000;

  private final LlmProviderRepository providerRepository;
  private final LlmActiveBindingRepository bindingRepository;
  private final ApiKeyEncryptionService encryptionService;
  private final KindConfigCodec configCodec;
  private final LlmProviderRegistry registry;
  private final ObjectMapper objectMapper;

  public LlmProviderConfigService(
      LlmProviderRepository providerRepository,
      LlmActiveBindingRepository bindingRepository,
      ApiKeyEncryptionService encryptionService,
      KindConfigCodec configCodec,
      LlmProviderRegistry registry,
      ObjectMapper objectMapper) {
    this.providerRepository = providerRepository;
    this.bindingRepository = bindingRepository;
    this.encryptionService = encryptionService;
    this.configCodec = configCodec;
    this.registry = registry;
    this.objectMapper = objectMapper;
  }

  // ===== 读 =====

  public List<ProviderConfigDTO> listConfigs() {
    List<Long> activeIds = activeBindingIds();
    return providerRepository.findAllByOrderByKindAscNameAsc().stream()
        .map(row -> toDTO(row, activeIds.contains(row.getId())))
        .toList();
  }

  public ProviderConfigDTO getConfig(Long id) {
    LlmProviderEntity row = getRowOrThrow(id);
    boolean active = bindingRepository.findByKind(row.getKind())
        .map(pointer -> id.equals(pointer.getBindingId()))
        .orElse(false);
    return toDTO(row, active);
  }

  public AiStatusResponse status() {
    return new AiStatusResponse(
        kindStatus(ProviderKind.CHAT),
        kindStatus(ProviderKind.EMBEDDING),
        kindStatus(ProviderKind.ASR),
        kindStatus(ProviderKind.TTS));
  }

  /** 判据完全复用 registry，避免出现"横幅说已配置、调用时报 7006"。 */
  private KindStatus kindStatus(ProviderKind kind) {
    return registry.findActive(kind)
        .map(resolved -> new KindStatus(true, resolved.provider().name(),
            resolved.name(), resolved.config().model()))
        .orElseGet(KindStatus::notConfigured);
  }

  public List<VendorTemplateDTO> catalog() {
    return ModelProviderCatalog.all().stream().map(VendorTemplateDTO::from).toList();
  }

  private List<Long> activeBindingIds() {
    return bindingRepository.findAll().stream()
        .map(LlmActiveBindingEntity::getBindingId)
        .filter(Objects::nonNull)
        .toList();
  }

  private ProviderConfigDTO toDTO(LlmProviderEntity row, boolean active) {
    return ProviderConfigDTO.builder()
        .id(row.getId())
        .kind(row.getKind())
        .provider(row.getProvider())
        .name(row.getName())
        .baseUrl(row.getBaseUrl())
        .maskedApiKey(maskApiKey(encryptionService.decrypt(
            row.getApiKeyNonce(), row.getApiKeyCiphertext())))
        .active(active)
        .config(configCodec.parse(row.getKind(), row.getConfig()))
        .build();
  }

  private LlmProviderEntity getRowOrThrow(Long id) {
    return providerRepository.findById(id)
        .orElseThrow(() -> new BusinessException(ErrorCode.PROVIDER_NOT_FOUND,
            "接入点不存在，id=" + id));
  }

  String maskApiKey(String apiKey) {
    if (apiKey == null) {
      return null;
    }
    if (apiKey.length() <= 6) {
      return "***";
    }
    return apiKey.substring(0, 3) + "***" + apiKey.substring(apiKey.length() - 3);
  }

  // ===== 写 =====

  @Transactional
  public Long saveConfig(SaveProviderConfigRequest request) {
    ProviderKind kind = request.kind();
    ProviderCode provider = request.provider();
    if (!ModelProviderCatalog.supports(provider, kind)) {
      throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID,
          provider + " 不支持" + kind.label() + "类型的模型");
    }
    String name = requireNonBlank(request.name(), "name");
    if (providerRepository.existsByKindAndName(kind, name)) {
      throw new BusinessException(ErrorCode.PROVIDER_ALREADY_EXISTS,
          kind.label() + "类型下名称已存在: " + name);
    }
    KindConfig config = resolveConfig(kind, request.config());

    LlmProviderEntity entity = new LlmProviderEntity();
    entity.setKind(kind);
    entity.setProvider(provider);
    entity.setName(name);
    entity.setBaseUrl(requireNonBlank(request.baseUrl(), "baseUrl"));
    applyApiKey(entity, request.apiKey(), true);
    entity.setConfig(configCodec.write(config));

    providerRepository.save(entity);
    reloadRegistryAfterCommit();
    log.info("Created provider config: id={}, kind={}, name={}", entity.getId(), kind, name);
    return entity.getId();
  }

  @Transactional
  public void updateConfig(Long id, UpdateProviderConfigRequest request) {
    LlmProviderEntity row = getRowOrThrow(id);
    if (request.name() != null) {
      String name = requireNonBlank(request.name(), "name");
      if (!name.equals(row.getName())
          && providerRepository.existsByKindAndName(row.getKind(), name)) {
        throw new BusinessException(ErrorCode.PROVIDER_ALREADY_EXISTS,
            row.getKind().label() + "类型下名称已存在: " + name);
      }
      row.setName(name);
    }
    if (request.baseUrl() != null) {
      row.setBaseUrl(requireNonBlank(request.baseUrl(), "baseUrl"));
    }
    if (request.config() != null) {
      row.setConfig(configCodec.write(resolveConfig(row.getKind(), request.config())));
    }
    if (request.apiKey() != null) {
      // 空串 = 清除已保存 key；null = 不动。前端"清除密钥"按钮依赖该语义。
      applyApiKey(row, request.apiKey(), false);
    }
    providerRepository.save(row);
    reloadRegistryAfterCommit();
    log.info("Updated provider config: id={}", id);
  }

  private void applyApiKey(LlmProviderEntity row, String apiKey, boolean rejectBlank) {
    String trimmed = apiKey == null ? null : apiKey.trim();
    if (trimmed == null || trimmed.isEmpty()) {
      if (rejectBlank && ModelProviderCatalog.requiresApiKey(row.getProvider())) {
        throw new BusinessException(ErrorCode.BAD_REQUEST,
            row.getProvider() + " 需要填写 API Key");
      }
      row.setApiKeyCiphertext(null);
      row.setApiKeyNonce(null);
      return;
    }
    ApiKeyEncryptionService.EncryptedValue encrypted = encryptionService.encrypt(trimmed);
    row.setApiKeyCiphertext(encrypted.ciphertext());
    row.setApiKeyNonce(encrypted.nonce());
  }

  private KindConfig resolveConfig(ProviderKind kind, Map<String, Object> raw) {
    if (raw == null || raw.isEmpty()) {
      throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID,
          kind.label() + "配置不能为空");
    }
    return configCodec.parse(kind, objectMapper.writeValueAsString(raw));
  }

  private String requireNonBlank(String value, String field) {
    if (value == null || value.isBlank()) {
      throw new BusinessException(ErrorCode.BAD_REQUEST, field + " 不能为空");
    }
    return value.trim();
  }

  @Transactional
  public void activate(ActivateRequest request) {
    LlmActiveBindingEntity pointer = bindingRepository.findByKind(request.kind())
        .orElseGet(() -> newBinding(request.kind()));
    if (request.id() == null) {
      pointer.setBindingId(null);
    } else {
      LlmProviderEntity target = getRowOrThrow(request.id());
      if (target.getKind() != request.kind()) {
        throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID,
            "接入点 " + request.id() + " 的类型是" + target.getKind().label()
                + "，不能启用为" + request.kind().label());
      }
      // 与运行期同一套判据：解析不出来的行不许被启用，否则 /configs 的 active 与 /status 会互相矛盾
      if (registry.resolveIfUsable(request.kind(), target).isEmpty()) {
        throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID,
            "接入点 " + request.id() + "（" + target.getName() + "）配置不完整，缺少服务地址或 API Key，"
                + "不能启用为" + request.kind().label() + "服务");
      }
      pointer.setBindingId(request.id());
    }
    bindingRepository.save(pointer);
    reloadRegistryAfterCommit();
    log.info("Active binding updated: kind={}, id={}", request.kind(), request.id());
  }

  private LlmActiveBindingEntity newBinding(ProviderKind kind) {
    LlmActiveBindingEntity entity = new LlmActiveBindingEntity();
    entity.setKind(kind);
    return entity;
  }

  /** 删除生效行不阻止：指针在同事务里置空，该类型随即回到"未配置"。 */
  @Transactional
  public void deleteConfig(Long id) {
    LlmProviderEntity row = getRowOrThrow(id);
    int cleared = bindingRepository.clearByBindingId(id, LocalDateTime.now());
    providerRepository.delete(row);
    log.info("Deleted provider config: id={}, kind={}, pointersCleared={}",
        id, row.getKind(), cleared);
    reloadRegistryAfterCommit();
  }

  /**
   * registry.reload() 必须在事务提交后执行，否则并发请求会在提交前读到旧快照并重建客户端。
   * 无事务同步（单元调用）时立即刷新。
   * registry 的按 kind 解析缓存也靠这次 reload 失效：改接入点行不动指针，指针键自己看不见行内编辑。
   */
  private void reloadRegistryAfterCommit() {
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      registry.reload();
      return;
    }
    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
      @Override
      public void afterCommit() {
        registry.reload();
      }
    });
  }

  // ===== 连通性测试（不进事务、不加锁，HTTP 结果以 ProviderTestResult 返回） =====

  public ProviderTestResult testConfig(Long id) {
    LlmProviderEntity row = getRowOrThrow(id);
    KindConfig config = configCodec.parse(row.getKind(), row.getConfig());
    String apiKey = encryptionService.decrypt(row.getApiKeyNonce(), row.getApiKeyCiphertext());
    return switch (row.getKind()) {
      case CHAT -> testChatCompletion(row, (ChatConfig) config, apiKey);
      case EMBEDDING -> testEmbedding(row, (EmbeddingConfig) config, apiKey);
      case ASR -> testReachable(row, ((AsrConfig) config).url(), "ASR", config.model());
      case TTS -> testReachable(row, row.getBaseUrl(), "TTS", config.model());
    };
  }

  private ProviderTestResult testChatCompletion(LlmProviderEntity row, ChatConfig config,
      String apiKey) {
    RestClient restClient = buildConnectivityClient(apiKey);
    Map<String, Object> requestBody = buildConnectivityTestRequestBody(config.model());
    String lastFailureMessage = "Unknown error";

    for (String targetUrl : buildChatTestUrls(row.getBaseUrl())) {
      try {
        restClient.post()
            .uri(URI.create(targetUrl))
            .body(requestBody)
            .retrieve()
            .toEntity(String.class);
        log.info("Provider connectivity test succeeded: id={}, baseUrl={}, targetUrl={}, model={}",
            row.getId(), row.getBaseUrl(), targetUrl, config.model());
        return success("连接成功", config.model());
      } catch (RestClientResponseException e) {
        lastFailureMessage = String.format("HTTP %s on %s, body=%s",
            e.getStatusCode().value(), targetUrl, abbreviate(e.getResponseBodyAsString()));
        log.warn("Provider connectivity test failed with response: id={}, baseUrl={}, targetUrl={},"
                + " model={}, status={}, body={}",
            row.getId(), row.getBaseUrl(), targetUrl, config.model(), e.getStatusCode().value(),
            lastFailureMessage, e);
      } catch (Exception e) {
        lastFailureMessage = String.format("%s on %s: %s",
            e.getClass().getSimpleName(), targetUrl, e.getMessage());
        log.warn("Provider connectivity test failed: id={}, baseUrl={}, targetUrl={}, model={},"
                + " error={}",
            row.getId(), row.getBaseUrl(), targetUrl, config.model(), e.getMessage(), e);
      }
    }
    return failure("连接失败: " + lastFailureMessage, config.model());
  }

  private ProviderTestResult testEmbedding(LlmProviderEntity row, EmbeddingConfig config,
      String apiKey) {
    RestClient restClient = buildConnectivityClient(apiKey);
    Map<String, Object> requestBody = Map.of("model", config.model(), "input", "ping");
    String lastFailureMessage = "Unknown error";

    for (String targetUrl : buildEmbeddingTestUrls(row.getBaseUrl())) {
      try {
        String response = restClient.post()
            .uri(URI.create(targetUrl))
            .body(requestBody)
            .retrieve()
            .body(String.class);
        int returnedDimensions = firstEmbeddingLength(objectMapper.readTree(response));
        if (returnedDimensions != config.dimensions()) {
          return failure("返回维度 " + returnedDimensions + " 与配置 " + config.dimensions()
              + " 不一致", config.model());
        }
        log.info("Embedding connectivity test succeeded: id={}, targetUrl={}, model={}",
            row.getId(), targetUrl, config.model());
        return success("连接成功，返回维度 " + returnedDimensions, config.model());
      } catch (RestClientResponseException e) {
        lastFailureMessage = String.format("HTTP %s on %s, body=%s",
            e.getStatusCode().value(), targetUrl, abbreviate(e.getResponseBodyAsString()));
        log.warn("Embedding connectivity test failed with response: id={}, targetUrl={}, model={},"
                + " status={}, body={}",
            row.getId(), targetUrl, config.model(), e.getStatusCode().value(), lastFailureMessage, e);
      } catch (Exception e) {
        lastFailureMessage = String.format("%s on %s: %s",
            e.getClass().getSimpleName(), targetUrl, e.getMessage());
        log.warn("Embedding connectivity test failed: id={}, targetUrl={}, model={}, error={}",
            row.getId(), targetUrl, config.model(), e.getMessage(), e);
      }
    }
    return failure("连接失败: " + lastFailureMessage, config.model());
  }

  /** ASR/TTS 只做 TCP 可达性探测：握手需要完整 WS 客户端，且会真的占用一次会话配额。 */
  private ProviderTestResult testReachable(LlmProviderEntity row, String probeUrl, String label,
      String model) {
    if (probeUrl == null || probeUrl.isBlank()) {
      return failure(label + " 服务地址为空，无法探测", model);
    }
    try {
      URI uri = URI.create(probeUrl);
      String host = uri.getHost();
      if (host == null) {
        return failure(label + " 服务地址缺少主机名: " + probeUrl, model);
      }
      int port = uri.getPort() > 0 ? uri.getPort() : defaultPort(uri.getScheme());
      try (Socket socket = new Socket()) {
        socket.connect(new InetSocketAddress(host, port), SOCKET_PROBE_TIMEOUT_MS);
      }
      return success(label + " 服务网络端口可达: " + host + "；尚未验证 API Key、模型权限及实际识别/合成能力",
          model);
    } catch (Exception e) {
      log.warn("{} connectivity probe failed: id={}, url={}, error={}",
          label, row.getId(), probeUrl, e.getMessage(), e);
      return failure(label + " 连接失败: " + e.getMessage(), model);
    }
  }

  private int defaultPort(String scheme) {
    if (scheme == null) {
      return 443;
    }
    return switch (scheme.toLowerCase()) {
      case "wss", "https" -> 443;
      case "ws", "http" -> 80;
      default -> 443;
    };
  }

  private RestClient buildConnectivityClient(String apiKey) {
    HttpClientSettings settings = HttpClientSettings.defaults()
        .withConnectTimeout(CONNECTIVITY_CONNECT_TIMEOUT)
        .withReadTimeout(CONNECTIVITY_READ_TIMEOUT)
        .withInetAddressFilter(
            InetAddressFilter.externalAddresses()
                .or(InetAddressFilter.adapt(InetAddress::isLoopbackAddress))
                .or("198.18.0.0/15"));

    return RestClient.builder()
        .defaultHeader("Authorization", authorizationHeader(apiKey))
        .requestFactory(ClientHttpRequestFactoryBuilder.jdk().build(settings))
        .build();
  }

  /** 连通性探测使用的 Authorization 头：免 key 厂商用占位符，不把字面量 null 发给上游。 */
  static String authorizationHeader(String apiKey) {
    return "Bearer " + LlmProviderRegistry.normalizeApiKey(apiKey);
  }

  /** 对话端点候选：base-url 已带版本段时不再补 /v1，否则两种拼法都试一次。 */
  private List<String> buildChatTestUrls(String baseUrl) {
    return candidateUrls(baseUrl, "chat/completions");
  }

  private List<String> buildEmbeddingTestUrls(String baseUrl) {
    return candidateUrls(baseUrl, "embeddings");
  }

  private List<String> candidateUrls(String baseUrl, String endpoint) {
    String normalizedBaseUrl = ApiPathResolver.stripTrailingSlashes(baseUrl);
    LinkedHashSet<String> candidateUrls = new LinkedHashSet<>();

    candidateUrls.add(normalizedBaseUrl + "/" + endpoint);
    if (!ApiPathResolver.baseUrlContainsVersion(normalizedBaseUrl)) {
      candidateUrls.add(normalizedBaseUrl + "/v1/" + endpoint);
    }

    return List.copyOf(candidateUrls);
  }

  private Map<String, Object> buildConnectivityTestRequestBody(String model) {
    Map<String, Object> requestBody = new LinkedHashMap<>();
    requestBody.put("model", model);
    requestBody.put("messages", List.of(Map.of(
        "role", "user",
        "content", "Reply with OK only."
    )));
    requestBody.put("max_tokens", 1);
    return requestBody;
  }

  private int firstEmbeddingLength(JsonNode node) {
    JsonNode embedding = node.path("data").path(0).path("embedding");
    return embedding.isArray() ? embedding.size() : -1;
  }

  private String abbreviate(String text) {
    if (text == null || text.isBlank()) {
      return "[no body]";
    }
    String normalized = text.replaceAll("\\s+", " ").trim();
    if (normalized.length() <= 200) {
      return normalized;
    }
    return normalized.substring(0, 200) + "...";
  }

  private ProviderTestResult success(String message, String model) {
    return ProviderTestResult.builder().success(true).message(message).model(model).build();
  }

  private ProviderTestResult failure(String message, String model) {
    return ProviderTestResult.builder().success(false).message(message).model(model).build();
  }
}
