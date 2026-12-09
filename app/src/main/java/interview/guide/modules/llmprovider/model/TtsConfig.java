package interview.guide.modules.llmprovider.model;

public record TtsConfig(
    String model,
    String voice,
    String format,
    Integer sampleRate,
    String mode,
    String languageType,
    Float speechRate,
    Integer volume
) implements KindConfig {
}
