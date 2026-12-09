package interview.guide.common.ai;

import com.sun.net.httpserver.HttpServer;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.llmprovider.model.KindConfigCodec;
import interview.guide.modules.llmprovider.model.LlmActiveBindingEntity;
import interview.guide.modules.llmprovider.model.LlmProviderEntity;
import interview.guide.modules.llmprovider.model.ProviderCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import interview.guide.modules.llmprovider.repository.LlmActiveBindingRepository;
import interview.guide.modules.llmprovider.repository.LlmProviderRepository;
import interview.guide.modules.llmprovider.service.ApiKeyEncryptionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 向量能力不能靠模型名推断：配置合法就照配发请求，实际是否支持由上游接口回答。
 * 维度 1024 由 {@link interview.guide.modules.llmprovider.model.EmbeddingConfig#VECTOR_STORE_DIMENSIONS}
 * 在编解码处强制，因此这里不再用 3 维配置。
 */
@DisplayName("向量模型能力通过 Embedding 接口验证")
class LlmProviderEmbeddingIntegrationTest {

  private HttpServer server;
  private final List<String> paths = new CopyOnWriteArrayList<>();
  private final List<String> requests = new CopyOnWriteArrayList<>();
  private int responseStatus = 200;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", exchange -> {
      paths.add(exchange.getRequestURI().getPath());
      requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      String body = responseStatus == 200 ? """
          {"object":"list","data":[{"object":"embedding","index":0,"embedding":[0.1,0.2,0.3]}],
           "model":"probe","usage":{"prompt_tokens":1,"total_tokens":1}}
          """ : """
          {"error":{"message":"model does not support embeddings","type":"invalid_request_error"}}
          """;
      byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(responseStatus, bytes.length);
      try (var output = exchange.getResponseBody()) {
        output.write(bytes);
      }
    });
    server.start();
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  @ParameterizedTest
  @ValueSource(strings = {"qwen3-embedding-0.6b", "Qwen/Qwen3-Embedding-8B", "glm-vector-deployment"})
  @DisplayName("同系列名称及自定义别名实际请求向量端点并返回向量")
  void embedWithSharedFamilyName(String model) {
    float[] vector = registry(model).getEmbeddingModel().embed("测试文本");

    assertThat(vector).containsExactly(0.1f, 0.2f, 0.3f);
    assertThat(paths).containsExactly("/v1/embeddings");
    assertThat(requests).singleElement().asString().contains(model).contains("测试文本");
  }

  @Test
  @DisplayName("实际不支持向量接口时传播上游错误而非伪造成功")
  void rejectModelWithoutEmbeddingCapability() {
    responseStatus = 400;
    assertThatThrownBy(() -> registry("qwen-chat-deployment").getEmbeddingModel().embed("测试文本"))
        .hasMessageContaining("model does not support embeddings");
    assertThat(paths).containsExactly("/v1/embeddings");
  }

  @Test
  @DisplayName("模型名为空的行在发请求前就被编解码拒绝")
  void rejectMissingModel() {
    assertThatThrownBy(() -> registry(" ").getEmbeddingModel())
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("model");
    assertThat(paths).isEmpty();
  }

  @Test
  @DisplayName("该类型未启用时在发请求前抛 AI_NOT_CONFIGURED")
  void rejectDisabledCapability() {
    LlmProviderRepository providerRepository = mock(LlmProviderRepository.class);
    LlmActiveBindingRepository bindingRepository = mock(LlmActiveBindingRepository.class);
    when(bindingRepository.findByKind(any())).thenReturn(Optional.empty());
    LlmProviderRegistry registry = new LlmProviderRegistry(null, providerRepository, bindingRepository,
        mock(ApiKeyEncryptionService.class), new KindConfigCodec(new ObjectMapper()), null, null, null);

    assertThatThrownBy(() -> registry.getEmbeddingModel())
        .isInstanceOf(BusinessException.class)
        .hasFieldOrPropertyWithValue("code", ErrorCode.AI_NOT_CONFIGURED.getCode());
    verify(providerRepository, never()).findById(any());
    assertThat(paths).isEmpty();
  }

  private LlmProviderRegistry registry(String model) {
    LlmProviderEntity row = new LlmProviderEntity();
    row.setId(1L);
    row.setKind(ProviderKind.EMBEDDING);
    row.setProvider(ProviderCode.CUSTOM);
    row.setName("probe");
    row.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
    row.setApiKeyCiphertext("cipher");
    row.setApiKeyNonce("nonce");
    row.setConfig("{\"model\":\"" + model + "\",\"dimensions\":1024}");
    row.setUpdatedAt(LocalDateTime.now());

    LlmActiveBindingEntity pointer = new LlmActiveBindingEntity();
    pointer.setKind(ProviderKind.EMBEDDING);
    pointer.setBindingId(1L);

    LlmProviderRepository providerRepository = mock(LlmProviderRepository.class);
    LlmActiveBindingRepository bindingRepository = mock(LlmActiveBindingRepository.class);
    ApiKeyEncryptionService encryptionService = mock(ApiKeyEncryptionService.class);
    when(bindingRepository.findByKind(ProviderKind.EMBEDDING)).thenReturn(Optional.of(pointer));
    when(providerRepository.findById(1L)).thenReturn(Optional.of(row));
    when(encryptionService.decrypt("nonce", "cipher")).thenReturn("test-key");

    return new LlmProviderRegistry(null, providerRepository, bindingRepository, encryptionService,
        new KindConfigCodec(new ObjectMapper()), null, null, null);
  }
}
