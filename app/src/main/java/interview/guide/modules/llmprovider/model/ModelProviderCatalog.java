package interview.guide.modules.llmprovider.model;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 厂商静态目录。原先由 application-<profile>.yml 承担，播种取消后移到代码里，
 * 使"某厂商是否需要 API Key""默认地址"只有一处定义。
 */
public final class ModelProviderCatalog {

  public record VendorTemplate(
      ProviderCode code,
      String label,
      String defaultBaseUrl,
      boolean requiresApiKey,
      Set<ProviderKind> supportedKinds,
      Map<ProviderKind, String> defaultModels
  ) {
  }

  private static final List<VendorTemplate> TEMPLATES = List.of(
      new VendorTemplate(ProviderCode.DASHSCOPE, "阿里云百炼",
          "https://dashscope.aliyuncs.com/compatible-mode/v1", true,
          EnumSet.allOf(ProviderKind.class),
          Map.of(ProviderKind.CHAT, "qwen3.5-flash",
              ProviderKind.EMBEDDING, "text-embedding-v3",
              ProviderKind.ASR, "qwen3-asr-flash-realtime",
              ProviderKind.TTS, "qwen3-tts-flash-realtime")),
      new VendorTemplate(ProviderCode.OPENAI, "OpenAI",
          "https://api.openai.com/v1", true,
          EnumSet.of(ProviderKind.CHAT, ProviderKind.EMBEDDING),
          Map.of(ProviderKind.CHAT, "gpt-4o-mini", ProviderKind.EMBEDDING, "text-embedding-3-small")),
      new VendorTemplate(ProviderCode.DEEPSEEK, "DeepSeek",
          "https://api.deepseek.com", true,
          Set.of(ProviderKind.CHAT), Map.of(ProviderKind.CHAT, "deepseek-v4-flash")),
      new VendorTemplate(ProviderCode.KIMI, "Kimi",
          "https://api.moonshot.cn/v1", true,
          Set.of(ProviderKind.CHAT), Map.of(ProviderKind.CHAT, "kimi-latest")),
      new VendorTemplate(ProviderCode.GLM, "智谱 GLM",
          "https://open.bigmodel.cn/api/coding/paas/v4", true,
          EnumSet.of(ProviderKind.CHAT, ProviderKind.EMBEDDING),
          Map.of(ProviderKind.CHAT, "glm-5", ProviderKind.EMBEDDING, "embedding-3")),
      new VendorTemplate(ProviderCode.OLLAMA, "Ollama（本地）",
          "http://localhost:11434/v1", false,
          EnumSet.of(ProviderKind.CHAT, ProviderKind.EMBEDDING),
          Map.of(ProviderKind.CHAT, "qwen2.5:7b", ProviderKind.EMBEDDING, "nomic-embed-text")),
      new VendorTemplate(ProviderCode.LMSTUDIO, "LM Studio（本地）",
          "http://localhost:1234/v1", false,
          EnumSet.of(ProviderKind.CHAT, ProviderKind.EMBEDDING),
          Map.of(ProviderKind.CHAT, "qwen2.5-7b-instruct")),
      new VendorTemplate(ProviderCode.CUSTOM, "自定义（OpenAI 兼容）",
          "", true, EnumSet.allOf(ProviderKind.class), Map.of())
  );

  private static final Map<ProviderCode, VendorTemplate> BY_CODE = TEMPLATES.stream()
      .collect(Collectors.toUnmodifiableMap(VendorTemplate::code, t -> t));

  private ModelProviderCatalog() {
  }

  public static List<VendorTemplate> all() {
    return TEMPLATES;
  }

  public static VendorTemplate of(ProviderCode code) {
    VendorTemplate template = BY_CODE.get(code);
    if (template == null) {
      throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID, "厂商 " + code + " 缺少模板定义");
    }
    return template;
  }

  public static boolean requiresApiKey(ProviderCode code) {
    return of(code).requiresApiKey();
  }

  public static boolean supports(ProviderCode code, ProviderKind kind) {
    return of(code).supportedKinds().contains(kind);
  }
}
