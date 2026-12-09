package interview.guide.modules.llmprovider.model;

/** 各模型类型专属参数的公共契约；新增类型需同时扩展 permits 列表。 */
public sealed interface KindConfig permits ChatConfig, EmbeddingConfig, AsrConfig, TtsConfig {

  /** 四种配置都有模型名，状态接口据此展示。 */
  String model();
}
