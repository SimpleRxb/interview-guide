package interview.guide.modules.voiceinterview.service;

import interview.guide.common.ai.LlmProviderRegistry;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("QwenAsrService 生效配置解析")
class QwenAsrConfigResolveTest {

  @Test
  @DisplayName("未配置语音识别时建转写会话直接抛 7006，而不是静默连不上")
  void throwsWhenAsrNotConfigured() {
    LlmProviderRegistry registry = mock(LlmProviderRegistry.class);
    when(registry.requireActive(eq(ProviderKind.ASR))).thenThrow(
      new BusinessException(ErrorCode.AI_NOT_CONFIGURED, "尚未配置语音识别服务，请先在设置页完成配置"));
    QwenAsrService service = new QwenAsrService(registry);

    assertThatThrownBy(() -> service.startTranscription("s1", x -> { }, x -> { }))
      .isInstanceOf(BusinessException.class)
      .hasFieldOrPropertyWithValue("code", ErrorCode.AI_NOT_CONFIGURED.getCode());
  }
}
