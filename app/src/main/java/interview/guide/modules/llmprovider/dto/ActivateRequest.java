package interview.guide.modules.llmprovider.dto;

import jakarta.validation.constraints.NotNull;
import interview.guide.modules.llmprovider.model.ProviderKind;

/** id 为 null 表示取消该类型的启用。 */
public record ActivateRequest(@NotNull ProviderKind kind, Long id) {
}
