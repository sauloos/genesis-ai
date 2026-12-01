package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Repository for {@link ProductPhoto}. */
public interface ProductPhotoRepository extends JpaRepository<ProductPhoto, String> {

    List<ProductPhoto> findByAssetKindOrderBySortOrderAscCreatedAtAsc(String assetKind);

    List<ProductPhoto> findByTemplateIdAndActiveTrueOrderBySortOrderAscCreatedAtAsc(String templateId);

    List<ProductPhoto> findByAssetKindAndTemplateIdIsNullAndActiveTrueOrderBySortOrderAscCreatedAtAsc(String assetKind);

    List<ProductPhoto> findByStatus(String status);

    List<ProductPhoto> findByMaskStatus(String maskStatus);

    List<ProductPhoto> findByPlaceStatus(String placeStatus);
}
