package ai.genesisbrands.quota;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * One usage counter for a client within a window.
 * Counter keys are opaque strings — the platform does not interpret them.
 * Examples: "consultant.round", "improvement.run", "social.asset".
 * window_start is the ISO-week Monday (for weekly counters) or the first of the month (monthly).
 */
@Entity
@Table(name = "quota_usage",
       uniqueConstraints = @UniqueConstraint(columnNames = {"client_user_id", "counter_key", "window_start"}))
@Data
@NoArgsConstructor
public class QuotaUsage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "client_user_id", nullable = false, length = 36)
    private String clientUserId;

    /** Opaque counter key, e.g. "consultant.round". */
    @Column(name = "counter_key", nullable = false, length = 100)
    private String counterKey;

    /** Start of the window this row counts (ISO-week Monday or calendar month start). */
    @Column(name = "window_start", nullable = false)
    private Instant windowStart;

    @Column(nullable = false)
    private long count = 0;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();
}
