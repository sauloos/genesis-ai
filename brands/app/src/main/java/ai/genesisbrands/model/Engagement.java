package ai.genesisbrands.model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "engagements")
@Data
@NoArgsConstructor
public class Engagement {

    @Id
    @Column(length = 36)
    private String id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Source source;

    @Column(name = "questionnaire_response_id")
    private String questionnaireResponseId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PENDING;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @Column(name = "eval_mode", nullable = false)
    private boolean evalMode;

    /**
     * JSON PurposePlaybookOutput — this engagement's Purpose Playbook: the client's own answers
     * synthesised with the agency's strategy. Written before the briefs, because the briefs are
     * derived from it and a document this expensive must not be lost to a failure further down.
     *
     * <p>Null on an engagement whose questionnaire carries no Layer 1 signal keys, which is every
     * engagement taken before the Purpose Playbook instrument existed. Those went through the
     * legacy question-and-answer derivation and have briefs but no playbook.
     */
    @Column(name = "purpose_playbook_json", columnDefinition = "TEXT")
    private String purposePlaybookJson;

    /** JSON array of 3 DirectionBrief objects derived by the Brain Engine. */
    @Column(name = "briefs_json", columnDefinition = "TEXT")
    private String briefsJson;

    /** JSON EngagementResults — all 5 agent outputs for all 3 directions. */
    @Column(name = "results_json", columnDefinition = "TEXT")
    private String resultsJson;

    @Column(name = "client_email")
    private String clientEmail;

    @Column(name = "client_name")
    private String clientName;

    @Column(name = "client_user_id", length = 36)
    private String clientUserId;

    /** The registered name for invoices (setup.legalName), never shown on designs. Null when not given. */
    @Column(name = "legal_name", length = 200)
    private String legalName;

    /** DirectionBrief.CreativeDirection name (ANCHORED/EVOLVED/DISRUPTIVE) once the
     *  client has picked a direction on the results page. Null until then. */
    @Column(name = "chosen_direction")
    private String chosenDirection;

    /** Paid switches of the main direction from one to another (Undo within a minute gives one back). Null = 0. */
    @Column(name = "direction_switches")
    private Integer directionSwitches;

    /** The direction the last paid switch left, and when: switching back to it soon after is an Undo. */
    @Column(name = "last_switch_from")
    private String lastSwitchFrom;

    @Column(name = "last_switch_at")
    private Instant lastSwitchAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false)
    private PaymentStatus paymentStatus = PaymentStatus.NONE;

    @Column(name = "paid_at")
    private Instant paidAt;

    /** JSON step record of the run (see EngagementProgress): every step boundary with timestamps. */
    @Column(name = "progress_json", columnDefinition = "TEXT")
    private String progressJson;

    /** Last sign of life from the process running the pipeline; a run whose beat stops is dead. */
    @Column(name = "heartbeat_at")
    private Instant heartbeatAt;

    /** How many times the run failed and was resumed automatically (0 or 1; a second failure hands over to a person). */
    @Column(name = "run_failures")
    private Integer runFailures;

    /** Set when two runs failed: a person finishes this engagement by hand. Null when no one needs to. */
    @Column(name = "hand_finish_at")
    private Instant handFinishAt;

    /** When the "taking longer than usual" email went out; set once, so it is never sent twice. */
    @Column(name = "slow_notice_sent_at")
    private Instant slowNoticeSentAt;

    /** When the "we are finishing it by hand" email went out to the client; set once. */
    @Column(name = "problem_notice_sent_at")
    private Instant problemNoticeSentAt;

    /** JSON array of one-line read-backs of the client's own answers, resolved when the engagement was created. */
    @Column(name = "read_back_json", columnDefinition = "TEXT")
    private String readBackJson;

    /**
     * The direction we suggest to the client ({@code ANCHORED}/{@code EVOLVED}/{@code DISRUPTIVE}), or null
     * to use the configured default. Never derived from the internal playbook.
     */
    @Column(name = "suggested_direction", length = 20)
    private String suggestedDirection;

    /** One plain line, drawn from the client's own answers, on why that direction is suggested; null when none. */
    @Column(name = "suggestion_reason", length = 400)
    private String suggestionReason;

    /** JSON object direction -> DirectionOutput for directions already built, so a resumed run keeps them. */
    @Column(name = "partial_directions_json", columnDefinition = "TEXT")
    private String partialDirectionsJson;

    /** Where a resumed run finds the client's answers when the engagement has no response of its own (flow engagements). */
    @Column(name = "resume_questionnaire_id", length = 36)
    private String resumeQuestionnaireId;

    @Column(name = "resume_response_id", length = 36)
    private String resumeResponseId;

    /** Set when an admin archives the engagement: it no longer makes a brand in the client's list. */
    @Column(name = "archived_at")
    private Instant archivedAt;

    public int failureCount() { return runFailures == null ? 0 : runFailures; }

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public enum Source { SIMULATION, CLIENT }
    public enum Status { PENDING, RUNNING, DONE, FAILED }
    public enum PaymentStatus { NONE, REQUESTED, PAID }
}
