package ai.genesisbrands.fulfilment.photos;

import ai.genesisbrands.platform.AdminNavExtension;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** The product-photos admin page: its route and nav entry. BasicAuthFilter protects the path through the nav entry. */
@Controller
public class ProductPhotosAdminPage {

    @GetMapping("/dashboard/product-photos")
    public String page() {
        return "forward:/product-photos.html";
    }

    @Component
    static class Nav implements AdminNavExtension {

        @Override
        public String label() {
            return "Product photos";
        }

        @Override
        public String path() {
            return "/dashboard/product-photos";
        }

        @Override
        public String description() {
            return "Blank product photos clients' designs are placed on: upload or generate, then mark the print area.";
        }

        @Override
        public int order() {
            return 61;
        }
    }
}
