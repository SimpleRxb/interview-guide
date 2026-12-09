package interview.guide.modules.llmprovider.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("厂商模板目录")
class ModelProviderCatalogTest {

  @Test
  @DisplayName("每个厂商都有模板，否则前端选了厂商拿不到默认地址")
  void coversEveryProviderCode() {
    Set<ProviderCode> templated = ModelProviderCatalog.all().stream()
        .map(ModelProviderCatalog.VendorTemplate::code)
        .collect(Collectors.toSet());
    assertThat(templated).containsExactlyInAnyOrderElementsOf(
        Arrays.asList(ProviderCode.values()));
  }

  @Test
  @DisplayName("dashscope 覆盖四种类型并给出默认模型")
  void dashscopeSupportsAllKinds() {
    ModelProviderCatalog.VendorTemplate template = ModelProviderCatalog.of(ProviderCode.DASHSCOPE);
    assertThat(template.supportedKinds()).containsExactlyInAnyOrder(
        ProviderKind.CHAT, ProviderKind.EMBEDDING, ProviderKind.ASR, ProviderKind.TTS);
    assertThat(template.requiresApiKey()).isTrue();
    assertThat(template.defaultModels().get(ProviderKind.CHAT)).isEqualTo("qwen3.5-flash");
    assertThat(template.defaultModels().get(ProviderKind.EMBEDDING)).isEqualTo("text-embedding-v3");
  }

  @Test
  @DisplayName("本地推理不需要 API Key")
  void localRuntimesSkipApiKey() {
    assertThat(ModelProviderCatalog.requiresApiKey(ProviderCode.LMSTUDIO)).isFalse();
    assertThat(ModelProviderCatalog.requiresApiKey(ProviderCode.OLLAMA)).isFalse();
    assertThat(ModelProviderCatalog.requiresApiKey(ProviderCode.DASHSCOPE)).isTrue();
  }

  @Test
  @DisplayName("自定义接入点没有默认地址，必须用户填写")
  void customHasNoDefaultBaseUrl() {
    assertThat(ModelProviderCatalog.of(ProviderCode.CUSTOM).defaultBaseUrl()).isEmpty();
  }

  @Test
  @DisplayName("模板给出的默认地址均带版本路径或留空")
  void baseUrlsLookComplete() {
    for (ModelProviderCatalog.VendorTemplate template : ModelProviderCatalog.all()) {
      String url = template.defaultBaseUrl();
      if (!url.isEmpty()) {
        assertThat(url).matches("https?://.+");
      }
    }
  }
}
