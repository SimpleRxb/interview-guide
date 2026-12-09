package interview.guide.modules.llmprovider.dto;

import interview.guide.modules.llmprovider.model.ModelProviderCatalog.VendorTemplate;
import interview.guide.modules.llmprovider.model.ProviderKind;
import java.util.List;
import java.util.Map;

public record VendorTemplateDTO(
    String code,
    String label,
    String defaultBaseUrl,
    boolean requiresApiKey,
    List<ProviderKind> supportedKinds,
    Map<ProviderKind, String> defaultModels
) {
  public static VendorTemplateDTO from(VendorTemplate template) {
    return new VendorTemplateDTO(template.code().name(), template.label(),
        template.defaultBaseUrl(), template.requiresApiKey(),
        List.copyOf(template.supportedKinds()), Map.copyOf(template.defaultModels()));
  }
}
