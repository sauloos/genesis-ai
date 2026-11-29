package ai.genesisbrands.controller;

import ai.genesisbrands.model.RssFeedSource;
import ai.genesisbrands.platform.RegisteredByConfiguration;
import ai.genesisbrands.repository.RssFeedSourceRepository;
import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import ai.genesisbrands.service.RssFeedPoller;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Admin REST endpoints for managing RSS feed sources used by {@link RssFeedPoller}.
 * Registered only via {@link ai.genesisbrands.config.RssFeedConfiguration} — never by
 * component scan.
 */
@RestController
@RequestMapping("/api/admin/rss-feeds")
@RegisteredByConfiguration
@RequiredArgsConstructor
public class RssFeedAdminController {

    private final AdminAuthHelper adminAuth;
    private final AdminSessionService adminSession;
    private final RssFeedSourceRepository feedRepository;
    private final RssFeedPoller rssFeedPoller;

    @GetMapping
    public ResponseEntity<List<RssFeedSource>> list(HttpServletRequest req) {
        if (!isAdmin(req)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        return ResponseEntity.ok(feedRepository.findAll());
    }

    @PostMapping
    public ResponseEntity<RssFeedSource> create(@RequestBody CreateFeedRequest body, HttpServletRequest req) {
        if (!isAdmin(req)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();

        RssFeedSource feed = new RssFeedSource();
        feed.setId(UUID.randomUUID().toString());
        feed.setUrl(body.url());
        feed.setTitle(body.title() != null ? body.title() : body.url());
        feed.setLayer(body.layer() != null ? body.layer() : "layer1");
        feed.setCheckIntervalHours(body.checkIntervalHours() != null ? body.checkIntervalHours() : 24);
        feed.setEnabled(true);
        feed.setCreatedAt(Instant.now());
        return ResponseEntity.status(HttpStatus.CREATED).body(feedRepository.save(feed));
    }

    @PatchMapping("/{id}")
    public ResponseEntity<RssFeedSource> patch(@PathVariable String id,
                                               @RequestBody PatchFeedRequest body,
                                               HttpServletRequest req) {
        if (!isAdmin(req)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        return feedRepository.findById(id).map(feed -> {
            if (body.enabled() != null) feed.setEnabled(body.enabled());
            if (body.checkIntervalHours() != null) feed.setCheckIntervalHours(body.checkIntervalHours());
            return ResponseEntity.ok(feedRepository.save(feed));
        }).orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id, HttpServletRequest req) {
        if (!isAdmin(req)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        if (!feedRepository.existsById(id)) return ResponseEntity.notFound().build();
        feedRepository.deleteById(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/poll")
    public ResponseEntity<RssFeedSource> poll(@PathVariable String id, HttpServletRequest req) {
        if (!isAdmin(req)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        return feedRepository.findById(id).map(feed -> {
            rssFeedPoller.pollNow(feed);
            return ResponseEntity.ok(feedRepository.findById(id).orElse(feed));
        }).orElse(ResponseEntity.notFound().build());
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private boolean isAdmin(HttpServletRequest req) {
        return adminAuth.isAdminRequest(req) || adminSession.hasValidSession(req);
    }

    // ── Request records ───────────────────────────────────────────────────────

    public record CreateFeedRequest(String url, String title, String layer, Integer checkIntervalHours) {}

    public record PatchFeedRequest(Boolean enabled, Integer checkIntervalHours) {}
}
