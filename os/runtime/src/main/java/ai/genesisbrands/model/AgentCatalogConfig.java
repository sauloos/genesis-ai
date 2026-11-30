package ai.genesisbrands.model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Admin-set per-agent config, keyed by {@code agentId}. A row exists only once an
 * admin has explicitly changed a setting — absence means "use the defaults" (see
 * AgentCatalogService), not "not yet added".
 */
@Entity
@Table(name = "agent_catalog_configs")
@Data
@NoArgsConstructor
public class AgentCatalogConfig {

    @Id
    @Column(length = 64)
    private String agentId;

    @Column(name = "available_for_live_view", nullable = false)
    private boolean availableForLiveView = true;

    @Column(name = "available_for_playground", nullable = false)
    private boolean availableForPlayground = true;

    @Column(name = "ab_compare_enabled", nullable = false)
    private boolean abCompareEnabled = false;

    @Column(name = "tools_enabled", nullable = false)
    private boolean toolsEnabled = false;

    /** Opt-in exposure through the external Agent connectors (MCP + REST). Off by default —
     *  unlike live view, a missing row never means "exposed". */
    @Column(name = "available_for_connectors", nullable = false)
    private boolean availableForConnectors = false;

    /** Opt-in reachability by customers through the Consultant's tools only (default off). An
     *  agent with this on and live view off is invisible on customer surfaces but callable by
     *  the customer-aware Consultant — see AgentCatalogService.requireAvailableForCustomerTools. */
    @Column(name = "available_for_consultant", nullable = false)
    private boolean availableForConsultant = false;

    /** Admin override of the customer-facing name; null means the agent's own default. */
    @Column(name = "customer_label", length = 120)
    private String customerLabel;

    /** Admin override of the customer-facing description; null means the agent's own default. */
    @Column(name = "customer_description", length = 500)
    private String customerDescription;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();
}
