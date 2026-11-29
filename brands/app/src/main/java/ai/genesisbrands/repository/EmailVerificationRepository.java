package ai.genesisbrands.repository;

import ai.genesisbrands.model.EmailVerification;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface EmailVerificationRepository extends JpaRepository<EmailVerification, String> {

    Optional<EmailVerification> findByTokenAndUsedAtIsNull(String token);

    void deleteByClientUserIdAndUsedAtIsNull(String clientUserId);
}
