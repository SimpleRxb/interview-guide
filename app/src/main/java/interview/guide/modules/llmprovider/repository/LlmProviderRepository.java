package interview.guide.modules.llmprovider.repository;

import interview.guide.modules.llmprovider.model.LlmProviderEntity;
import interview.guide.modules.llmprovider.model.ProviderKind;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LlmProviderRepository extends JpaRepository<LlmProviderEntity, Long> {

  boolean existsByKindAndName(ProviderKind kind, String name);

  List<LlmProviderEntity> findAllByOrderByKindAscNameAsc();
}
