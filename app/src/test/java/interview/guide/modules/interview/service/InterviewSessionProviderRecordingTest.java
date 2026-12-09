package interview.guide.modules.interview.service;

import interview.guide.common.ai.LlmProviderRegistry;
import interview.guide.common.ai.LlmProviderRegistry.ResolvedConfig;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.infrastructure.redis.InterviewSessionCache;
import interview.guide.infrastructure.redis.RedisService;
import interview.guide.modules.interview.listener.EvaluateStreamProducer;
import interview.guide.modules.interview.model.CreateInterviewRequest;
import interview.guide.modules.interview.model.InterviewQuestionDTO;
import interview.guide.modules.llmprovider.model.ProviderCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 会话不再由请求选择厂商：llm_provider 记录创建时生效的 Chat 接入点厂商名。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("文本面试会话记录生效厂商")
class InterviewSessionProviderRecordingTest {

  @Mock
  private InterviewQuestionService questionService;
  @Mock
  private AnswerEvaluationService evaluationService;
  @Mock
  private InterviewPersistenceService persistenceService;
  @Mock
  private InterviewSessionCache sessionCache;
  @Mock
  private EvaluateStreamProducer evaluateStreamProducer;
  @Mock
  private LlmProviderRegistry llmProviderRegistry;
  @Mock
  private RedisService redisService;

  private InterviewSessionService service;

  @BeforeEach
  void setUp() {
    service = new InterviewSessionService(
        questionService,
        evaluationService,
        persistenceService,
        sessionCache,
        new ObjectMapper(),
        evaluateStreamProducer,
        llmProviderRegistry,
        redisService
    );
  }

  private ResolvedConfig activeChatConfig() {
    return new ResolvedConfig(7L, ProviderCode.DASHSCOPE, "百炼",
        "https://dashscope.aliyuncs.com/compatible-mode/v1", "sk-test", null,
        LocalDateTime.now());
  }

  @Test
  @DisplayName("创建面试会话时把当前生效的 Chat 厂商名写入 llm_provider")
  void createSessionRecordsActiveChatProvider() {
    when(questionService.generateQuestionsBySkill(
        anyString(), anyString(), any(), anyInt(), any(), any(), any()))
        .thenReturn(List.of(InterviewQuestionDTO.create(0, "什么是 JVM？", "JVM", "JVM")));
    when(llmProviderRegistry.requireActive(ProviderKind.CHAT)).thenReturn(activeChatConfig());

    service.createSession(new CreateInterviewRequest(
        "", 1, null, true, "java-backend", "mid", null, null, null));

    ArgumentCaptor<String> providerCaptor = ArgumentCaptor.forClass(String.class);
    verify(persistenceService).saveSession(anyString(), isNull(), eq(1), any(),
        providerCaptor.capture(), anyString(), anyString());
    assertThat(providerCaptor.getValue()).isEqualTo("DASHSCOPE");
  }

  @Test
  @DisplayName("知识库面试创建会话同样写入生效厂商")
  void createSessionFromQuestionsRecordsActiveChatProvider() {
    when(llmProviderRegistry.requireActive(ProviderKind.CHAT)).thenReturn(activeChatConfig());

    service.createSessionFromQuestions(
        List.of(InterviewQuestionDTO.create(0, "什么是 JVM？", "JVM", "JVM")),
        "java-backend", "mid", 9L, "MySQL");

    ArgumentCaptor<String> providerCaptor = ArgumentCaptor.forClass(String.class);
    verify(persistenceService).saveSession(anyString(), isNull(), eq(1), any(),
        providerCaptor.capture(), anyString(), anyString(), anyString(), eq(9L), eq("MySQL"));
    assertThat(providerCaptor.getValue()).isEqualTo("DASHSCOPE");
  }

  @Test
  @DisplayName("未配置 Chat 接入点时拒绝创建知识库面试会话，且不落库")
  void rejectsWhenChatProviderIsNotConfigured() {
    when(llmProviderRegistry.requireActive(ProviderKind.CHAT)).thenThrow(
        new BusinessException(ErrorCode.AI_NOT_CONFIGURED, "尚未配置对话服务，请先在设置页完成配置"));

    assertThatThrownBy(() -> service.createSessionFromQuestions(
        List.of(InterviewQuestionDTO.create(0, "什么是 JVM？", "JVM", "JVM")),
        "java-backend", "mid", 9L, "MySQL"))
        .isInstanceOfSatisfying(BusinessException.class,
            exception -> assertThat(exception.getCode())
                .isEqualTo(ErrorCode.AI_NOT_CONFIGURED.getCode()));

    verify(persistenceService, never()).saveSession(anyString(), any(), anyInt(), any(),
        anyString(), anyString(), anyString(), anyString(), any(), any());
  }
}
