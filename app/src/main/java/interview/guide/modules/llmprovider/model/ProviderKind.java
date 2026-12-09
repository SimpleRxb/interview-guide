package interview.guide.modules.llmprovider.model;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;

/** 模型类型。编码写库（SMALLINT），改动必须与 V20261209 迁移一起评估。 */
public enum ProviderKind {

  CHAT((short) 1, "对话"),
  EMBEDDING((short) 2, "向量"),
  ASR((short) 3, "语音识别"),
  TTS((short) 4, "语音合成");

  private final short code;
  private final String label;

  ProviderKind(short code, String label) {
    this.code = code;
    this.label = label;
  }

  public short code() {
    return code;
  }

  public String label() {
    return label;
  }

  public static ProviderKind fromCode(Short code) {
    if (code != null) {
      for (ProviderKind kind : values()) {
        if (kind.code == code) {
          return kind;
        }
      }
    }
    throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID, "未知的模型类型编码: " + code);
  }
}
