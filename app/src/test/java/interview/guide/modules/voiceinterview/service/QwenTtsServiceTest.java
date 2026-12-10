package interview.guide.modules.voiceinterview.service;

import com.alibaba.dashscope.audio.qwen_tts_realtime.QwenTtsRealtimeParam;
import interview.guide.common.ai.LlmProviderRegistry;
import interview.guide.modules.llmprovider.model.ProviderCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import interview.guide.modules.llmprovider.model.TtsConfig;
import interview.guide.modules.voiceinterview.config.VoiceInterviewProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;

import java.time.Duration;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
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
}
