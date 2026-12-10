package interview.guide.modules.voiceinterview.service;

import interview.guide.common.ai.LlmProviderRegistry;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.llmprovider.model.AsrConfig;
import interview.guide.modules.llmprovider.model.ProviderCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("QwenAsrService 生效配置解析")
class QwenAsrConfigResolveTest {

  /** 未配置 ASR：registry 的行为与 LlmProviderRegistry.requireActive 一致，直接抛 7006。 */
  private LlmProviderRegistry registryWithoutAsr() {
    LlmProviderRegistry registry = mock(LlmProviderRegistry.class);
    when(registry.requireActive(eq(ProviderKind.ASR))).thenThrow(
      new BusinessException(ErrorCode.AI_NOT_CONFIGURED, "尚未配置语音识别服务，请先在设置页完成配置"));
    return registry;
  }

  /**
   * 已配置 ASR，但可空分量按入参决定（传 null 即模拟库里缺键的行）。
   * url/model 是写侧必填、读侧不许兜底：stub 里刻意传 null，否则"不兜底"的断言
   * 会因为桩值恰好等于历史默认串而永远不可能红。
   */
  private LlmProviderRegistry registryWithAsr(String language, String format, Integer sampleRate,
                                              Boolean enableTurnDetection, String turnDetectionType,
                                              Float turnDetectionThreshold,
                                              Integer turnDetectionSilenceDurationMs) {
    return registryWith(new AsrConfig(null, null, language, format, sampleRate,
      enableTurnDetection, turnDetectionType, turnDetectionThreshold, turnDetectionSilenceDurationMs));
  }

  /** 桩只决定库里那一行，url/model 由用例自己给：缺值用例传 null，透传用例传真值。 */
  private LlmProviderRegistry registryWith(AsrConfig config) {
    LlmProviderRegistry registry = mock(LlmProviderRegistry.class);
    when(registry.requireActive(eq(ProviderKind.ASR))).thenReturn(
      new LlmProviderRegistry.ResolvedConfig(1L, ProviderCode.DASHSCOPE, "百炼语音",
        "wss://dashscope.aliyuncs.com/api-ws/v1/realtime", "test-api-key",
        config, LocalDateTime.now()));
    return registry;
  }

  private static final String ASR_URL = "wss://dashscope.aliyuncs.com/api-ws/v1/realtime";
  private static final String ASR_MODEL = "qwen3-asr-flash-realtime";

  /** resolve 是私有收口点，建连参数直接取它的返回值，用反射断言等价于断言"建连拿到了什么"。 */
  private AsrConfig resolveConfig(LlmProviderRegistry registry) throws Exception {
    QwenAsrService service = new QwenAsrService(registry);
    Method resolve = QwenAsrService.class.getDeclaredMethod("resolveActiveAsr");
    resolve.setAccessible(true);
    Object active = resolve.invoke(service);
    Method config = active.getClass().getDeclaredMethod("config");
    config.setAccessible(true);
    return (AsrConfig) config.invoke(active);
  }

  @Nested
  @DisplayName("未配置语音识别时")
  class NotConfigured {

    @Test
    @DisplayName("未配置语音识别时建转写会话直接抛 7006，而不是静默连不上")
    void throwsWhenAsrNotConfigured() {
      LlmProviderRegistry registry = registryWithoutAsr();
      QwenAsrService service = new QwenAsrService(registry);
      AtomicReference<Throwable> errorRef = new AtomicReference<>();

      assertThatThrownBy(() -> service.startTranscription("s1", x -> { }, errorRef::set))
        .isInstanceOf(BusinessException.class)
        .hasFieldOrPropertyWithValue("code", ErrorCode.AI_NOT_CONFIGURED.getCode());

      // 无副作用：解析在建连之前失败，既没有半截会话，也不该再走 onError
      assertThat(service.hasActiveSession("s1")).isFalse();
      assertThat(errorRef.get()).isNull();
    }

    @Test
    @DisplayName("构造服务时不读 registry，未配 AI key 也能把应用起来")
    void doesNotResolveAtConstructionTime() {
      LlmProviderRegistry registry = registryWithoutAsr();

      assertThatCode(() -> new QwenAsrService(registry)).doesNotThrowAnyException();
      verifyNoInteractions(registry);
    }
  }

  @Nested
  @DisplayName("可空分量兜底")
  class OptionalComponents {

    @Test
    @DisplayName("库里缺 turnDetectionThreshold 时建连参数取 0.0f，不再拆箱 NPE")
    void fillsTurnDetectionThresholdWhenMissing() throws Exception {
      AsrConfig asr = resolveConfig(
        registryWithAsr("zh", "pcm", 16000, true, "server_vad", null, 1000));

      assertThat(asr.turnDetectionThreshold()).isEqualTo(0.0f);
    }

    @Test
    @DisplayName("可空分量全部缺失时补齐为删库前的 yaml 默认值")
    void fillsEveryOptionalComponentWhenMissing() throws Exception {
      AsrConfig asr = resolveConfig(registryWithAsr(null, null, null, null, null, null, null));

      assertThat(asr.language()).isEqualTo("zh");
      assertThat(asr.format()).isEqualTo("pcm");
      assertThat(asr.sampleRate()).isEqualTo(16000);
      assertThat(asr.enableTurnDetection()).isTrue();
      assertThat(asr.turnDetectionType()).isEqualTo("server_vad");
      assertThat(asr.turnDetectionThreshold()).isEqualTo(0.0f);
      assertThat(asr.turnDetectionSilenceDurationMs()).isEqualTo(1000);
      // url/model 不给默认值：缺失应当在保存时被 validate 拒掉，而不是运行期悄悄补上。
      // 桩值传 null，这条断言才真的能红（条目 32）。
      assertThat(asr.url()).isNull();
      assertThat(asr.model()).isNull();
    }

    @Test
    @DisplayName("库里存空串时与 null 同样走默认兜底，不把空串送进 SDK")
    void blankOptionalComponentsFallBackToDefaults() throws Exception {
      AsrConfig asr = resolveConfig(
        registryWithAsr("", "   ", 16000, true, "  ", 0.0f, 1000));

      assertThat(asr.language()).isEqualTo("zh");
      assertThat(asr.format()).isEqualTo("pcm");
      assertThat(asr.turnDetectionType()).isEqualTo("server_vad");
    }

    @Test
    @DisplayName("库里已有的值原样透传，不被默认值覆盖")
    void keepsValuesPresentInDatabase() throws Exception {
      AsrConfig asr = resolveConfig(registryWith(
        new AsrConfig(ASR_URL, ASR_MODEL, "en", "opus", 8000, false, "semantic_vad", 0.5f, 2000)));

      // url/model 也要钉住透传：实现若改用 resolved.baseUrl() 顶替或写死 model，这条要红
      assertThat(asr.url()).isEqualTo(ASR_URL);
      assertThat(asr.model()).isEqualTo(ASR_MODEL);
      assertThat(asr.language()).isEqualTo("en");
      assertThat(asr.format()).isEqualTo("opus");
      assertThat(asr.sampleRate()).isEqualTo(8000);
      assertThat(asr.enableTurnDetection()).isFalse();
      assertThat(asr.turnDetectionType()).isEqualTo("semantic_vad");
      assertThat(asr.turnDetectionThreshold()).isEqualTo(0.5f);
      assertThat(asr.turnDetectionSilenceDurationMs()).isEqualTo(2000);
    }
  }

  /** 建连路径会把 url/model 直接喂给 SDK 参数构造器，null 会在 service 内 NPE，故单独给完整桩。 */
  private LlmProviderRegistry registryWithConnectableAsr() {
    return registryWith(new AsrConfig(ASR_URL, ASR_MODEL, "zh", "pcm", 16000, true,
      "server_vad", 0.0f, 1000));
  }

  @Nested
  @DisplayName("每次建连都重新解析")
  class ResolvePerConnection {

    @Test
    @DisplayName("两次建转会话会查两次库，改配置无需重启或 reload")
    void reResolvesOnEveryConnect() {
      LlmProviderRegistry registry = registryWithConnectableAsr();
      QwenAsrService service = new QwenAsrService(registry);

      service.startTranscription("s1", x -> { }, x -> { });
      service.startTranscription("s2", x -> { }, x -> { });
      try {
        verify(registry, times(2)).requireActive(eq(ProviderKind.ASR));
      } finally {
        service.stopTranscription("s1");
        service.stopTranscription("s2");
      }
    }
  }
}
