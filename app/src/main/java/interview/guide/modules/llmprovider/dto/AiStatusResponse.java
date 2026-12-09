package interview.guide.modules.llmprovider.dto;

public record AiStatusResponse(
    KindStatus chat,
    KindStatus embedding,
    KindStatus asr,
    KindStatus tts
) {
}
