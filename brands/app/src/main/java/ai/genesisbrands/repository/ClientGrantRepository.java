package ai.genesisbrands.repository;

import ai.genesisbrands.model.ClientGrant;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ClientGrantRepository extends JpaRepository<ClientGrant, String> {
    List<ClientGrant> findAllByClientUserIdOrderByGrantedAtDesc(String clientUserId);
    boolean existsByPaymentIdAndGrantKey(String paymentId, String grantKey);
    List<ClientGrant> findAllByClientUserIdAndGrantKeyStartingWith(String clientUserId, String prefix);
}
