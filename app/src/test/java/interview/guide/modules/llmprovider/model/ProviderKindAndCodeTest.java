package interview.guide.modules.llmprovider.model;

import interview.guide.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Provider 枚举与数据库编码映射")
class ProviderKindAndCodeTest {

  @Nested
  @DisplayName("模型类型 kind")
  class Kind {

    @Test
    @DisplayName("编码固定为 1/2/3/4，新增枚举不得占用已用编码")
    void codesAreStable() {
      assertThat(ProviderKind.CHAT.code()).isEqualTo((short) 1);
      assertThat(ProviderKind.EMBEDDING.code()).isEqualTo((short) 2);
      assertThat(ProviderKind.ASR.code()).isEqualTo((short) 3);
      assertThat(ProviderKind.TTS.code()).isEqualTo((short) 4);
    }

    @Test
    @DisplayName("中文名用于错误提示文案")
    void labelsAreHumanReadable() {
      assertThat(ProviderKind.CHAT.label()).isEqualTo("对话");
      assertThat(ProviderKind.EMBEDDING.label()).isEqualTo("向量");
      assertThat(ProviderKind.ASR.label()).isEqualTo("语音识别");
      assertThat(ProviderKind.TTS.label()).isEqualTo("语音合成");
    }

    @Test
    @DisplayName("未知编码抛业务异常，不回退到第一项")
    void unknownCodeThrows() {
      assertThatThrownBy(() -> ProviderKind.fromCode((short) 99))
          .isInstanceOf(BusinessException.class)
          .hasMessageContaining("99");
      assertThatThrownBy(() -> ProviderKind.fromCode(null))
          .isInstanceOf(BusinessException.class);
    }
  }

  @Nested
  @DisplayName("厂商 provider")
  class Code {

    @Test
    @DisplayName("CUSTOM 占用 99，其余按设计文档编码")
    void codesAreStable() {
      assertThat(ProviderCode.DASHSCOPE.code()).isEqualTo((short) 1);
      assertThat(ProviderCode.OPENAI.code()).isEqualTo((short) 2);
      assertThat(ProviderCode.DEEPSEEK.code()).isEqualTo((short) 3);
      assertThat(ProviderCode.KIMI.code()).isEqualTo((short) 4);
      assertThat(ProviderCode.GLM.code()).isEqualTo((short) 5);
      assertThat(ProviderCode.OLLAMA.code()).isEqualTo((short) 6);
      assertThat(ProviderCode.LMSTUDIO.code()).isEqualTo((short) 7);
      assertThat(ProviderCode.CUSTOM.code()).isEqualTo((short) 99);
    }

    @Test
    @DisplayName("每个 kind 编码都能往返")
    void roundTrip() {
      for (ProviderCode code : ProviderCode.values()) {
        assertThat(ProviderCode.fromCode(code.code())).isEqualTo(code);
      }
    }
  }
}
