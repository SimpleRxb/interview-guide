package interview.guide.modules.voiceinterview.service;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import interview.guide.common.ai.LlmProviderRegistry;
import interview.guide.modules.llmprovider.model.AsrConfig;
import interview.guide.modules.llmprovider.model.ProviderCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("QwenAsrService Unit Tests")
class QwenAsrServiceTest {

    private QwenAsrService asrService;

    @BeforeEach
    void setUp() {
        asrService = buildService("test-api-key");
    }

    /** ASR 配置改由数据库接入点提供，测试里用 stub 的 registry 模拟"已配置"。 */
    private QwenAsrService buildService(String apiKey) {
        LlmProviderRegistry registry = mock(LlmProviderRegistry.class);
        when(registry.requireActive(ProviderKind.ASR)).thenReturn(
            new LlmProviderRegistry.ResolvedConfig(1L, ProviderCode.DASHSCOPE, "百炼语音",
                "wss://dashscope.aliyuncs.com/api-ws/v1/realtime", apiKey,
                new AsrConfig("wss://dashscope.aliyuncs.com/api-ws/v1/realtime",
                    "qwen3-asr-flash-realtime", "zh", "pcm", 16000,
                    true, "server_vad", 0.0f, 2000),
                LocalDateTime.now()));
        return new QwenAsrService(registry);
    }

    @Test
    @DisplayName("Should start transcription and create session")
    void testStartTranscription() throws Exception {
        String sessionId = "test-session-1";
        AtomicReference<String> resultRef = new AtomicReference<>();
        AtomicReference<Throwable> errorRef = new AtomicReference<>();

        asrService.startTranscription(
            sessionId,
            text -> resultRef.set(text),
            error -> errorRef.set(error)
        );

        // Verify session was created
        assertTrue(asrService.hasActiveSession(sessionId));

        // Cleanup
        asrService.stopTranscription(sessionId);
    }

    @Test
    @DisplayName("Should stop transcription and remove session")
    void testStopTranscription() throws Exception {
        String sessionId = "test-session-2";
        CountDownLatch latch = new CountDownLatch(1);

        asrService.startTranscription(
            sessionId,
            text -> {},
            error -> latch.countDown()
        );

        assertTrue(asrService.hasActiveSession(sessionId));

        asrService.stopTranscription(sessionId);

        assertFalse(asrService.hasActiveSession(sessionId));
    }

    @Test
    @DisplayName("Should handle multiple concurrent sessions")
    void testMultipleSessions() throws Exception {
        String session1 = "session-1";
        String session2 = "session-2";

        asrService.startTranscription(session1, text -> {}, error -> {});
        asrService.startTranscription(session2, text -> {}, error -> {});

        assertTrue(asrService.hasActiveSession(session1));
        assertTrue(asrService.hasActiveSession(session2));

        asrService.stopTranscription(session1);
        asrService.stopTranscription(session2);

        assertFalse(asrService.hasActiveSession(session1));
        assertFalse(asrService.hasActiveSession(session2));
    }

    @Test
    @DisplayName("Should throw exception when sending audio to non-existent session")
    void testSendAudioToNonExistentSession() {
        byte[] audioData = new byte[1024];

        assertThrows(IllegalStateException.class, () -> {
            asrService.sendAudio("non-existent-session", audioData);
        });
    }

    @Test
    @DisplayName("extractTranscriptPayload should concatenate text + stash for partial ASR events")
    void extractTranscriptPayload_textAndStash() {
        JsonObject o = JsonParser.parseString(
                "{\"type\":\"conversation.item.input_audio_transcription.text\",\"text\":\"\",\"stash\":\"北京的\"}"
        ).getAsJsonObject();
        assertEquals("北京的", QwenAsrService.extractTranscriptPayload(o));
    }

    @Test
    @DisplayName("extractTranscriptPayload should merge confirmed prefix and draft suffix")
    void extractTranscriptPayload_mixedPrefixSuffix() {
        JsonObject o = JsonParser.parseString(
                "{\"type\":\"conversation.item.input_audio_transcription.text\",\"text\":\"今天天气不错，\",\"stash\":\"阳光\"}"
        ).getAsJsonObject();
        assertEquals("今天天气不错，阳光", QwenAsrService.extractTranscriptPayload(o));
    }

    @Test
    @DisplayName("Should cleanup resources on destroy")
    void testDestroy() throws Exception {
        // Create multiple sessions
        asrService.startTranscription("session-1", text -> {}, error -> {});
        asrService.startTranscription("session-2", text -> {}, error -> {});

        // Destroy should cleanup all sessions
        assertDoesNotThrow(() -> asrService.destroy());

        assertFalse(asrService.hasActiveSession("session-1"));
        assertFalse(asrService.hasActiveSession("session-2"));
    }

    @Nested
    @DisplayName("ASR 事件日志隐私")
    class EventLogPrivacy {

        private final Logger asrLogger =
                (Logger) LoggerFactory.getLogger(QwenAsrService.class);
        private final ListAppender<ILoggingEvent> appender =
                new ListAppender<>();
        private Level originalLevel;

        @BeforeEach
        void setUpAppender() {
            originalLevel = asrLogger.getLevel();
            asrLogger.setLevel(Level.DEBUG);
            appender.start();
            asrLogger.addAppender(appender);
        }

        @AfterEach
        void detachAppender() {
            asrLogger.setLevel(originalLevel);
            asrLogger.detachAppender(appender);
        }

        private String capturedLogs() {
            StringBuilder sb = new StringBuilder();
            for (ILoggingEvent event : appender.list) {
                sb.append(event.getFormattedMessage()).append('\n');
            }
            return sb.toString();
        }

        private void invokeHandleServerEvent(String sessionId, JsonObject message) throws Exception {
            Method method = QwenAsrService.class.getDeclaredMethod(
                    "handleServerEvent", String.class, JsonObject.class,
                    Consumer.class, Consumer.class,
                    Consumer.class);
            method.setAccessible(true);
            method.invoke(asrService, sessionId, message,
                    (Consumer<String>) text -> { },
                    (Consumer<String>) text -> { },
                    (Consumer<Throwable>) error -> { });
        }

        @Test
        @DisplayName("转写完成事件日志不包含转写原文，只记录长度")
        void shouldNotLogTranscriptText() throws Exception {
            String marker = "转写敏感标记MARKER-ASR-4d8e";
            JsonObject message = JsonParser.parseString(
                    "{\"type\":\"conversation.item.input_audio_transcription.completed\","
                            + "\"transcript\":\"" + marker + "\",\"language\":\"zh\"}").getAsJsonObject();

            invokeHandleServerEvent("sess-log-1", message);

                assertTrue(capturedLogs().contains("textLength: " + marker.length()));
                assertFalse(capturedLogs().contains(marker));
        }

        @Test
        @DisplayName("转写失败事件日志不包含完整 JSON 消息体")
        void shouldNotLogFailedEventPayload() throws Exception {
            String marker = "失败事件敏感标记MARKER-ASR-FAIL-6a1f";
            JsonObject message = JsonParser.parseString(
                    "{\"type\":\"conversation.item.input_audio_transcription.failed\","
                            + "\"transcript\":\"" + marker + "\"}").getAsJsonObject();

            invokeHandleServerEvent("sess-log-2", message);

                assertTrue(capturedLogs().contains("sess-log-2"));
                assertFalse(capturedLogs().contains(marker));
        }

        @Test
        @DisplayName("未处理转写事件日志只记录事件类型")
        void shouldNotLogUnhandledEventPayload() throws Exception {
            String marker = "未处理事件敏感标记MARKER-ASR-UNHANDLED-77aa";
            JsonObject message = JsonParser.parseString(
                    "{\"type\":\"conversation.item.input_audio_transcription.unknown\","
                            + "\"transcript\":\"" + marker + "\"}").getAsJsonObject();

            invokeHandleServerEvent("sess-log-3", message);

                assertTrue(capturedLogs().contains(
                        "conversation.item.input_audio_transcription.unknown"));
                assertFalse(capturedLogs().contains(marker));
        }
    }
}
