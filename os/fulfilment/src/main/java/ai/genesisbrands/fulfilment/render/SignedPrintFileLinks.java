package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientAssetStore;
import ai.genesisbrands.fulfilment.resources.ResourceService;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.orders.PrintFileLinks;
import ai.genesisbrands.fulfilment.library.DesignTones;
import org.springframework.beans.factory.ObjectProvider;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The {@link PrintFileLinks} implementation: signed, expiring public links to a resource's print
 * file, served by {@link PrintFileController} at {@code /api/print-files/<token>}.
 * <p>
 * The file is the resource's asset's {@code print-png} format when the template's spec prints
 * from a raster ({@code printFile: png}), else its print {@code pdf}. It is keyed by the spec's
 * first print area ({@code front}, ...) or {@code default}. The asset must belong to the
 * resource's own client. With no signing key or no public base URL
 * ({@code genesis.fulfilment.public-base-url}, falling back to
 * {@code genesis.publishing.public-base-url}) no links are issued, so submission fails cleanly.
 */
@Component
public class SignedPrintFileLinks implements PrintFileLinks {

    private static final Logger log = LoggerFactory.getLogger(SignedPrintFileLinks.class);
    static final String ROUTE = "/api/print-files/";

    private final ClientAssetRepository assets;
    private final PrintFileSigner signer;
    private final ObjectMapper mapper;
    private final String baseUrl;
    private final Duration ttl;

    public SignedPrintFileLinks(ClientAssetRepository assets, PrintFileSigner signer, ObjectMapper mapper,
                                @Value("${genesis.fulfilment.public-base-url:${genesis.publishing.public-base-url:}}") String baseUrl,
                                @Value("${genesis.fulfilment.print-files.ttl:P7D}") Duration ttl) {
        this.assets = assets;
        this.signer = signer;
        this.mapper = mapper;
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        this.ttl = ttl;
    }

    @Override
    public Map<String, String> linksFor(ClientResource resource, PrintTemplate template) {
        return linksFor(resource, template, Map.of());
    }

    /** The line's colour picks the logo tone's file (a light logo on a dark colour) when the design has tones. */
    @Override
    public Map<String, String> linksFor(ClientResource resource, PrintTemplate template, Map<String, String> lineOptions) {
        if (!signer.ready() || baseUrl.isEmpty()) {
            log.warn("Print-file links are off: set a signing key and genesis.fulfilment.public-base-url");
            return Map.of();
        }
        if (resource == null) return Map.of();

        PrintSpec spec = null;
        try {
            if (template != null && template.getPrintSpecJson() != null) spec = PrintSpec.parse(template.getPrintSpecJson(), mapper);
        } catch (IllegalArgumentException e) {
            log.warn("Template {} has an unreadable print spec: {}", template.getId(), e.getMessage());
        }
        boolean raster = spec != null && spec.rasterPrintFile();
        Optional<ClientAssetStore.StoredFormat> file;
        if (resource.getAssetId() == null) {
            file = renderedPrintFile(resource, raster);
        } else {
            Optional<ClientAsset> asset = assets.findById(resource.getAssetId())
                .filter(a -> a.getClientRef() != null && a.getClientRef().equals(resource.getClientRef()));
            if (asset.isEmpty()) return Map.of();
            file = toned(resource, lineOptions, raster).or(() -> pick(formats(asset.get()), raster));
        }
        if (file.isEmpty()) return Map.of();

        String area = spec != null && !spec.printAreas().isEmpty() && spec.printAreas().get(0).key() != null
            ? spec.printAreas().get(0).key() : "default";
        ClientAssetStore.StoredFormat f = file.get();
        String token = signer.sign(f.mime() + "\n" + f.storageKey(), Instant.now().plus(ttl));
        String ext = "image/png".equals(f.mime()) ? ".png" : ".pdf";
        Map<String, String> out = new LinkedHashMap<>();
        out.put(area, baseUrl + ROUTE + token + ext);
        return out;
    }

    /**
     * A signed public link to one stored fulfilment file, or empty when links are off (no signing
     * key or public base URL).
     */
    public Optional<String> link(String mime, String storageKey) {
        if (!signer.ready() || baseUrl.isEmpty() || storageKey == null) return Optional.empty();
        String token = signer.sign(mime + "\n" + storageKey, Instant.now().plus(ttl));
        return Optional.of(baseUrl + ROUTE + token + ("image/png".equals(mime) ? ".png" : ".pdf"));
    }

    /** The print file rendered when the proof of an asset-less resource was approved. */
    private Optional<ClientAssetStore.StoredFormat> renderedPrintFile(ClientResource resource, boolean raster) {
        if (store == null || resource.getClientRef() == null) return Optional.empty();
        String fmt = raster ? ResourceService.PRINT_PNG : ResourceService.PRINT_PDF;
        String key = ClientAssetStore.keyFor(resource.getClientRef(), resource.getId(), fmt);
        try {
            byte[] bytes = store.get(resource.getClientRef(), key);
            if (bytes == null || bytes.length == 0) return Optional.empty();
        } catch (Exception e) {
            log.warn("Resource {} has no rendered print file: {}", resource.getId(), e.getMessage());
            return Optional.empty();
        }
        return Optional.of(new ClientAssetStore.StoredFormat(fmt, raster ? "image/png" : "application/pdf", key));
    }

    private ClientAssetStore store;
    private ObjectProvider<DesignTones> tones;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTones(ObjectProvider<DesignTones> tones) {
        this.tones = tones;
    }

    private Optional<ClientAssetStore.StoredFormat> toned(ClientResource resource, Map<String, String> lineOptions, boolean raster) {
        DesignTones dt = tones == null ? null : tones.getIfAvailable();
        if (dt == null) return Optional.empty();
        String colour = lineOptions == null ? null : lineOptions.get("colour");
        if (colour == null || colour.isBlank()) colour = colourOf(resource);
        return dt.printFile(resource, colour, raster);
    }

    private String colourOf(ClientResource r) {
        try {
            if (r.getOptionsJson() == null) return null;
            com.fasterxml.jackson.databind.JsonNode c = mapper.readTree(r.getOptionsJson()).get("colour");
            return c == null || c.isNull() ? null : c.asText();
        } catch (Exception e) {
            return null;
        }
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setStore(ClientAssetStore store) {
        this.store = store;
    }

    static Optional<ClientAssetStore.StoredFormat> pick(List<ClientAssetStore.StoredFormat> formats, boolean raster) {
        List<String> order = raster ? List.of("print-png", "pdf") : List.of("pdf", "print-png");
        for (String key : order) {
            Optional<ClientAssetStore.StoredFormat> f = formats.stream().filter(x -> key.equals(x.key())).findFirst();
            if (f.isPresent()) return f;
        }
        return formats.stream().filter(x -> "application/pdf".equals(x.mime())).findFirst();
    }

    private List<ClientAssetStore.StoredFormat> formats(ClientAsset a) {
        if (a.getFormatsJson() == null || a.getFormatsJson().isBlank()) return List.of();
        try {
            return mapper.readValue(a.getFormatsJson(), new TypeReference<>() {});
        } catch (Exception e) {
            log.warn("Asset {} has unreadable formats: {}", a.getId(), e.getMessage());
            return List.of();
        }
    }
}
