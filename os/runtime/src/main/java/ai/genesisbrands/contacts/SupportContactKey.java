package ai.genesisbrands.contacts;

import org.springframework.stereotype.Component;

@Component
public class SupportContactKey implements TeamContactKey {
    @Override public String key() { return "support"; }
    @Override public String label() { return "Support"; }
    @Override public String description() { return "Support address shown to clients in emails"; }
    @Override public String legacyConfigKey() { return "genesis.email.support"; }
}
