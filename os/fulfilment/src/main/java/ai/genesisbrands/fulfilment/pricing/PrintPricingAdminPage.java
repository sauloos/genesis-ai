package ai.genesisbrands.fulfilment.pricing;

import ai.genesisbrands.platform.AdminNavExtension;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** The print-pricing admin page: its route and nav entry. BasicAuthFilter protects the path through the nav entry. */
@Controller
public class PrintPricingAdminPage {

    @GetMapping("/dashboard/print-pricing")
    public String page() {
        return "forward:/print-pricing.html";
    }

    @Component
    static class Nav implements AdminNavExtension {

        @Override
        public String label() {
            return "Print pricing";
        }

        @Override
        public String path() {
            return "/dashboard/print-pricing";
        }

        @Override
        public String description() {
            return "Category markups, handling, minimum margin, volume and tier discounts, rush.";
        }

        @Override
        public int order() {
            return 61;
        }
    }
}
