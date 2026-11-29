package ai.genesisbrands.fulfilment.orders;

import ai.genesisbrands.platform.AdminNavExtension;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** The print-partner and print-order admin pages: nav entries and routes. BasicAuthFilter protects both paths. */
@Controller
public class FulfilmentAdminPages {

    @GetMapping("/dashboard/print-partners")
    public String partners() {
        return "forward:/print-partners.html";
    }

    @GetMapping("/dashboard/print-orders")
    public String orders() {
        return "forward:/print-orders.html";
    }

    @Component
    static class PartnersNav implements AdminNavExtension {
        @Override
        public String label() {
            return "Print partners";
        }

        @Override
        public String path() {
            return "/dashboard/print-partners";
        }

        @Override
        public String description() {
            return "Which print partners are connected, and the rules that choose between them.";
        }
    }

    @Component
    static class OrdersNav implements AdminNavExtension {
        @Override
        public String label() {
            return "Print orders";
        }

        @Override
        public String path() {
            return "/dashboard/print-orders";
        }

        @Override
        public String description() {
            return "Every client print order: status, partner, errors, cancel and retry.";
        }
    }
}
