package ai.genesisbrands.fulfilment.kits;

import ai.genesisbrands.platform.AdminNavExtension;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** The starter-kits admin page: its route and nav entry. BasicAuthFilter protects the path through the nav entry. */
@Controller
public class StarterKitsAdminPage {

    @GetMapping("/dashboard/starter-kits")
    public String page() {
        return "forward:/starter-kits.html";
    }

    @Component
    static class Nav implements AdminNavExtension {

        @Override
        public String label() {
            return "Starter kits";
        }

        @Override
        public String path() {
            return "/dashboard/starter-kits";
        }

        @Override
        public String description() {
            return "What each package includes: digital assets and print drafts with free-quantity perks.";
        }

        @Override
        public int order() {
            return 62;
        }
    }
}
