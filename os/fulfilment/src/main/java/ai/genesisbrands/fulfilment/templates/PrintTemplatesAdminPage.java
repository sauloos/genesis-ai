package ai.genesisbrands.fulfilment.templates;

import ai.genesisbrands.platform.AdminNavExtension;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** The print-templates admin page: its route and nav entry. BasicAuthFilter protects the path through the nav entry. */
@Controller
public class PrintTemplatesAdminPage {

    @GetMapping("/dashboard/print-templates")
    public String page() {
        return "forward:/print-templates.html";
    }

    @Component
    static class Nav implements AdminNavExtension {

        @Override
        public String label() {
            return "Print templates";
        }

        @Override
        public String path() {
            return "/dashboard/print-templates";
        }

        @Override
        public String description() {
            return "Products clients can print: size, bleed, options, mockups and partner SKUs.";
        }

        @Override
        public int order() {
            return 60;
        }
    }
}
