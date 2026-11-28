package ai.genesisbrands.model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A named quota tier (e.g. "starter", "growth", "pro").
 * Values are admin-editable at runtime — never hardcode quota numbers in Java.
 */
@Entity
@Table(name = "subscription_tiers")
@Data
@NoArgsConstructor
public class SubscriptionTier {

    /** Short, stable key (e.g. "starter", "growth", "pro"). Also used in genesis.quotas.grant-tiers map. */
    @Id
    @Column(name = "tier_key", length = 50)
    private String tierKey;

    /** Consultant message exchanges allowed per week (rolling ISO-week window). */
    @Column(name = "consultant_rounds_per_week", nullable = false)
    private int consultantRoundsPerWeek;

    /** Agent improvement runs (regenerations) allowed per calendar month. */
    @Column(name = "improvement_runs_per_month", nullable = false)
    private int improvementRunsPerMonth;

    /** Social asset generations allowed per calendar month. */
    @Column(name = "social_assets_per_month", nullable = false)
    private int socialAssetsPerMonth;

    /** Unused Consultant rounds bank into the following week, up to this many weeks' worth. 0 = no rollover. */
    @Column(name = "rollover_max_weeks", nullable = false)
    private int rolloverMaxWeeks = 2;

    public SubscriptionTier(String tierKey, int consultantRoundsPerWeek,
                             int improvementRunsPerMonth, int socialAssetsPerMonth,
                             int rolloverMaxWeeks) {
        this.tierKey = tierKey;
        this.consultantRoundsPerWeek = consultantRoundsPerWeek;
        this.improvementRunsPerMonth = improvementRunsPerMonth;
        this.socialAssetsPerMonth = socialAssetsPerMonth;
        this.rolloverMaxWeeks = rolloverMaxWeeks;
    }
}
