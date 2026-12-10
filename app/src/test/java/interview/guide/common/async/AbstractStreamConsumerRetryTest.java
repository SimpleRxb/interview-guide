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
}
