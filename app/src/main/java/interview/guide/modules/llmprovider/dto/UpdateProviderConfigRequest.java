package interview.guide.modules.llmprovider.dto;

import java.util.Map;

/** null 字段表示不修改；apiKey 传空串表示清除已保存的 key。 */
public record UpdateProviderConfigRequest(
    String name,
    String baseUrl,
    String apiKey,
    Map<String, Object> config
) {
}
