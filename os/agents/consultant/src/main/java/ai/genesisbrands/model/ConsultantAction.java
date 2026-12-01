package ai.genesisbrands.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * An action the customer Consultant proposed in chat and only the client can run, by pressing
 * Confirm on the card the chat shows (for example a regeneration that spends an improvement run).
 * The model never confirms: a tool records the proposal, the client decides. Status is a plain
 * string column (PENDING, CONFIRMED, DECLINED, FAILED, EXPIRED) so new states need no schema fix.
 */
@Entity
@Table(name = "consultant_action", indexes = @Index(name = "ix_consultant_action_client", columnList = "clientUserId,status"))
@Getter
@Setter
public class ConsultantAction {

    public static final String PENDING = "PENDING";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String DECLINED = "DECLINED";
    public static final String FAILED = "FAILED";
    public static final String EXPIRED = "EXPIRED";

    @Id
    private String id;

    @Column(nullable = false)
    private String clientUserId;

    /** The {@code ConsultantActionHandler} that runs it. */
    @Column(nullable = false)
    private String type;

    @Column(nullable = false)
    private String status;

    private String title;

    @Column(columnDefinition = "TEXT")
    private String detail;

    /** What confirming costs, in the client's words ("Uses 1 of your 7 improvement runs left this month"). */
    private String cost;

    /** Set when the client cannot confirm right now (no runs left); the card says why. */
    @Column(columnDefinition = "TEXT")
    private String blockedReason;

    private String actionUrl;
    private String actionLabel;

    @Column(columnDefinition = "TEXT")
    private String paramsJson;

    @Column(columnDefinition = "TEXT")
    private String resultMessage;

    /** After a successful run: a next step for the client, and a picture of what was made. */
    @Column(columnDefinition = "TEXT")
    private String resultUrl;
    private String resultLabel;
    @Column(columnDefinition = "TEXT")
    private String resultImageUrl;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant decidedAt;
}
