package ai.genesisbrands.service;

import ai.genesisbrands.contacts.TeamContactKey;
import org.springframework.stereotype.Component;

@Component
public class AlertsContactKey implements TeamContactKey {
    @Override public String key() { return "alerts"; }
    @Override public String label() { return "Alerts"; }
    @Override public String description() { return "Who is emailed when a brand needs finishing by hand"; }
    @Override public String legacyConfigKey() { return "genesis.engagements.alert-email"; }
}
