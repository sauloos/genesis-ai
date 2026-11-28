package ai.genesisbrands.config;

import ai.genesisbrands.model.SubscriptionTier;
import ai.genesisbrands.repository.SubscriptionTierRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Seeds the three default quota tiers on first boot.
 * Idempotent: skips any tier whose key already exists, so admin edits survive restarts.
 * Values here are starting defaults only — tune them in the admin at runtime.
 */
@Component
@RequiredArgsConstructor
public class SubscriptionTierSeeder implements ApplicationRunner {

    private final SubscriptionTierRepository tiers;

    @Override
    public void run(ApplicationArguments args) {
        seedIfAbsent("starter", 25,  3,  5,  2);
        seedIfAbsent("growth",  60, 10, 15,  2);
        seedIfAbsent("pro",    150, 30, 40,  2);
    }

    private void seedIfAbsent(String key, int rounds, int runs, int assets, int rolloverWeeks) {
        if (tiers.existsById(key)) return;
        tiers.save(new SubscriptionTier(key, rounds, runs, assets, rolloverWeeks));
    }
}
