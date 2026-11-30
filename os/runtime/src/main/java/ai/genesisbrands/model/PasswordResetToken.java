package ai.genesisbrands.model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** A single-use password reset token. Only the SHA-256 hash of the emailed token is stored. */
@Entity
@Table(name = "password_reset_token", indexes = @Index(name = "idx_prt_user", columnList = "client_user_id"))
@Data
@NoArgsConstructor
public class PasswordResetToken {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "client_user_id", length = 36, nullable = false)
    private String clientUserId;

    @Column(name = "token_hash", length = 64, nullable = false, unique = true)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(nullable = false)
    private boolean used;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
}
