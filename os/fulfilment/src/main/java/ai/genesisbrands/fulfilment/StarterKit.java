package ai.genesisbrands.fulfilment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * An admin-managed starter kit: what a client gets when they buy one of {@code packageCodesJson}
 * (a JSON list of package/product codes, e.g. {@code ["package.basic"]}). Its items are
 * {@link StarterKitItem} rows (by {@code kitId}).
 */
@Entity
@Table(name = "starter_kits")
@Data
@NoArgsConstructor
public class StarterKit {

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(nullable = false)
    private boolean active = false;

    @Column(name = "package_codes_json", columnDefinition = "TEXT")
    private String packageCodesJson;

    /**
     * Print credit the holder of one of the codes gets, in {@link #printCreditCurrency}; null or 0
     * means none. {@link #printCreditCadence} is {@code ONCE} (one grant per client) or
     * {@code MONTHLY} (one grant per calendar month while a code is active).
     * {@link #printCreditExpiresMonths} is how long a grant can be spent: 0 or null never expires;
     * for MONTHLY, 1 = that month only, 3 = it rolls over for two more months.
     */
    @Column(name = "print_credit_amount", precision = 10, scale = 2)
    private java.math.BigDecimal printCreditAmount;

    @Column(name = "print_credit_currency", length = 3)
    private String printCreditCurrency;

    @Column(name = "print_credit_cadence", length = 10)
    private String printCreditCadence;

    @Column(name = "print_credit_expires_months")
    private Integer printCreditExpiresMonths;

    public static final String CADENCE_ONCE = "ONCE";
    public static final String CADENCE_MONTHLY = "MONTHLY";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        if (id == null) id = UUID.randomUUID().toString();
        if (createdAt == null) createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
