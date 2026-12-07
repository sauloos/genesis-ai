package ai.genesisbrands.fulfilment.products;

import ai.genesisbrands.fulfilment.generation.ArtDirection;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.security.ClientAuthHelper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * My products for the signed-in client. Proofs, quotes and orders stay on
 * {@code /api/client/resources/{id}}: the ids are the same.
 */
@RestController
@RequestMapping("/api/client/products")
public class ClientProductController {

    private final ProductService products;
    private final ProductIdeas ideas;
    private final ProductDrafts drafts;
    private final KitItemRemoval removal;
    private final ClientAuthHelper clientAuth;
    private final ai.genesisbrands.fulfilment.resources.ResourceService resources;
    private final ai.genesisbrands.fulfilment.library.DesignTones tones;

    public ClientProductController(ProductService products, ProductIdeas ideas, ProductDrafts drafts, KitItemRemoval removal,
                                   ClientAuthHelper clientAuth, ai.genesisbrands.fulfilment.resources.ResourceService resources,
                                   ai.genesisbrands.fulfilment.library.DesignTones tones) {
        this.resources = resources;
        this.tones = tones;
        this.products = products;
        this.ideas = ideas;
        this.drafts = drafts;
        this.removal = removal;
        this.clientAuth = clientAuth;
    }

    /** {@code logoVersion}/{@code colourway} are set when the client started from one logo version. */
    public record DraftBody(String templateId, String colour, String instructions, String logoVersion, String colourway,
                            String stock, List<String> colours, String decoration, String photoId) {
        public DraftBody(String templateId, String colour, String instructions, String logoVersion, String colourway,
                         String stock, List<String> colours, String decoration) {
            this(templateId, colour, instructions, logoVersion, colourway, stock, colours, decoration, null);
        }

        public DraftBody(String templateId, String colour, String instructions, String logoVersion, String colourway,
                         String stock, List<String> colours) {
            this(templateId, colour, instructions, logoVersion, colourway, stock, colours, null, null);
        }

        ArtDirection direction() {
            return logoVersion == null || logoVersion.isBlank() ? ArtDirection.SHOP_DEFAULT
                : new ArtDirection(ArtDirection.LOGO_VERSION, logoVersion, colourway);
        }
    }

    public record ChangeBody(String feedback) {}

    public record UsedIn(String item, int count, List<String> productIds) {}

    @GetMapping
    public List<ProductService.Product> list(@RequestParam(defaultValue = "false") boolean all, HttpServletRequest req) {
        return products.list(clientId(req), all);
    }

    /** "Ideas for your brand": the client's logo on products they have not made yet. */
    @GetMapping("/ideas")
    public List<ProductIdeas.Idea> ideas(HttpServletRequest req) {
        return ideas.ideas(clientId(req));
    }

    @GetMapping("/ideas/{templateId}/{photoId}")
    public ResponseEntity<byte[]> idea(@PathVariable String templateId, @PathVariable String photoId, HttpServletRequest req) {
        byte[] jpg = ideas.image(clientId(req), templateId, photoId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No preview"));
        return ResponseEntity.ok()
            .contentType(MediaType.IMAGE_JPEG)
            .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600")
            .header("X-Content-Type-Options", "nosniff")
            .body(jpg);
    }

    /** The creation drawer's first step: sides, colours and whether instructions apply. */
    @GetMapping("/new/{templateId}")
    public ProductDrafts.Setup setup(@PathVariable String templateId, HttpServletRequest req) {
        return drafts.setup(clientId(req), templateId);
    }

    /** Makes a draft product (one design from the monthly allowance). */
    @PostMapping("/drafts")
    public ProductService.Product draft(@RequestBody DraftBody body, HttpServletRequest req) {
        if (body == null) throw OrderException.invalid("Choose a product to design.");
        String client = clientId(req);
        ProductService.Product made = drafts.create(client, body.templateId(), body.colour(), body.colours(), body.stock(),
            body.decoration(), body.instructions(), body.direction());
        // The shop photo the client picked in "Show it on…" stays first; a photo no longer offered is ignored.
        if (body.photoId() != null && !body.photoId().isBlank()) {
            try {
                return products.showOn(client, made.id(), body.photoId());
            } catch (OrderException e) {
                return made;
            }
        }
        return made;
    }

    public record DecorationBody(String decoration) {}

    /**
     * Changes how the product is decorated (embroidered or printed). The approval is withdrawn;
     * a decoration with different limits makes the design again for them (no design round used).
     */
    @PostMapping("/{id}/decoration")
    public ProductService.Product redecorate(@PathVariable String id, @RequestBody DecorationBody body, HttpServletRequest req) {
        return drafts.redecorate(clientId(req), id, body == null ? null : body.decoration());
    }

    /** A round of changes on a product's design (one design from the monthly allowance). */
    @PostMapping("/{id}/changes")
    public ProductService.Product change(@PathVariable String id, @RequestBody ChangeBody body, HttpServletRequest req) {
        return drafts.change(clientId(req), id, body == null ? null : body.feedback());
    }

    @PostMapping("/{id}/accept")
    public ProductService.Product accept(@PathVariable String id, HttpServletRequest req) {
        return drafts.accept(clientId(req), id);
    }

    /** Goes back to an earlier version of a draft (no design round used). */
    @PostMapping("/{id}/rounds/{assetId}/use")
    public ProductService.Product useRound(@PathVariable String id, @PathVariable String assetId, HttpServletRequest req) {
        return drafts.useRound(clientId(req), id, assetId);
    }

    /** Discards a draft that was never accepted. */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> discard(@PathVariable String id, HttpServletRequest req) {
        drafts.discard(clientId(req), id);
        return ResponseEntity.noContent().build();
    }

    /** The picture of a product laid out from the Brand kit (no artwork of its own); does not change its status. */
    @GetMapping("/{id}/preview")
    public ResponseEntity<byte[]> preview(@PathVariable String id, HttpServletRequest req) {
        var file = resources.preview(clientId(req), id);
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(file.mime()))
            .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600")
            .header("X-Content-Type-Options", "nosniff")
            .body(file.bytes());
    }

    @GetMapping("/{id}")
    public ProductService.Product get(@PathVariable String id, HttpServletRequest req) {
        return products.get(clientId(req), id);
    }

    /**
     * The logo colour of the product's design per product colour: the tone each colour takes, what
     * Auto would pick, which colours are hard to see and the choices (brand colours, dark, light).
     * The choice itself is the product's {@code logoTone} option.
     */
    @GetMapping("/{id}/logo-tones")
    public Map<String, Object> logoTones(@PathVariable String id, HttpServletRequest req) {
        String client = clientId(req);
        return tones.report(client, resources.get(client, id));
    }

    @GetMapping("/used-in")
    public UsedIn usedIn(@RequestParam String item, HttpServletRequest req) {
        List<String> ids = products.usedIn(clientId(req), item);
        return new UsedIn(item, ids.size(), ids);
    }

    /** "Your brand changed": a new draft of this product from the current brand; the old one stays. */
    @PostMapping("/{id}/refresh")
    public ProductService.Product refresh(@PathVariable String id, HttpServletRequest req) {
        return drafts.refresh(clientId(req), id);
    }

    /** The delete guard: which live products print this Brand kit item. */
    @GetMapping("/kit-removal/{assetId}")
    public KitItemRemoval.Check removalCheck(@PathVariable String assetId, HttpServletRequest req) {
        return removal.check(clientId(req), assetId);
    }

    /** Removes (archives) a Brand kit item; products using it are retired only with retireProducts=true. */
    @PostMapping("/kit-removal/{assetId}")
    public KitItemRemoval.Check remove(@PathVariable String assetId, @RequestParam(defaultValue = "false") boolean retireProducts,
                                       @RequestParam(required = false) Integer expected, HttpServletRequest req) {
        return removal.remove(clientId(req), assetId, retireProducts, expected);
    }

    @GetMapping("/usage-counts")
    public Map<String, Integer> usageCounts(HttpServletRequest req) {
        return products.usageCounts(clientId(req));
    }

    @PostMapping("/{id}/retire")
    public ProductService.Product retire(@PathVariable String id, HttpServletRequest req) {
        return products.retire(clientId(req), id);
    }

    public record ShowOnBody(String photoId) {}

    /** Shows the product on another photo ("Show it on…"); a blank photo goes back to the usual one. */
    @PostMapping("/{id}/photo")
    public ProductService.Product showOn(@PathVariable String id, @RequestBody ShowOnBody body, HttpServletRequest req) {
        return products.showOn(clientId(req), id, body == null ? null : body.photoId());
    }

    public record NameBody(String name) {}

    /** Renames the product; a blank name goes back to the default one. */
    @PostMapping("/{id}/name")
    public ProductService.Product rename(@PathVariable String id, @RequestBody NameBody body, HttpServletRequest req) {
        return products.rename(clientId(req), id, body == null ? null : body.name());
    }

    @PostMapping("/{id}/restore")
    public ProductService.Product restore(@PathVariable String id, HttpServletRequest req) {
        return products.restore(clientId(req), id);
    }

    private String clientId(HttpServletRequest req) {
        return clientAuth.resolve(req).map(ClientUser::getId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required"));
    }

    @ExceptionHandler(OrderException.class)
    public ResponseEntity<Map<String, String>> refused(OrderException e) {
        return ResponseEntity.status(e.status()).body(Map.of("message", e.getMessage()));
    }
}
