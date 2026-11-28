package ai.genesisbrands.controller;

import ai.genesisbrands.model.SubscriptionTier;
import ai.genesisbrands.repository.SubscriptionTierRepository;
import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Admin CRUD for subscription quota tiers.
 * All mutations require a real admin session (same pattern as ProductController).
 * GET is public (X-Api-Key only) so the admin UI can read without an admin session cookie.
 */
@RestController
@RequestMapping("/api/admin/subscription-tiers")
@RequiredArgsConstructor
public class SubscriptionTierController {

    private final SubscriptionTierRepository tiers;
    private final AdminAuthHelper adminAuth;
    private final AdminSessionService adminSession;

    @GetMapping
    public List<SubscriptionTier> list() {
        return tiers.findAll();
    }

    @GetMapping("/{tierKey}")
    public ResponseEntity<SubscriptionTier> get(@PathVariable String tierKey) {
        return tiers.findById(tierKey)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PutMapping("/{tierKey}")
    public ResponseEntity<SubscriptionTier> update(@PathVariable String tierKey,
                                                    @RequestBody TierRequest req,
                                                    HttpServletRequest http) {
        if (!authorized(http)) return ResponseEntity.status(401).build();
        SubscriptionTier tier = tiers.findById(tierKey)
                .orElse(new SubscriptionTier(tierKey, 0, 0, 0, 2));
        tier.setConsultantRoundsPerWeek(req.consultantRoundsPerWeek());
        tier.setImprovementRunsPerMonth(req.improvementRunsPerMonth());
        tier.setSocialAssetsPerMonth(req.socialAssetsPerMonth());
        tier.setRolloverMaxWeeks(req.rolloverMaxWeeks());
        return ResponseEntity.ok(tiers.save(tier));
    }

    private boolean authorized(HttpServletRequest req) {
        return adminAuth.isAdminRequest(req) || adminSession.hasValidSession(req);
    }

    record TierRequest(int consultantRoundsPerWeek, int improvementRunsPerMonth,
                       int socialAssetsPerMonth, int rolloverMaxWeeks) {}
}
