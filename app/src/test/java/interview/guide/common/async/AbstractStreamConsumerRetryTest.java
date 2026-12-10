package interview.guide.common.async;

import interview.guide.common.constant.AsyncTaskStreamConstants;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.infrastructure.redis.RedisService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.redisson.api.stream.StreamMessageId;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("流消费者失败重试策略")
class AbstractStreamConsumerRetryTest {

  private RedisService redisService;

  @BeforeEach
  void setUp() {
    redisService = Mockito.mock(RedisService.class);
  }

  /** 记录模板方法调用的最小消费者。 */
  private static class RecordingConsumer extends AbstractStreamConsumer<String> {

    private final RuntimeException businessError;
    private final List<String> calls = new ArrayList<>();

    RecordingConsumer(RedisService redisService, RuntimeException businessError) {
      super(redisService);
      this.businessError = businessError;
    }

    @Override protected String taskDisplayName() { return "测试任务"; }
    @Override protected String streamKey() { return "test-stream"; }
    @Override protected String groupName() { return "test-group"; }
    @Override protected String consumerPrefix() { return "test-"; }
    @Override protected String threadName() { return "test-thread"; }
    @Override protected String parsePayload(StreamMessageId id, Map<String, String> data) {
      return data.get("payload");
    }
    @Override protected String payloadIdentifier(String payload) { return payload; }
    @Override protected void markProcessing(String payload) { calls.add("markProcessing"); }
    @Override protected void processBusiness(String payload) { throw businessError; }
    @Override protected void markCompleted(String payload) { calls.add("markCompleted"); }
    @Override protected void markFailed(String payload, String error) {
      calls.add("markFailed:" + error);
    }
    @Override protected void retryMessage(String payload, int retryCount) {
      calls.add("retryMessage:" + retryCount);
    }
  }

  private Map<String, String> data(int retryCount) {
    return Map.of("payload", "task-1",
        AsyncTaskStreamConstants.FIELD_RETRY_COUNT, String.valueOf(retryCount));
  }

  @Test
  @DisplayName("AI 未配置不再重投，直接标记失败")
  void doesNotRetryWhenAiNotConfigured() {
    RecordingConsumer consumer = new RecordingConsumer(redisService,
        new BusinessException(ErrorCode.AI_NOT_CONFIGURED, "尚未配置对话服务，请先在设置页完成配置"));

    consumer.processMessage(StreamMessageId.NEVER_DELIVERED, data(0));

    assertThat(consumer.calls).noneMatch(call -> call.startsWith("retryMessage"));
    assertThat(consumer.calls).anyMatch(call -> call.startsWith("markFailed"));
    assertThat(consumer.calls).anyMatch(call -> call.contains("设置页"));
    Mockito.verify(redisService).streamAck("test-stream", "test-group",
        StreamMessageId.NEVER_DELIVERED);
  }

  @Test
  @DisplayName("其他 AI 错误仍在重试预算内重投")
  void stillRetriesTransientAiError() {
    RecordingConsumer consumer = new RecordingConsumer(redisService,
        new BusinessException(ErrorCode.AI_SERVICE_TIMEOUT, "超时"));

    consumer.processMessage(StreamMessageId.NEVER_DELIVERED, data(0));

    assertThat(consumer.calls).contains("retryMessage:1");
    assertThat(consumer.calls).noneMatch(call -> call.startsWith("markFailed"));
    Mockito.verify(redisService).streamAck("test-stream", "test-group",
        StreamMessageId.NEVER_DELIVERED);
  }

  @Test
  @DisplayName("重试预算耗尽后仍标记失败")
  void marksFailedAfterBudgetExhausted() {
    RecordingConsumer consumer = new RecordingConsumer(redisService,
        new BusinessException(ErrorCode.AI_SERVICE_TIMEOUT, "超时"));
    int exhausted = AsyncTaskStreamConstants.MAX_RETRY_COUNT;

    consumer.processMessage(StreamMessageId.NEVER_DELIVERED, data(exhausted));

    assertThat(consumer.calls).noneMatch(call -> call.startsWith("retryMessage"));
    assertThat(consumer.calls).anyMatch(call -> call.startsWith("markFailed"));
    Mockito.verify(redisService).streamAck("test-stream", "test-group",
        StreamMessageId.NEVER_DELIVERED);
  }

  @Test
  @DisplayName("普通运行时异常仍走重试路径，不被不可重试分支吞掉")
  void unknownRuntimeErrorStillRetries() {
    RecordingConsumer consumer = new RecordingConsumer(redisService,
        new IllegalStateException("未知故障"));

    consumer.processMessage(StreamMessageId.NEVER_DELIVERED, data(0));

    assertThat(consumer.calls).contains("retryMessage:1");
    assertThat(consumer.calls).noneMatch(call -> call.startsWith("markFailed"));
    Mockito.verify(redisService).streamAck("test-stream", "test-group",
        StreamMessageId.NEVER_DELIVERED);
  }

  private static final String AI_NOT_CONFIGURED_MESSAGE = "尚未配置对话服务，请先在设置页完成配置";

  /** 取第一条 markFailed 落库文案。 */
  private static String firstMarkFailed(List<String> calls) {
    return calls.stream().filter(call -> call.startsWith("markFailed:")).findFirst().orElse("");
  }

  /** 构造最外层为运行时异常、7006 位于第 layer 层的异常链（最外层记为第 1 层）。 */
  private static RuntimeException chainWithAiNotConfiguredAt(int layer) {
    Exception current = new BusinessException(ErrorCode.AI_NOT_CONFIGURED, AI_NOT_CONFIGURED_MESSAGE);
    for (int i = layer - 1; i >= 1; i--) {
      current = new IllegalStateException("包装层 " + i, current);
    }
    return (RuntimeException) current;
  }

  @Nested
  @DisplayName("沿 cause 链判定不可重试")
  class CauseChainNonRetryable {

    @Test
    @DisplayName("被重包后的 7006 同样不再重投，直接标记失败")
    void wrappedAiNotConfiguredIsNotRetried() {
      BusinessException wrapped = new BusinessException(
          ErrorCode.KNOWLEDGE_BASE_VECTORIZATION_FAILED, "向量化知识库失败",
          new BusinessException(ErrorCode.AI_NOT_CONFIGURED, AI_NOT_CONFIGURED_MESSAGE));
      RecordingConsumer consumer = new RecordingConsumer(redisService, wrapped);

      consumer.processMessage(StreamMessageId.NEVER_DELIVERED, data(0));

      assertThat(consumer.calls).noneMatch(call -> call.startsWith("retryMessage"));
      assertThat(consumer.calls).anyMatch(call -> call.startsWith("markFailed"));
      // 外层 6006 的「向量化知识库失败」不能盖掉链级 7006 的设置页指引
      assertThat(firstMarkFailed(consumer.calls))
          .isEqualTo("markFailed:测试任务：" + AI_NOT_CONFIGURED_MESSAGE);
      Mockito.verify(redisService).streamAck("test-stream", "test-group",
          StreamMessageId.NEVER_DELIVERED);
    }

    @Test
    @DisplayName("7006 位于第 3 层（未超深度上限 5）仍判定为不可重试")
    void aiNotConfiguredWithinDepthLimitIsNotRetried() {
      RecordingConsumer consumer = new RecordingConsumer(redisService,
          chainWithAiNotConfiguredAt(3));

      consumer.processMessage(StreamMessageId.NEVER_DELIVERED, data(0));

      assertThat(consumer.calls).noneMatch(call -> call.startsWith("retryMessage"));
      assertThat(consumer.calls).anyMatch(call -> call.startsWith("markFailed"));
    }

    @Test
    @DisplayName("7006 位于第 7 层（超过深度上限 5）仍按可重试处理，判定必须有界")
    void aiNotConfiguredBeyondDepthLimitIsRetried() {
      RecordingConsumer consumer = new RecordingConsumer(redisService,
          chainWithAiNotConfiguredAt(7));

      consumer.processMessage(StreamMessageId.NEVER_DELIVERED, data(0));

      assertThat(consumer.calls).contains("retryMessage:1");
      assertThat(consumer.calls).noneMatch(call -> call.startsWith("markFailed"));
    }

    @Test
    @DisplayName("cause 自引用的异常不死循环，按可重试处理")
    void selfReferencingCauseIsNotRetriedForever() {
      RuntimeException selfReferencing = new RuntimeException("cause 指向自身") {
        @Override
        public synchronized Throwable getCause() {
          return this;
        }
      };
      RecordingConsumer consumer = new RecordingConsumer(redisService, selfReferencing);

      consumer.processMessage(StreamMessageId.NEVER_DELIVERED, data(0));

      assertThat(consumer.calls).contains("retryMessage:1");
      assertThat(consumer.calls).noneMatch(call -> call.startsWith("markFailed"));
    }

    @Test
    @DisplayName("链上只有非 7006 的业务异常时仍然重投，判定不得放宽为任意 BusinessException")
    void otherBusinessExceptionInChainStillRetries() {
      RuntimeException wrapped = new IllegalStateException("外层包装",
          new BusinessException(ErrorCode.AI_SERVICE_TIMEOUT, "超时"));
      RecordingConsumer consumer = new RecordingConsumer(redisService, wrapped);

      consumer.processMessage(StreamMessageId.NEVER_DELIVERED, data(0));

      assertThat(consumer.calls).contains("retryMessage:1");
      assertThat(consumer.calls).noneMatch(call -> call.startsWith("markFailed"));
    }

    @Test
    @DisplayName("简历分析形状的 2007 包裹 7006：端到端不重投、标记失败且有 ACK")
    void resumeAnalysisWrappedAiNotConfiguredAcksAndFails() {
      // ResumeGradingService 的重包形状：外层码 2007 + message「简历分析失败」，
      // 与上面的 6006 用例形状不同（外层码、message 都不同），两条都保留
      BusinessException wrapped = new BusinessException(
          ErrorCode.RESUME_ANALYSIS_FAILED, "简历分析失败",
          new BusinessException(ErrorCode.AI_NOT_CONFIGURED, AI_NOT_CONFIGURED_MESSAGE));
      RecordingConsumer consumer = new RecordingConsumer(redisService, wrapped);

      consumer.processMessage(StreamMessageId.NEVER_DELIVERED, data(0));

      assertThat(consumer.calls).noneMatch(call -> call.startsWith("retryMessage"));
      assertThat(consumer.calls).anyMatch(call -> call.startsWith("markFailed"));
      Mockito.verify(redisService).streamAck("test-stream", "test-group",
          StreamMessageId.NEVER_DELIVERED);
    }
  }

  @Nested
  @DisplayName("不可重试任务的落库文案")
  class NonRetryableErrorText {

    @Test
    @DisplayName("文案形状为「任务名：异常 message」")
    void formatsMessageWithTaskDisplayNamePrefix() {
      RecordingConsumer consumer = new RecordingConsumer(redisService,
          new BusinessException(ErrorCode.AI_NOT_CONFIGURED, AI_NOT_CONFIGURED_MESSAGE));

      consumer.processMessage(StreamMessageId.NEVER_DELIVERED, data(0));

      assertThat(firstMarkFailed(consumer.calls))
          .isEqualTo("markFailed:测试任务：" + AI_NOT_CONFIGURED_MESSAGE);
    }

    @Test
    @DisplayName("message 为空时退回异常本身，落库串不出现 null 字样")
    void fallsBackToToStringWhenMessageMissing() {
      RecordingConsumer consumer = new RecordingConsumer(redisService,
          new BusinessException(ErrorCode.AI_NOT_CONFIGURED.getCode(), null));

      consumer.processMessage(StreamMessageId.NEVER_DELIVERED, data(0));

      String errorText = firstMarkFailed(consumer.calls);
      assertThat(errorText).startsWith("markFailed:测试任务：").doesNotContain("null");
      Mockito.verify(redisService).streamAck("test-stream", "test-group",
          StreamMessageId.NEVER_DELIVERED);
    }
  }

  @Nested
  @DisplayName("解析与完成状态的前置分支")
  class PayloadAndCompletionGuards {

    private Map<String, String> dataWithoutPayload(int retryCount) {
      return Map.of(AsyncTaskStreamConstants.FIELD_RETRY_COUNT, String.valueOf(retryCount));
    }

    @Test
    @DisplayName("payload 解析为 null 时只 ACK，不进入状态机")
    void acksAndSkipsWhenPayloadNull() {
      RecordingConsumer consumer = new RecordingConsumer(redisService,
          new BusinessException(ErrorCode.AI_NOT_CONFIGURED, AI_NOT_CONFIGURED_MESSAGE));

      consumer.processMessage(StreamMessageId.NEVER_DELIVERED, dataWithoutPayload(0));

      assertThat(consumer.calls).isEmpty();
      Mockito.verify(redisService).streamAck("test-stream", "test-group",
          StreamMessageId.NEVER_DELIVERED);
    }

    @Test
    @DisplayName("parsePayload 抛异常时 ACK 丢弃，既不重投也不标记失败")
    void acksAndDiscardsWhenParsePayloadThrows() {
      RecordingConsumer consumer = new RecordingConsumer(redisService,
          new BusinessException(ErrorCode.AI_NOT_CONFIGURED, AI_NOT_CONFIGURED_MESSAGE));

      consumer.processMessage(StreamMessageId.NEVER_DELIVERED, null);

      assertThat(consumer.calls).isEmpty();
      Mockito.verify(redisService).streamAck("test-stream", "test-group",
          StreamMessageId.NEVER_DELIVERED);
    }

    @Test
    @DisplayName("业务失败路径上不会记录 markCompleted")
    void neverMarksCompletedOnFailurePath() {
      RecordingConsumer consumer = new RecordingConsumer(redisService,
          new BusinessException(ErrorCode.AI_NOT_CONFIGURED, AI_NOT_CONFIGURED_MESSAGE));

      consumer.processMessage(StreamMessageId.NEVER_DELIVERED, data(0));

      assertThat(consumer.calls).noneMatch(call -> call.equals("markCompleted"));
      assertThat(consumer.calls).anyMatch(call -> call.startsWith("markFailed"));
    }

    @Test
    @DisplayName("重试耗尽路径上同样不会记录 markCompleted")
    void neverMarksCompletedAfterRetriesExhausted() {
      RecordingConsumer consumer = new RecordingConsumer(redisService,
          new BusinessException(ErrorCode.AI_SERVICE_TIMEOUT, "超时"));

      consumer.processMessage(StreamMessageId.NEVER_DELIVERED,
          data(AsyncTaskStreamConstants.MAX_RETRY_COUNT));

      assertThat(consumer.calls).noneMatch(call -> call.equals("markCompleted"));
      assertThat(consumer.calls).anyMatch(call -> call.startsWith("markFailed"));
    }
  }
}
