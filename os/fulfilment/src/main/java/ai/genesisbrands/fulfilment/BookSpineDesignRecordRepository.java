package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

/** Repository for {@link BookSpineDesignRecord}, keyed by asset id. */
public interface BookSpineDesignRecordRepository extends JpaRepository<BookSpineDesignRecord, String> {
}
