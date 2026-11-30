package ai.genesisbrands.model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * A widget that belongs to a whole PageFlow rather than one Page: the app shell (header, nav,
 * aside) set once. Same shape as {@link PageWidget} but keyed by flow. At render time these are
 * merged into every page of the flow (see FlowShell.merge).
 */
@Entity
@Table(name = "flow_shell_widgets")
@Data
@NoArgsConstructor
public class FlowShellWidget {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "page_flow_id", nullable = false, length = 36)
    private String pageFlowId;

    @Column(name = "slot_key", nullable = false, length = 64)
    private String slotKey;

    @Column(name = "order_in_slot", nullable = false)
    private int orderInSlot;

    @Column(name = "widget_type", nullable = false, length = 64)
    private String widgetType;

    @Column(length = 255)
    private String label;

    @Column(name = "config_json", columnDefinition = "TEXT")
    private String configJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();
}
