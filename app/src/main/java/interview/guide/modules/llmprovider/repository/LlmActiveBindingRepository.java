package interview.guide.modules.llmprovider.repository;

import interview.guide.modules.llmprovider.model.LlmActiveBindingEntity;
import interview.guide.modules.llmprovider.model.ProviderKind;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LlmActiveBindingRepository extends JpaRepository<LlmActiveBindingEntity, ProviderKind> {

  /**
   * 主键上挂了 AttributeConverter，Hibernate 在 findById 的 id 转换上行为不够直观，
   * 统一用 JPQL 显式比较，避免"查不到指针行"被误判为未配置。
   */
  @Query("select b from LlmActiveBindingEntity b where b.kind = :kind")
  Optional<LlmActiveBindingEntity> findByKind(@Param("kind") ProviderKind kind);

  @Modifying
  @Query("""
      update LlmActiveBindingEntity b
         set b.bindingId = null, b.updatedAt = :now
       where b.bindingId = :bindingId""")
  int clearByBindingId(@Param("bindingId") Long bindingId, @Param("now") LocalDateTime now);
}
