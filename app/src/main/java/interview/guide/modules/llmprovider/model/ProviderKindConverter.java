package interview.guide.modules.llmprovider.model;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = false)
public class ProviderKindConverter implements AttributeConverter<ProviderKind, Short> {

  @Override
  public Short convertToDatabaseColumn(ProviderKind attribute) {
    return attribute == null ? null : attribute.code();
  }

  @Override
  public ProviderKind convertToEntityAttribute(Short dbData) {
    return ProviderKind.fromCode(dbData);
  }
}
