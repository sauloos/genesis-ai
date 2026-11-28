package ai.genesisbrands.model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * One thing a client's purchase granted (the {@code grantKey} of a paid cart item, e.g.
 * {@code package.basic}). A ledger, not a policy: it records what was bought and when, so the
 * rules about what a grant allows can change without rewriting history. A payment grants each
 * key at most once.
 */
@Entity
@Table(name = "client_grants",
    uniqueConstraints = @UniqueConstraint(name = "uq_client_grant_payment_key", columnNames = {"payment_id", "grant_key"}))
@Data
@NoArgsConstructor
public class ClientGrant {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "client_user_id", nullable = false, length = 36)
    private String clientUserId;

    @Column(name = "payment_id", nullable = false, length = 36)
    private String paymentId;

    @Column(name = "grant_key", nullable = false, length = 100)
    private String grantKey;

    /** The engagement the purchase was made for, when the paying session had one. */
    @Column(name = "engagement_id", length = 36)
    private String engagementId;

    @Column(name = "granted_at", nullable = false)
    private Instant grantedAt = Instant.now();

    /** Null = this grant never expires (one-time package purchases). Set for recurring
     *  subscription grants so the client must renew when the period ends. */
    @Column(name = "expires_at")
    private Instant expiresAt;
}
