package interview.guide.modules.llmprovider.model;

public record AsrConfig(
    String url,
    String model,
    String language,
    String format,
    Integer sampleRate,
    Boolean enableTurnDetection,
    String turnDetectionType,
    Float turnDetectionThreshold,
    Integer turnDetectionSilenceDurationMs
) implements KindConfig {
}
