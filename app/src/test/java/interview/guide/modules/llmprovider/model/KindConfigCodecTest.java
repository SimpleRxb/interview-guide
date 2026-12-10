package interview.guide.modules.llmprovider.model;

import interview.guide.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("模型类型配置的 JSON 编解码")
class KindConfigCodecTest {

  private final KindConfigCodec codec = new KindConfigCodec(new ObjectMapper());

  @Nested
  @DisplayName("按 kind 选择目标类型")
  class TypeMapping {

    @Test
    @DisplayName("对话配置往返")
    void chatRoundTrip() {
      ChatConfig config = new ChatConfig("qwen4-max", 0.3);
      String json = codec.write(config);
      assertThat(codec.parse(ProviderKind.CHAT, json)).isEqualTo(config);
    }

    @Test
    @DisplayName("向量配置往返")
    void embeddingRoundTrip() {
      EmbeddingConfig config = new EmbeddingConfig("text-embedding-v3", 1024);
      assertThat(codec.parse(ProviderKind.EMBEDDING, codec.write(config))).isEqualTo(config);
    }

    @Test
    @DisplayName("ASR 配置往返")
    void asrRoundTrip() {
      AsrConfig config = new AsrConfig("wss://dashscope.aliyuncs.com/api-ws/v1/realtime",
          "qwen3-asr-flash-realtime", "zh", "pcm", 16000, true, "server_vad", 0.0f, 2000);
      assertThat(codec.parse(ProviderKind.ASR, codec.write(config))).isEqualTo(config);
    }

    @Test
    @DisplayName("TTS 配置往返")
    void ttsRoundTrip() {
      TtsConfig config = new TtsConfig("qwen3-tts-flash-realtime", "Cherry", "pcm",
          24000, "commit", "Chinese", 1.0f, 60);
      assertThat(codec.parse(ProviderKind.TTS, codec.write(config))).isEqualTo(config);
    }
  }

  @Nested
  @DisplayName("宽松读、严格校验")
  class Validation {

    @Test
    @DisplayName("多余的未知字段不破坏读取，便于后续加字段")
    void ignoresUnknownFields() {
      String json = """
          {"model":"qwen4-max","temperature":0.2,"futureKnob":"x"}""";
      assertThat(codec.parse(ProviderKind.CHAT, json))
          .isEqualTo(new ChatConfig("qwen4-max", 0.2));
    }

    @Test
    @DisplayName("类型与 kind 不一致时拒绝")
    void rejectsKindMismatch() {
      String ttsJson = codec.write(new TtsConfig("m", "Cherry", "pcm", 24000,
          "commit", "Chinese", 1.0f, 60));
      assertThatThrownBy(() -> codec.parse(ProviderKind.CHAT, ttsJson))
          .isInstanceOf(BusinessException.class)
          .hasMessageContaining("对话");
    }

    @Test
    @DisplayName("缺少必填字段时给出字段名")
    void rejectsMissingModel() {
      assertThatThrownBy(() -> codec.parse(ProviderKind.CHAT, "{}"))
          .isInstanceOf(BusinessException.class)
          .hasMessageContaining("model");
    }

    @Test
    @DisplayName("ASR 的 language/format/turnDetectionType 存成空串时归一为 null，不会流进 SDK 参数")
    void normalizesBlankAsrOptionalTextToNull() {
      AsrConfig parsed = (AsrConfig) codec.parse(ProviderKind.ASR,
          "{\"url\":\"wss://example.com/realtime\",\"model\":\"qwen3-asr-flash-realtime\","
              + "\"language\":\"\",\"format\":\"   \",\"sampleRate\":16000,"
              + "\"enableTurnDetection\":true,\"turnDetectionType\":\"\",\"turnDetectionSilenceDurationMs\":1000}");

      assertThat(parsed.language()).isNull();
      assertThat(parsed.format()).isNull();
      assertThat(parsed.turnDetectionType()).isNull();
      // 往返一次后库里不会再留空串
      assertThat(codec.write(parsed)).doesNotContain("\"language\":\"\"");
    }

    @Test
    @DisplayName("TTS 的 mode/languageType 存成空串时同样归一为 null，读侧 null 兜底才拦得住")
    void normalizesBlankTtsOptionalTextToNull() {
      TtsConfig parsed = (TtsConfig) codec.parse(ProviderKind.TTS,
          "{\"model\":\"qwen3-tts-flash-realtime\",\"voice\":\"Cherry\",\"format\":\"pcm\","
              + "\"sampleRate\":24000,\"mode\":\"  \",\"languageType\":\"\",\"volume\":60}");

      assertThat(parsed.mode()).isNull();
      assertThat(parsed.languageType()).isNull();
      assertThat(parsed.voice()).isEqualTo("Cherry");
      assertThat(codec.write(parsed)).doesNotContain("\"mode\":\"\"");
    }

    @Test
    @DisplayName("向量维度必须与 vector_store 列一致")
    void rejectsUnexpectedDimensions() {
      assertThatThrownBy(() -> codec.parse(ProviderKind.EMBEDDING,
          "{\"model\":\"text-embedding-v3\",\"dimensions\":768}"))
          .isInstanceOf(BusinessException.class)
          .hasMessageContaining("1024");
    }

    @Test
    @DisplayName("空配置对象视为未配置")
    void rejectsBlankJson() {
      assertThatThrownBy(() -> codec.parse(ProviderKind.CHAT, null))
          .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("model() 让上层无需知道具体类型即可取模型名")
    void exposesModelAccessor() {
      KindConfig config = codec.parse(ProviderKind.EMBEDDING,
          "{\"model\":\"text-embedding-v3\",\"dimensions\":1024}");
      assertThat(config.model()).isEqualTo("text-embedding-v3");
    }
  }
}
