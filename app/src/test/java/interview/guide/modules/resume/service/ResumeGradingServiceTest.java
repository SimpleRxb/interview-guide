package interview.guide.modules.resume.service;

import interview.guide.common.ai.LlmProviderRegistry;
import interview.guide.common.ai.StructuredOutputInvoker;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.interview.model.ResumeAnalysisResponse;
import interview.guide.modules.interview.model.ResumeAnalysisResponse.Suggestion;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.slf4j.Logger;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

@DisplayName("简历分析服务未配置 AI 时的失败传播")
class ResumeGradingServiceTest {

  private static final String RESUME_TEXT = "五年 Java 后端经验，主导过订单系统重构";
  private static final String AI_NOT_CONFIGURED_MESSAGE = "尚未配置对话服务，请先在设置页完成配置";

  private LlmProviderRegistry llmProviderRegistry;
  private StructuredOutputInvoker structuredOutputInvoker;
  private ResumeGradingService service;

  @BeforeEach
  void setUp() throws IOException {
    llmProviderRegistry = Mockito.mock(LlmProviderRegistry.class);
    structuredOutputInvoker = Mockito.mock(StructuredOutputInvoker.class);
    service = new ResumeGradingService(llmProviderRegistry, structuredOutputInvoker,
        new ResumeAnalysisProperties(), stubResourceLoader());
  }

  /**
   * 只桩 ResourceLoader：构造器会读取两个 .st 模板，桩住后测试不依赖真实外部服务，
   * 也不需要 Spring 上下文（本机连不上 PostgreSQL/Redis）。
   */
  private static ResourceLoader stubResourceLoader() throws IOException {
    ResourceLoader resourceLoader = Mockito.mock(ResourceLoader.class);
    Mockito.when(resourceLoader.getResource(anyString()))
        .thenAnswer(invocation -> promptResource(invocation.getArgument(0)));
    return resourceLoader;
  }

  private static Resource promptResource(String path) throws IOException {
    Resource resource = Mockito.mock(Resource.class);
    String text = path.contains("user") ? "请分析这份简历：{resumeText}" : "你是简历评分助手";
    Mockito.when(resource.getContentAsString(StandardCharsets.UTF_8)).thenReturn(text);
    return resource;
  }

  @Test
  @DisplayName("AI 未配置时抛出链上的 7006 本身，不再返回 0 分假报告")
  void throwsChainLevel7006InsteadOfFakeReport() {
    BusinessException notConfigured =
        new BusinessException(ErrorCode.AI_NOT_CONFIGURED, AI_NOT_CONFIGURED_MESSAGE);
    Mockito.when(llmProviderRegistry.getChatClient()).thenThrow(notConfigured);

    assertThatThrownBy(() -> service.analyzeResume(RESUME_TEXT))
        .isInstanceOf(BusinessException.class)
        // 抛的是链上那个 7006 实例，而不是内层重包的 "简历分析失败"
        .isSameAs(notConfigured)
        .hasFieldOrPropertyWithValue("code", 7006)
        .hasMessageContaining("设置页");
  }

  @Test
  @DisplayName("被内层 catch 再包一层的 7006 同样穿透，落库文案保住设置页指引")
  void throwsChainLevel7006WhenWrappedByInnerCatch() {
    BusinessException notConfigured =
        new BusinessException(ErrorCode.AI_NOT_CONFIGURED, AI_NOT_CONFIGURED_MESSAGE);
    // 外层 catch 之前实际收到的链是 RESUME_ANALYSIS_FAILED -> AI_SERVICE_ERROR -> 7006，
    // 顶层与第 2 层都不是 7006，只有沿链找才认得出来
    Mockito.when(llmProviderRegistry.getChatClient())
        .thenThrow(new BusinessException(ErrorCode.AI_SERVICE_ERROR, "调用失败", notConfigured));

    assertThatThrownBy(() -> service.analyzeResume(RESUME_TEXT))
        .isInstanceOf(BusinessException.class)
        .isSameAs(notConfigured)
        .hasFieldOrPropertyWithValue("code", ErrorCode.AI_NOT_CONFIGURED.getCode());
  }

  @Test
  @DisplayName("非配置类失败仍返回 0 分兜底报告，韧性设计不被顺手改没")
  void otherFailureStillReturnsFallbackReport() {
    Mockito.when(llmProviderRegistry.getChatClient()).thenReturn(Mockito.mock(ChatClient.class));
    Mockito.doThrow(new BusinessException(ErrorCode.RESUME_ANALYSIS_FAILED, "简历分析失败：JSON 解析失败"))
        .when(structuredOutputInvoker)
        .invoke(any(ChatClient.class), anyString(), anyString(), any(BeanOutputConverter.class),
            any(ErrorCode.class), anyString(), anyString(), any(Logger.class));

    ResumeAnalysisResponse result = service.analyzeResume(RESUME_TEXT);

    assertThat(result.overallScore()).isZero();
    assertThat(result.scoreDetail())
        .isEqualTo(new ResumeAnalysisResponse.ScoreDetail(0, 0, 0, 0, 0));
    assertThat(result.summary()).contains("分析过程中出现错误");
    assertThat(result.originalText()).isEqualTo(RESUME_TEXT);
    assertThat(result.suggestions()).hasSize(1)
        .extracting(Suggestion::category).containsExactly("系统");
    // 证明确实走到了 AI 调用，而不是提示词渲染阶段就短路
    Mockito.verify(structuredOutputInvoker)
        .invoke(any(ChatClient.class), anyString(), anyString(), any(BeanOutputConverter.class),
            any(ErrorCode.class), anyString(), anyString(), any(Logger.class));
  }

  @Test
  @DisplayName("AI 调用之外的运行时失败也仍走兜底报告，不抛给调用方")
  void runtimeFailureStillReturnsFallbackReport() {
    Mockito.when(llmProviderRegistry.getChatClient()).thenReturn(Mockito.mock(ChatClient.class));
    Mockito.doThrow(new IllegalStateException("连接被重置"))
        .when(structuredOutputInvoker)
        .invoke(any(ChatClient.class), anyString(), anyString(), any(BeanOutputConverter.class),
            any(ErrorCode.class), anyString(), anyString(), any(Logger.class));

    ResumeAnalysisResponse result = service.analyzeResume(RESUME_TEXT);

    assertThat(result.overallScore()).isZero();
    assertThat(result.summary()).contains("分析过程中出现错误");
  }
}
