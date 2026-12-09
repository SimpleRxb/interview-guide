package interview.guide.modules.llmprovider.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import interview.guide.modules.llmprovider.model.ProviderCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import java.util.Map;

/**
 * config 用 Map 承载：KindConfig 是 sealed 接口，record 反序列化拿不到兄弟字段 kind，
 * 无法自动选型，落型交给 Service 的 codec.parse(kind, json)。
 */
public record SaveProviderConfigRequest(
    @NotNull ProviderKind kind,
    @NotNull ProviderCode provider,
    @NotBlank String name,
    @NotBlank String baseUrl,
    String apiKey,
    @NotNull Map<String, Object> config
) {
}
