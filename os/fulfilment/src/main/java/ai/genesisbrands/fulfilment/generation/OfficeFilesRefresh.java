package ai.genesisbrands.fulfilment.generation;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientAssetStore;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.render.BrandTokenResolver;
import ai.genesisbrands.fulfilment.render.BrandTokens;
import ai.genesisbrands.fulfilment.render.DefaultLayoutRenderer;
import ai.genesisbrands.fulfilment.render.LayoutComposer;
import ai.genesisbrands.fulfilment.render.OfficeFiles;
import ai.genesisbrands.service.ClientBrand;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Gives an existing asset of a kind with office files (the letterhead) its new layout and its Word
 * template and header and footer pictures, with no new AI run: the stored content and direction are
 * laid out again on the client's current brand. The stored PDF, preview and HTML are replaced in place.
 */
@Service
public class OfficeFilesRefresh {

    private static final Logger log = LoggerFactory.getLogger(OfficeFilesRefresh.class);

    private final ClientAssetRepository assets;
    private final ClientAssetStore store;
    private final ObjectMapper json;
    private final BrandTokenResolver brands;
    private final OfficeFiles office;
    private final AssetGenerationService generation;
    private final ObjectProvider<DefaultLayoutRenderer> renderer;

    public OfficeFilesRefresh(ClientAssetRepository assets, ClientAssetStore store, ObjectMapper json,
                              BrandTokenResolver brands, OfficeFiles office, AssetGenerationService generation,
                              ObjectProvider<DefaultLayoutRenderer> renderer) {
        this.assets = assets;
        this.store = store;
        this.json = json;
        this.brands = brands;
        this.office = office;
        this.generation = generation;
        this.renderer = renderer;
    }

    /**
     * Refreshes the office-file assets of one client, or of every client when {@code clientRef} is
     * null. With {@code dryRun} it only reports which would change.
     */
    public List<Map<String, Object>> refresh(String clientRef, boolean dryRun) {
        List<ClientAsset> all = clientRef == null || clientRef.isBlank() ? assets.findAll()
            : assets.findByClientRefOrderByCreatedAtDesc(clientRef);
        List<Map<String, Object>> report = new ArrayList<>();
        for (ClientAsset a : all) {
            if (!office.supports(a.getKind())) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("assetId", a.getId());
            row.put("clientRef", a.getClientRef());
            row.put("label", a.getLabel());
            try {
                row.put("status", dryRun ? "would refresh" : refreshOne(a));
            } catch (RuntimeException | IOException e) {
                log.warn("Could not refresh {}: {}", a.getId(), e.toString());
                row.put("status", "failed: " + e.getMessage());
            }
            report.add(row);
        }
        return report;
    }

    private String refreshOne(ClientAsset a) throws IOException {
        String client = a.getClientRef();
        DefaultLayoutRenderer r = renderer.getIfAvailable();
        if (r == null) return "skipped: no layout renderer in this app";
        List<ClientAssetStore.StoredFormat> formats = json.readValue(a.getFormatsJson(),
            new TypeReference<List<ClientAssetStore.StoredFormat>>() {});
        Map<String, Object> content = read(client, formats, "content");
        if (content == null) return "skipped: no stored content";
        Map<String, Object> direction = read(client, formats, "direction");
        BrandTokens brand = brandOnWhite(client, direction);
        if (brand == null) return "skipped: the client has no brand";

        PrintTemplate template;
        try {
            template = generation.template(a.getKind(), a.getTemplateId());
        } catch (IllegalArgumentException e) {
            template = generation.template(a.getKind(), null);
        }
        DefaultLayoutRenderer.RenderSet out = r.renderAll(template, brand.toMap(), content, false);
        Map<String, ClientAssetStore.StoredFormat> byKey = new LinkedHashMap<>();
        for (ClientAssetStore.StoredFormat f : formats) byKey.put(f.key(), f);
        String id = a.getId();
        if (out.pdf() != null) byKey.put("pdf", new ClientAssetStore.StoredFormat("pdf", "application/pdf", store.put(client, id, "pdf", out.pdf())));
        if (out.previewPng() != null) {
            String key = store.put(client, id, "png", out.previewPng());
            byKey.put("png", new ClientAssetStore.StoredFormat("png", "image/png", key));
            a.setPreviewKey(key);
        }
        if (out.printPng() != null) {
            byKey.put("print-png", new ClientAssetStore.StoredFormat("print-png", "image/png", store.put(client, id, "print-png", out.printPng())));
        }
        byKey.put("html", new ClientAssetStore.StoredFormat("html", "text/html",
            store.put(client, id, "html", out.html().getBytes(StandardCharsets.UTF_8))));
        for (OfficeFiles.Extra x : office.make(a.getKind(), brand, content)) {
            byKey.put(x.key(), new ClientAssetStore.StoredFormat(x.key(), x.mime(), store.put(client, id, x.key(), x.bytes())));
        }
        a.setFormatsJson(json.writeValueAsString(new ArrayList<>(byKey.values())));
        assets.save(a);
        return "refreshed";
    }

    /** The client's brand with the logo version the design used, in the colour way that reads on white paper. */
    private BrandTokens brandOnWhite(String client, Map<String, Object> direction) {
        ClientBrand b = brands.brand(client).orElse(null);
        if (b == null) return null;
        String version = direction == null || direction.get("logoVersion") == null ? null : String.valueOf(direction.get("logoVersion"));
        if (version == null || b.logo(version) == null) {
            version = b.logos().stream().filter(ClientBrand.LogoVersion::primary).map(ClientBrand.LogoVersion::key).findFirst().orElse(null);
        }
        ClientBrand.LogoVersion v = version == null ? null : b.logo(version);
        if (v == null) return brands.forClient(client).orElse(null);
        String placed = direction == null || direction.get("colourway") == null ? "full" : String.valueOf(direction.get("colourway"));
        String way = LayoutComposer.colourwayOn(v.files().keySet(), placed, "#ffffff");
        return brands.forClient(client, version, way).orElse(null);
    }

    private Map<String, Object> read(String client, List<ClientAssetStore.StoredFormat> formats, String key) {
        for (ClientAssetStore.StoredFormat f : formats) {
            if (!key.equals(f.key())) continue;
            try {
                return json.readValue(store.get(client, f.storageKey()), new TypeReference<LinkedHashMap<String, Object>>() {});
            } catch (IOException | RuntimeException e) {
                log.warn("Could not read {}: {}", key, e.getMessage());
            }
        }
        return null;
    }
}
