package ai.genesisbrands.controller;

import ai.genesisbrands.platform.AdminNavExtension;
import org.springframework.stereotype.Component;

@Component
public class QuotaNavExtension implements AdminNavExtension {

    @Override public String label() { return "Client Quota"; }
    @Override public String path()  { return "/dashboard/quota"; }

    @Override
    public String description() {
        return "Per-client subscription tier, weekly Consultant rounds and monthly improvement runs — current window usage at a glance.";
    }

    @Override public int order() { return 150; }
}
