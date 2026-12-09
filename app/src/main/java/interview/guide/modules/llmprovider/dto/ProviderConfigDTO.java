package interview.guide.modules.llmprovider.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import interview.guide.modules.llmprovider.model.KindConfig;
import interview.guide.modules.llmprovider.model.ProviderCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import lombok.Builder;

@Builder
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ProviderConfigDTO(
    Long id,
    ProviderKind kind,
    ProviderCode provider,
    String name,
    String baseUrl,
    String maskedApiKey,
    boolean active,
    KindConfig config
) {
}
