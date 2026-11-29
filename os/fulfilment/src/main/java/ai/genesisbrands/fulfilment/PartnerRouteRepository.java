package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Repository for {@link PartnerRoute}. */
public interface PartnerRouteRepository extends JpaRepository<PartnerRoute, String> {

    List<PartnerRoute> findByActiveTrueOrderByPriorityAsc();
}
