package interview.guide.modules.llmprovider.model;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "llm_provider_config",
    uniqueConstraints = @UniqueConstraint(name = "uk_llm_provider_kind_name",
        columnNames = {"kind", "name"}))
public class LlmProviderEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Convert(converter = ProviderKindConverter.class)
  @Column(name = "kind", nullable = false)
  private ProviderKind kind;

  @Convert(converter = ProviderCodeConverter.class)
  @Column(name = "provider", nullable = false)
  private ProviderCode provider;

  @Column(nullable = false, length = 128)
  private String name;

  @Column(name = "base_url", nullable = false, length = 512)
  private String baseUrl;

  /** 本地推理厂商可以没有 key，成对约束见 V20261209 的 ck_llm_key_pair。 */
  @Column(name = "api_key_ciphertext", length = 4096)
  private String apiKeyCiphertext;

  @Column(name = "api_key_nonce", length = 64)
  private String apiKeyNonce;

  /** KindConfig 的 JSON 序列化结果，字段随 kind 变化。 */
  @Column(nullable = false, columnDefinition = "text")
  private String config;

  @Column(name = "created_at", nullable = false)
  private LocalDateTime createdAt;

  @Column(name = "updated_at", nullable = false)
  private LocalDateTime updatedAt;

  @PrePersist
  void prePersist() {
    LocalDateTime now = LocalDateTime.now();
    if (createdAt == null) {
      createdAt = now;
    }
    updatedAt = now;
  }

  @PreUpdate
  void preUpdate() {
    updatedAt = LocalDateTime.now();
  }
}
