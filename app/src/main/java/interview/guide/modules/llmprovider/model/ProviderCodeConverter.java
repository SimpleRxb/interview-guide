package interview.guide.modules.llmprovider.model;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = false)
public class ProviderCodeConverter implements AttributeConverter<ProviderCode, Short> {

  @Override
  public Short convertToDatabaseColumn(ProviderCode attribute) {
    return attribute == null ? null : attribute.code();
  }

  @Override
  public ProviderCode convertToEntityAttribute(Short dbData) {
    return ProviderCode.fromCode(dbData);
  }
}
