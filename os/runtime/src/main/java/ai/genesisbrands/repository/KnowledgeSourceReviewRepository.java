package ai.genesisbrands.repository;

import ai.genesisbrands.model.KnowledgeSourceReview;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface KnowledgeSourceReviewRepository extends JpaRepository<KnowledgeSourceReview, String> {

    List<KnowledgeSourceReview> findByQualityScoreIsNotNull();

    List<KnowledgeSourceReview> findByQualityScoreIsNull();

    List<KnowledgeSourceReview> findByQualityScoreGreaterThanEqual(int minScore);
}
