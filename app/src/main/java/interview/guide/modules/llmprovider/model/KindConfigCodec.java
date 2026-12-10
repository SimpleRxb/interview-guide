package interview.guide.modules.llmprovider.model;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Component
public class KindConfigCodec {

  /** 各配置类型的 record 组件名，用于识别"字段属于别的模型类型"的错配。 */
  private static final Map<Class<? extends KindConfig>, Set<String>> CONFIG_FIELDS = Map.of(
      ChatConfig.class, componentNames(ChatConfig.class),
      EmbeddingConfig.class, componentNames(EmbeddingConfig.class),
      AsrConfig.class, componentNames(AsrConfig.class),
      TtsConfig.class, componentNames(TtsConfig.class));

  /** Jackson 3 默认忽略未知属性，读侧天然宽松，升级加字段无需迁移历史行。 */
  private final ObjectMapper objectMapper;

  public KindConfigCodec(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  public Class<? extends KindConfig> typeOf(ProviderKind kind) {
    return switch (kind) {
      case CHAT -> ChatConfig.class;
      case EMBEDDING -> EmbeddingConfig.class;
      case ASR -> AsrConfig.class;
      case TTS -> TtsConfig.class;
    };
  }

  public KindConfig parse(ProviderKind kind, String json) {
    if (json == null || json.isBlank()) {
      throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID,
          kind.label() + "配置为空，无法解析模型参数");
    }
    Class<? extends KindConfig> target = typeOf(kind);
    rejectSiblingFields(kind, target, json);
    KindConfig config;
    try {
      config = objectMapper.readValue(json, target);
    } catch (JacksonException e) {
      throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID,
          kind.label() + "配置无法解析为 " + target.getSimpleName() + ": " + e.getMessage(), e);
    }
    KindConfig normalized = normalize(config);
    validate(kind, normalized);
    return normalized;
  }

  /**
   * 文本分量归一：库里存 "" 时读侧只判 null 会把空串原样送进 SDK（表现为识别语言/音频格式/
   * 音色未设置）。按与 requireText 相同「trim 后为空即缺值」的口径收成 null，读侧兜底即可生效。
   *
   * <p>挂在 {@link #parse} 上，因此保存侧与读侧回显共用同一口径：设置页看到的值就是归一后的形状，
   * 不会与库里原文（如 {@code " zh "}）不一致。归一结果只在 parse 返回后使用，不会写回 config 列。
   * 必填字段收成 null 后仍由 {@link #validate} 拒绝。
   */
  private KindConfig normalize(KindConfig config) {
    if (config instanceof AsrConfig asr) {
      return new AsrConfig(asr.url(), asr.model(), blankToNull(asr.language()),
          blankToNull(asr.format()), asr.sampleRate(), asr.enableTurnDetection(),
          blankToNull(asr.turnDetectionType()), asr.turnDetectionThreshold(),
          asr.turnDetectionSilenceDurationMs());
    }
    if (config instanceof TtsConfig tts) {
      return new TtsConfig(tts.model(), blankToNull(tts.voice()), blankToNull(tts.format()),
          tts.sampleRate(), blankToNull(tts.mode()), blankToNull(tts.languageType()),
          tts.speechRate(), tts.volume());
    }
    return config;
  }

  private static String blankToNull(String value) {
    return (value == null || value.trim().isEmpty()) ? null : value.trim();
  }

  public String write(KindConfig config) {
    try {
      return objectMapper.writeValueAsString(config);
    } catch (JacksonException e) {
      throw new BusinessException(ErrorCode.PROVIDER_CONFIG_WRITE_FAILED,
          "模型参数序列化失败: " + config.getClass().getSimpleName(), e);
    }
  }

  private void validate(ProviderKind kind, KindConfig config) {
    List<String> missing = new ArrayList<>();
    requireText(missing, "model", config.model());

    switch (config) {
      case ChatConfig ignored -> {
      }
      case EmbeddingConfig embedding -> {
        if (embedding.dimensions() == null) {
          missing.add("dimensions");
        } else if (embedding.dimensions() != EmbeddingConfig.VECTOR_STORE_DIMENSIONS) {
          throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID,
              "向量维度只能填 " + EmbeddingConfig.VECTOR_STORE_DIMENSIONS
                  + "，与 vector_store 列一致；改动需要和 Flyway 迁移一起评估");
        }
      }
      case AsrConfig asr -> {
        requireText(missing, "url", asr.url());
        requirePositive(missing, "sampleRate", asr.sampleRate());
        if (asr.enableTurnDetection() == null) {
          missing.add("enableTurnDetection");
        }
        requirePositive(missing, "turnDetectionSilenceDurationMs", asr.turnDetectionSilenceDurationMs());
      }
      case TtsConfig tts -> {
        requireText(missing, "voice", tts.voice());
        requireText(missing, "format", tts.format());
        requirePositive(missing, "sampleRate", tts.sampleRate());
        requirePositive(missing, "volume", tts.volume());
      }
    }

    if (!missing.isEmpty()) {
      throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID,
          kind.label() + "配置缺少必填字段: " + String.join(", ", missing));
    }
  }

  private void requireText(List<String> missing, String field, String value) {
    if (value == null || value.isBlank()) {
      missing.add(field);
    }
  }

  private void requirePositive(List<String> missing, String field, Integer value) {
    if (value == null || value <= 0) {
      missing.add(field);
    }
  }

  /**
   * Jackson 忽略未知字段后，错配 json 反序列化出的对象可能恰好通过逐字段校验
   * （如 TTS 的 model 字段对 CHAT 也合法）。这里显式拒绝"属于其他配置类型的专属字段"；
   * 全体未知字段（如未来版本新增）不受影响，保留读侧前向兼容。
   */
  private void rejectSiblingFields(ProviderKind kind, Class<? extends KindConfig> target, String json) {
    Set<String> own = CONFIG_FIELDS.get(target);
    Map<String, Object> tree;
    try {
      tree = objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
      });
    } catch (JacksonException e) {
      return; // 非 JSON 对象时交给后续反序列化统一报解析失败
    }
    List<String> foreign = new ArrayList<>();
    for (String field : tree.keySet()) {
      if (!own.contains(field) && ownedByOtherConfig(target, field)) {
        foreign.add(field);
      }
    }
    if (!foreign.isEmpty()) {
      Collections.sort(foreign);
      throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID,
          kind.label() + "配置与类型 " + target.getSimpleName() + " 不匹配，包含其他模型类型的字段: "
              + String.join(", ", foreign));
    }
  }

  private boolean ownedByOtherConfig(Class<? extends KindConfig> target, String field) {
    return CONFIG_FIELDS.entrySet().stream()
        .anyMatch(entry -> !entry.getKey().equals(target) && entry.getValue().contains(field));
  }

  private static Set<String> componentNames(Class<?> recordType) {
    return Arrays.stream(recordType.getRecordComponents())
        .map(RecordComponent::getName)
        .collect(Collectors.toUnmodifiableSet());
  }
}
