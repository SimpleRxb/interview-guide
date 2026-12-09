package interview.guide.modules.llmprovider.model;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;

/** 厂商。编码写库（SMALLINT）；作废的编码不得复用。 */
public enum ProviderCode {

  DASHSCOPE((short) 1),
  OPENAI((short) 2),
  DEEPSEEK((short) 3),
  KIMI((short) 4),
  GLM((short) 5),
  OLLAMA((short) 6),
  LMSTUDIO((short) 7),
  CUSTOM((short) 99);

  private final short code;

  ProviderCode(short code) {
    this.code = code;
  }

  public short code() {
    return code;
  }

  public static ProviderCode fromCode(Short code) {
    if (code != null) {
      for (ProviderCode provider : values()) {
        if (provider.code == code) {
          return provider;
        }
      }
    }
    throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID, "未知的厂商编码: " + code);
  }
}
