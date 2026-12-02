package ai.genesisbrands.model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** One free get-started run that was allowed, kept to cap how many a single network address can start per day. */
@Entity
@Table(name = "free_run_log", indexes = @Index(name = "idx_free_run_ip_created", columnList = "ip,created_at"))
@Data
@NoArgsConstructor
public class FreeRunLog {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "client_user_id", length = 36)
    private String clientUserId;

    @Column(length = 64)
    private String ip;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
}
