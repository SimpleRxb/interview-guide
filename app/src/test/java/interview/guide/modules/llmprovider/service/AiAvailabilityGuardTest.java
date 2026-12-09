package interview.guide.modules.llmprovider.service;

import interview.guide.common.ai.LlmProviderRegistry;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.llmprovider.model.ChatConfig;
import interview.guide.modules.llmprovider.model.ProviderCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AI 服务可用性守卫")
class AiAvailabilityGuardTest {

  @Mock
  private LlmProviderRegistry registry;

  @InjectMocks
  private AiAvailabilityGuard guard;

  private static LlmProviderRegistry.ResolvedConfig resolved(String name) {
    return new LlmProviderRegistry.ResolvedConfig(1L, ProviderCode.DASHSCOPE, name,
        "https://x", "k", new ChatConfig("m", null), LocalDateTime.now());
  }

  @Test
  @DisplayName("缺少任一所需类型即抛 7006，并指明是哪一个")
  void throwsForMissingKind() {
    when(registry.findActive(ProviderKind.CHAT)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> guard.require(ProviderKind.CHAT))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("对话")
        .hasFieldOrPropertyWithValue("code", ErrorCode.AI_NOT_CONFIGURED.getCode());
  }

  @Test
  @DisplayName("按顺序检查，先失败的类型决定提示文案")
  void reportsFirstMissing() {
    when(registry.findActive(ProviderKind.CHAT)).thenReturn(Optional.of(resolved("对话")));
    when(registry.findActive(ProviderKind.ASR)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> guard.require(ProviderKind.CHAT, ProviderKind.ASR))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("语音识别")
        .hasFieldOrPropertyWithValue("code", ErrorCode.AI_NOT_CONFIGURED.getCode());
  }

  @Test
  @DisplayName("命中第一个缺失类型即中断，不再读后续类型的激活指针")
  void stopsAtFirstMissing() {
    when(registry.findActive(ProviderKind.CHAT)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> guard.require(ProviderKind.CHAT, ProviderKind.ASR, ProviderKind.TTS))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("对话");

    verify(registry, times(1)).findActive(ProviderKind.CHAT);
    verify(registry, never()).findActive(ProviderKind.ASR);
    verify(registry, never()).findActive(ProviderKind.TTS);
  }

  @Test
  @DisplayName("全部就绪时放行，且每种类型都真的被探测过一次")
  void passesWhenAllConfigured() {
    for (ProviderKind kind : ProviderKind.values()) {
      when(registry.findActive(kind)).thenReturn(Optional.of(resolved(kind.label())));
    }

    assertThatCode(() -> guard.require(ProviderKind.values())).doesNotThrowAnyException();

    for (ProviderKind kind : ProviderKind.values()) {
      verify(registry, times(1)).findActive(kind);
    }
  }
}
