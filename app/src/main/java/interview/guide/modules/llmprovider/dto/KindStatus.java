package interview.guide.modules.llmprovider.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record KindStatus(
    boolean configured,
    String provider,
    String name,
    String model
) {
  public static KindStatus notConfigured() {
    return new KindStatus(false, null, null, null);
  }
}
