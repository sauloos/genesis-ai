package ai.genesisbrands.model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "rss_feed_sources")
@Data
@NoArgsConstructor
public class RssFeedSource {

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String url;

    @Column(nullable = false, length = 200)
    private String title;

    /** Either "layer1" or "layer2". */
    @Column(nullable = false, length = 10)
    private String layer = "layer1";

    @Column(nullable = false)
    private boolean enabled = true;

    /** How many hours to wait between successive polls of this feed. */
    @Column(name = "check_interval_hours", nullable = false)
    private int checkIntervalHours = 24;

    @Column(name = "last_checked_at")
    private Instant lastCheckedAt;

    @Column(name = "last_item_count", nullable = false)
    private int lastItemCount = 0;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
}
