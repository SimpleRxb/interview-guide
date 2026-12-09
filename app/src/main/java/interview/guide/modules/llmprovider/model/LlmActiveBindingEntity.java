package interview.guide.modules.llmprovider.model;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@Entity
@Table(name = "llm_active_binding")
public class LlmActiveBindingEntity {

  @Id
  @Convert(converter = ProviderKindConverter.class)
  @Column(name = "kind", nullable = false)
  private ProviderKind kind;

  /** 指向 llm_provider_config.id，无外键；为 null 表示该类型未启用。 */
  @Column(name = "binding_id")
  private Long bindingId;

  @Column(name = "updated_at", nullable = false)
  private LocalDateTime updatedAt;

  @PrePersist
  @PreUpdate
  void touch() {
    updatedAt = LocalDateTime.now();
  }
}
