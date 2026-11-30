package ai.genesisbrands.fulfilment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One row of a client's print credit ledger.
 * <ul>
 *   <li>{@code GRANT}: credit from a {@link StarterKit} (package or subscription). {@code sourceKey}
 *       ({@code kitId:once} or {@code kitId:2026-11}) makes each grant happen once.</li>
 *   <li>{@code SPEND}: part of a print order paid with one grant ({@code grantId}, {@code orderId}).</li>
 *   <li>{@code RETURN}: a cancelled order gives a spend back to the same grant.</li>
 * </ul>
 * What is left of a grant is its amount minus its spends plus its returns; it counts only until
 * {@code expiresAt}.
 */
@Entity
@Table(name = "print_credit_entries",
    uniqueConstraints = @UniqueConstraint(name = "uk_print_credit_source", columnNames = {"client_ref", "source_key"}),
    indexes = {@Index(name = "ix_print_credit_client", columnList = "client_ref"),
               @Index(name = "ix_print_credit_order", columnList = "order_id")})
@Data
@NoArgsConstructor
public class PrintCreditEntry {

    public static final String GRANT = "GRANT";
    public static final String SPEND = "SPEND";
    public static final String RETURN = "RETURN";

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "client_ref", nullable = false, length = 120)
    private String clientRef;

    @Column(nullable = false, length = 10)
    private String kind;

    /** Always positive; the kind says which way it goes. */
    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "source_key", length = 120)
    private String sourceKey;

    @Column(name = "grant_id", length = 36)
    private String grantId;

    @Column(name = "order_id", length = 36)
    private String orderId;

    @Column(length = 200)
    private String note;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        if (id == null) id = UUID.randomUUID().toString();
        if (createdAt == null) createdAt = Instant.now();
    }
}
