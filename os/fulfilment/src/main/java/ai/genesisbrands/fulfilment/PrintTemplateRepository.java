package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Repository for {@link PrintTemplate}. */
public interface PrintTemplateRepository extends JpaRepository<PrintTemplate, String> {

    List<PrintTemplate> findByActiveTrueOrderByCategoryAscNameAsc();
    List<PrintTemplate> findByAssetKindAndActiveTrue(String assetKind);
}
