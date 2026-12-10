package interview.guide.modules.knowledgebase.service;

import interview.guide.common.ai.LlmProviderRegistry;
import interview.guide.common.exception.BusinessException;
import interview.guide.modules.knowledgebase.model.KnowledgeBaseEntity;
import interview.guide.modules.knowledgebase.model.KnowledgeBaseQuestionEntity;
import interview.guide.modules.knowledgebase.model.QuestionGenStatus;
import interview.guide.modules.knowledgebase.model.QuestionGenerationConfig;
import interview.guide.modules.knowledgebase.repository.KnowledgeBaseQuestionRepository;
import interview.guide.modules.knowledgebase.repository.KnowledgeBaseRepository;
import interview.guide.modules.llmprovider.model.ProviderKind;
import interview.guide.modules.knowledgebase.model.VectorStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("问题生成状态持久化")
class QuestionGenerationStateServiceTest {

  @Mock
  private KnowledgeBaseRepository knowledgeBaseRepository;
  @Mock
  private KnowledgeBaseQuestionRepository questionRepository;

  private QuestionGenerationStateService service;

  @BeforeEach
  void setUp() {
    service = new QuestionGenerationStateService(
        knowledgeBaseRepository,
        questionRepository,
        new ObjectMapper()
    );
  }

  @Test
  @DisplayName("创建任务时持久化配置并进入 QUEUED")
  void shouldCreateQueuedTaskWithConfig() {
    KnowledgeBaseEntity kb = buildKb(QuestionGenStatus.NONE, null);
    when(knowledgeBaseRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(kb));
    when(knowledgeBaseRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

    QuestionGenerationConfig config = new QuestionGenerationConfig("mid", 5, 2, 3);
    var response = service.createTask(1L, config);

    assertThat(response.questionGenStatus()).isEqualTo(QuestionGenStatus.QUEUED);
    assertThat(response.questionGenTaskId()).isNotBlank();
    assertThat(response.questionGenConfig()).isEqualTo(config);
    assertThat(kb.getQuestionGenConfig()).contains("\"difficulty\":\"mid\"");
    assertThat(kb.getQuestionGenUpdatedAt()).isNotNull();
  }

  @Test
  @DisplayName("活动任务存在时拒绝重复创建")
  void shouldRejectCreatingSecondActiveTask() {
    KnowledgeBaseEntity kb = buildKb(QuestionGenStatus.PROCESSING, "task-1");
    when(knowledgeBaseRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(kb));

    assertThatThrownBy(() -> service.createTask(
        1L, new QuestionGenerationConfig("mid", 5, 2, 3)))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("正在生成中");

    verify(knowledgeBaseRepository, never()).save(any());
  }

  @Test
  @DisplayName("只有当前 QUEUED 任务可以原子领取")
  void shouldOnlyClaimCurrentQueuedTask() {
    KnowledgeBaseEntity kb = buildKb(QuestionGenStatus.QUEUED, "task-1");
    when(knowledgeBaseRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(kb));

    assertThat(service.tryMarkProcessing(1L, "task-1")).isTrue();
    assertThat(kb.getQuestionGenStatus()).isEqualTo(QuestionGenStatus.PROCESSING);
    assertThat(service.tryMarkProcessing(1L, "task-1")).isFalse();
    assertThat(service.tryMarkProcessing(1L, "old-task")).isFalse();
  }

  @Test
  @DisplayName("旧任务不能替换题目或更新完成状态")
  void shouldNotPersistResultForStaleTask() {
    KnowledgeBaseEntity kb = buildKb(QuestionGenStatus.PROCESSING, "task-2");
    when(knowledgeBaseRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(kb));

    boolean completed = service.replaceQuestionsAndComplete(
        1L, "task-1", List.of(new KnowledgeBaseQuestionEntity()), 0);

    assertThat(completed).isFalse();
    verify(questionRepository, never()).deleteByKnowledgeBaseId(any());
    verify(questionRepository, never()).saveAll(anyList());
  }

  @Test
  @DisplayName("替换题目与完成状态在同一状态操作中提交")
  void shouldReplaceQuestionsAndCompleteCurrentTask() {
    KnowledgeBaseEntity kb = buildKb(QuestionGenStatus.PROCESSING, "task-1");
    when(knowledgeBaseRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(kb));
    when(questionRepository.saveAll(anyList())).thenAnswer(invocation -> invocation.getArgument(0));

    KnowledgeBaseQuestionEntity question = new KnowledgeBaseQuestionEntity();
    boolean completed = service.replaceQuestionsAndComplete(
        1L, "task-1", List.of(question), 2);

    assertThat(completed).isTrue();
    assertThat(question.getKnowledgeBase()).isSameAs(kb);
    assertThat(kb.getQuestionGenStatus()).isEqualTo(QuestionGenStatus.COMPLETED);
    assertThat(kb.getQuestionGenSavedCount()).isEqualTo(1);
    assertThat(kb.getQuestionGenSkippedCount()).isEqualTo(2);
    verify(questionRepository).deleteByKnowledgeBaseId(1L);
    verify(questionRepository).saveAll(List.of(question));
  }

  @Test
  @DisplayName("历史配置 JSON 中残留的 llmProvider 字段被忽略，读取不再失败")
  void shouldIgnoreRetiredLlmProviderFieldInStoredConfig() {
    KnowledgeBaseEntity kb = buildKb(QuestionGenStatus.PROCESSING, "task-1");
    kb.setQuestionGenConfig("{\"difficulty\":\"mid\",\"questionCount\":5,\"followUpCount\":2,"
        + "\"categoryLimit\":3,\"llmProvider\":\"glm\"}");
    when(knowledgeBaseRepository.findById(1L)).thenReturn(Optional.of(kb));

    QuestionGenerationConfig config = service.getConfig(1L, "task-1");

    assertThat(config).isEqualTo(new QuestionGenerationConfig("mid", 5, 2, 3));
  }

  @Test
  @DisplayName("链上命中 AI 未配置时保留设置页指引，不再落到泛化文案")
  void shouldKeepNotConfiguredMessageWhenAiNotConfigured() {
    KnowledgeBaseEntity kb = buildKb(QuestionGenStatus.PROCESSING, "task-1");
    when(knowledgeBaseRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(kb));

    boolean failed = service.markFailed(1L, "task-1",
        "知识库出题：" + LlmProviderRegistry.notConfiguredMessage(ProviderKind.EMBEDDING));

    assertThat(failed).isTrue();
    assertThat(kb.getQuestionGenStatus()).isEqualTo(QuestionGenStatus.FAILED);
    assertThat(kb.getQuestionGenError())
        .contains("设置页")
        .contains(LlmProviderRegistry.notConfiguredMessage(ProviderKind.EMBEDDING));
  }

  @Test
  @DisplayName("普通失败仍落泛化文案，厂商原始报文不透出前端")
  void shouldKeepSafeMessageForOtherFailure() {
    KnowledgeBaseEntity kb = buildKb(QuestionGenStatus.PROCESSING, "task-1");
    when(knowledgeBaseRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(kb));

    boolean failed = service.markFailed(1L, "task-1",
        "知识库出题 failed after retry 3：HTTP 401 InvalidApiKey raw vendor body");

    assertThat(failed).isTrue();
    assertThat(kb.getQuestionGenStatus()).isEqualTo(QuestionGenStatus.FAILED);
    assertThat(kb.getQuestionGenError())
        .isEqualTo(QuestionGenerationStateService.SAFE_FAILURE_MESSAGE)
        .doesNotContain("401");
  }

  private KnowledgeBaseEntity buildKb(QuestionGenStatus status, String taskId) {
    KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
    kb.setId(1L);
    kb.setName("测试知识库");
    kb.setFileHash("hash");
    kb.setVectorStatus(VectorStatus.COMPLETED);
    kb.setQuestionGenStatus(status);
    kb.setQuestionGenTaskId(taskId);
    return kb;
  }
}
