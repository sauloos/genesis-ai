package ai.genesisbrands.repository;

import ai.genesisbrands.model.RssFeedSource;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RssFeedSourceRepository extends JpaRepository<RssFeedSource, String> {

    List<RssFeedSource> findByEnabledTrue();
}
