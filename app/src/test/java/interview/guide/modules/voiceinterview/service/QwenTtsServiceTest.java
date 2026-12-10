package interview.guide.modules.voiceinterview.service;

import com.alibaba.dashscope.audio.qwen_tts_realtime.QwenTtsRealtimeParam;
import interview.guide.common.ai.LlmProviderRegistry;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.llmprovider.model.ProviderCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import interview.guide.modules.llmprovider.model.TtsConfig;
import interview.guide.modules.voiceinterview.config.VoiceInterviewProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;

import java.lang.reflect.Method;
import java.time.Duration;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("QwenTtsService Unit Tests")
class QwenTtsServiceTest {

    private QwenTtsService ttsService;

    @BeforeEach
    void setUp() {
        ttsService = new QwenTtsService(registryWithTts("test-api-key"), new VoiceInterviewProperties());
    }

    /** TTS 配置改由数据库接入点提供，测试里用 stub 的 registry 模拟"已配置"。 */
    private LlmProviderRegistry registryWithTts(String apiKey) {
        LlmProviderRegistry registry = mock(LlmProviderRegistry.class);
        when(registry.requireActive(ProviderKind.TTS)).thenReturn(
            new LlmProviderRegistry.ResolvedConfig(1L, ProviderCode.DASHSCOPE, "百炼语音",
                "wss://dashscope.aliyuncs.com/api-ws/v1/realtime", apiKey,
                new TtsConfig("qwen3-tts-flash-realtime", "Cherry", "pcm", 24000,
                    "commit", "Chinese", 1.0f, 60),
                LocalDateTime.now()));
        return registry;
    }

    /** 未配置 TTS：与 LlmProviderRegistry.requireActive 一致，抛 7006。 */
    private LlmProviderRegistry registryWithoutTts() {
        LlmProviderRegistry registry = mock(LlmProviderRegistry.class);
        when(registry.requireActive(ProviderKind.TTS)).thenThrow(
            new BusinessException(ErrorCode.AI_NOT_CONFIGURED, "尚未配置语音合成服务，请先在设置页完成配置"));
        return registry;
    }

    /**
     * 可空分量按入参决定（传 null 即模拟库里缺键的行）。model 由写侧 validate 保证、读侧不许兜底，
     * 桩里刻意传 null，否则"不兜底"的断言会因桩值等于历史默认串而永远不可能红（条目 32）。
     */
    private TtsConfig resolveTtsConfig(String voice, String format, Integer sampleRate, String mode,
                                       String languageType, Float speechRate, Integer volume) throws Exception {
        return resolveTtsConfig(new TtsConfig(null, voice, format, sampleRate,
            mode, languageType, speechRate, volume));
    }

    /** 桩只决定库里那一行，model 由用例自己给：缺值用例传 null，透传用例传真值。 */
    private TtsConfig resolveTtsConfig(TtsConfig stored) throws Exception {
        LlmProviderRegistry registry = mock(LlmProviderRegistry.class);
        when(registry.requireActive(ProviderKind.TTS)).thenReturn(
            new LlmProviderRegistry.ResolvedConfig(1L, ProviderCode.DASHSCOPE, "百炼语音",
                "wss://dashscope.aliyuncs.com/api-ws/v1/realtime", "test-api-key",
                stored, LocalDateTime.now()));
        // resolve 是私有收口点，建连参数直接取它的返回值，用反射断言等价于断言"建连拿到了什么"
        Method resolve = QwenTtsService.class.getDeclaredMethod("resolveActiveTts");
        resolve.setAccessible(true);
        Object active = resolve.invoke(new QwenTtsService(registry, new VoiceInterviewProperties()));
        Method config = active.getClass().getDeclaredMethod("config");
        config.setAccessible(true);
        return (TtsConfig) config.invoke(active);
    }

    @Test
    @DisplayName("Should return empty array for empty text")
    void testSynthesizeEmptyText() {
        byte[] result = ttsService.synthesize("");

        assertNotNull(result);
        assertEquals(0, result.length);
    }

    @Test
    @DisplayName("Should return empty array for null text")
    void testSynthesizeNullText() {
        byte[] result = ttsService.synthesize(null);

        assertNotNull(result);
        assertEquals(0, result.length);
    }

    @Test
    @DisplayName("Should return empty array for whitespace text")
    void testSynthesizeWhitespaceText() {
        byte[] result = ttsService.synthesize("   ");

        assertNotNull(result);
        assertEquals(0, result.length);
    }

    @Test
    @DisplayName("Should cleanup resources on destroy")
    void testDestroy() {
        // Destroy should cleanup resources without error
        assertDoesNotThrow(() -> ttsService.destroy());
    }

    @Test
    @DisplayName("WebSocket 握手失败时应在超时内返回")
    void shouldReturnPromptlyWhenWebSocketHandshakeFails() {
        String originalUrl = QwenTtsRealtimeParam.baseWebsocketApiUrl;
        try {
            QwenTtsRealtimeParam.baseWebsocketApiUrl = "ws://127.0.0.1:1";
            VoiceInterviewProperties properties = new VoiceInterviewProperties();
            properties.setTtsConnectTimeoutSeconds(1);
            ttsService = new QwenTtsService(registryWithTts("test-api-key"), properties);

            assertTimeoutPreemptively(
                Duration.ofSeconds(2),
                () -> assertEquals(0, ttsService.synthesize("握手失败测试").length)
            );
        } finally {
            QwenTtsRealtimeParam.baseWebsocketApiUrl = originalUrl;
        }
    }

    @Test
    @DisplayName("未配置 TTS 时合成必须抛 7006，不能被兜底 catch 吞成空音频")
    void shouldThrowWhenTtsNotConfigured() {
        QwenTtsService service = new QwenTtsService(registryWithoutTts(), new VoiceInterviewProperties());

        // 空音频是这条链路的静默失败形态：一旦被返回，前端只会"没有声音"，用户和日志都不知道为什么
        assertThatThrownBy(() -> service.synthesize("需要合成的文本"))
            .isInstanceOf(BusinessException.class)
            .hasFieldOrPropertyWithValue("code", ErrorCode.AI_NOT_CONFIGURED.getCode());
    }

    @Test
    @DisplayName("空白文本在解析配置之前早退，未配置 TTS 也返回空音频而不是抛异常")
    void shouldReturnEmptyAudioForBlankTextWithoutResolving() {
        LlmProviderRegistry registry = registryWithoutTts();
        QwenTtsService service = new QwenTtsService(registry, new VoiceInterviewProperties());

        assertThat(service.synthesize("")).isEmpty();
        // 钉住"resolve 在空白早退之后"：若被提到方法开头，这里会抛 7006
        verifyNoInteractions(registry);
    }

    @Test
    @DisplayName("构造服务时不读 registry，未配 AI key 也能把应用起来")
    void shouldNotTouchRegistryAtConstruction() {
        LlmProviderRegistry registry = registryWithoutTts();

        assertThatCode(() -> new QwenTtsService(registry, new VoiceInterviewProperties()))
            .doesNotThrowAnyException();
        verifyNoInteractions(registry);
    }

    @Test
    @DisplayName("库里缺可空分量时补齐为删库前的 yaml 默认值，不让 SDK 静默省略")
    void shouldFillOptionalTtsComponentsWhenMissing() throws Exception {
        TtsConfig tts = resolveTtsConfig(null, null, null, null, null, null, null);

        assertThat(tts.voice()).isEqualTo("Cherry");
        assertThat(tts.format()).isEqualTo("pcm");
        assertThat(tts.sampleRate()).isEqualTo(24000);
        assertThat(tts.mode()).isEqualTo("commit");
        assertThat(tts.languageType()).isEqualTo("Chinese");
        assertThat(tts.speechRate()).isEqualTo(1.0f);
        assertThat(tts.volume()).isEqualTo(60);
        // model 不给默认值：缺失应当在保存时被 validate 拒掉，而不是运行期悄悄补上（桩值为 null）
        assertThat(tts.model()).isNull();
    }

    @Test
    @DisplayName("库里已有的值原样透传，不被默认值覆盖")
    void shouldKeepPresentTtsComponents() throws Exception {
        TtsConfig tts = resolveTtsConfig(new TtsConfig("qwen3-tts-plus-realtime", "Ethan", "pcm",
            16000, "server_commit", "English", 0.8f, 30));

        // model 也要钉住透传：实现若改用常量顶替 src.model()，这条要红
        assertThat(tts.model()).isEqualTo("qwen3-tts-plus-realtime");
        assertThat(tts.voice()).isEqualTo("Ethan");
        assertThat(tts.format()).isEqualTo("pcm");
        assertThat(tts.sampleRate()).isEqualTo(16000);
        assertThat(tts.mode()).isEqualTo("server_commit");
        assertThat(tts.languageType()).isEqualTo("English");
        assertThat(tts.speechRate()).isEqualTo(0.8f);
        assertThat(tts.volume()).isEqualTo(30);
    }
}

