package ai.genesisbrands.fulfilment.library;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetStore;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.photos.MockupColours;
import ai.genesisbrands.fulfilment.render.BrandTokenResolver;
import ai.genesisbrands.fulfilment.render.BrandTokens;
import ai.genesisbrands.fulfilment.render.Decorations;
import ai.genesisbrands.fulfilment.render.DefaultLayoutRenderer;
import ai.genesisbrands.fulfilment.render.FaceContent;
import ai.genesisbrands.fulfilment.render.LogoTone;
import ai.genesisbrands.fulfilment.render.PrintSpec;
import ai.genesisbrands.fulfilment.resources.ResourceService;
import ai.genesisbrands.service.ClientBrand;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A design's logo tone per product colour ({@link LogoTone}): what it looks like now, which tone
 * each colour takes, and the dark or light version of the design, rendered once on first use and
 * kept beside the design. The client's choice lives in the product's {@code logoTone} option.
 * Only designs printed without a background (merch) have tones; everything else keeps its look.
 */
@Service
public class DesignTones {

    private static final Logger log = LoggerFactory.getLogger(DesignTones.class);
    private static final int MAX_CACHED = 500;

    private final LibraryService library;
    private final ClientAssetStore store;
    private final ObjectMapper json;
    private final ResourceService resources;
    private final BrandTokenResolver brands;
    private final ObjectProvider<DefaultLayoutRenderer> renderer;

    private final Map<String, LogoTone.Ink> inks = new ConcurrentHashMap<>();
    private final Map<String, Object> locks = new ConcurrentHashMap<>();

    public DesignTones(LibraryService library, ClientAssetStore store, ObjectMapper json, ResourceService resources,
                       BrandTokenResolver brands, ObjectProvider<DefaultLayoutRenderer> renderer) {
        this.library = library;
        this.store = store;
        this.json = json;
        this.resources = resources;
        this.brands = brands;
        this.renderer = renderer;
    }

    /** One tone's files of a design: its preview and its print files (either may be null). */
    public record ToneFiles(byte[] preview, String printPngKey, String pdfKey) {}

    /** True when the product prints without a background, so its logo can change tone. */
    public static boolean supports(PrintTemplate t) {
        if (t == null || t.getPrintSpecJson() == null || t.getPrintSpecJson().isBlank()) return false;
        try {
            return PrintSpec.parse(t.getPrintSpecJson(), new ObjectMapper()).transparent();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** How the design's own render looks. */
    public LogoTone.Ink ink(String clientRef, ClientAsset a) {
        if (a == null || a.getPreviewKey() == null) return LogoTone.Ink.UNKNOWN;
        String cacheKey = a.getId() + "@" + version(a);
        LogoTone.Ink cached = inks.get(cacheKey);
        if (cached != null) return cached;
        LogoTone.Ink ink;
        try {
            Object cw = direction(clientRef, a).get("colourway");
            ink = LogoTone.measure(store.get(clientRef, a.getPreviewKey()), cw == null ? null : String.valueOf(cw));
        } catch (IOException | RuntimeException e) {
            log.warn("Could not measure design {}: {}", a.getId(), e.getMessage());
            return LogoTone.Ink.UNKNOWN;
        }
        if (inks.size() > MAX_CACHED) inks.clear();
        inks.put(cacheKey, ink);
        return ink;
    }

    /**
     * The product colour a new design (a kit draft) should be shown and sold in: the template's
     * first colour when the design reads on it as made, else the colour it reads on best. Null
     * when tones do not apply or the first colour is fine.
     */
    public String readableColour(String clientRef, PrintTemplate t, String assetId) {
        if (t == null || assetId == null || !supports(t)) return null;
        ClientAsset a = library.ownedAsset(clientRef, assetId).orElse(null);
        if (a == null) return null;
        LogoTone.Ink ink = ink(clientRef, a);
        if (ink == LogoTone.Ink.UNKNOWN) return null;
        List<MockupColours.Swatch> sw = swatches(t);
        if (sw.isEmpty()) return null;
        String tone = ink.mainTone();
        if (LogoTone.contrast(ink, tone, sw.get(0).hex()) >= LogoTone.READABLE) return null;
        MockupColours.Swatch best = null;
        double bestC = 0;
        for (MockupColours.Swatch s : sw) {
            double c = LogoTone.contrast(ink, tone, s.hex());
            if (c > bestC) {
                best = s;
                bestC = c;
            }
        }
        return best == null ? null : best.key();
    }

    /** The tone the product's design takes on one of its colours (its main tone when it has no tones). */
    public String toneFor(String clientRef, ClientResource r, String colourKey) {
        PrintTemplate t = effective(r);
        ClientAsset a = asset(clientRef, r).orElse(null);
        if (a == null || !supports(t)) return null;
        LogoTone.Ink ink = ink(clientRef, a);
        String hex = MockupColours.find(swatches(t), colourKey).map(MockupColours.Swatch::hex).orElse(null);
        return LogoTone.resolve(setting(r), ink, colourKey, hex);
    }

    /**
     * What the drawer shows: whether tones apply, the design's own tone, the choices, the client's
     * setting and, per colour, the tone it takes, the tone Auto would pick and whether it is hard to see.
     */
    public Map<String, Object> report(String clientRef, ClientResource r) {
        Map<String, Object> out = new LinkedHashMap<>();
        PrintTemplate t = effective(r);
        ClientAsset a = asset(clientRef, r).orElse(null);
        boolean on = a != null && supports(t);
        out.put("supported", on);
        LogoTone.Setting s = setting(r);
        out.put("setting", s.toMap());
        if (!on) {
            out.put("colours", List.of());
            return out;
        }
        LogoTone.Ink ink = ink(clientRef, a);
        out.put("mainTone", ink.mainTone());
        out.put("choices", ink.choices());
        List<Map<String, Object>> colours = new ArrayList<>();
        for (MockupColours.Swatch sw : swatches(t)) {
            String tone = LogoTone.resolve(s, ink, sw.key(), sw.hex());
            double c = LogoTone.contrast(ink, tone, sw.hex());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", sw.key());
            m.put("label", sw.label());
            m.put("hex", sw.hex());
            m.put("tone", tone);
            m.put("auto", LogoTone.auto(ink, sw.hex()));
            m.put("contrast", Math.round(c * 10) / 10.0);
            m.put("hardToSee", c < LogoTone.READABLE);
            colours.add(m);
        }
        out.put("colours", colours);
        return out;
    }

    /** The design's preview in a tone: its own preview for its main tone, else the tone version. */
    public byte[] preview(String clientRef, ClientAsset a, PrintTemplate effective, String tone) throws IOException {
        if (!LogoTone.isTone(tone) || tone.equals(ink(clientRef, a).mainTone()) || !supports(effective)) {
            return store.get(clientRef, a.getPreviewKey());
        }
        ToneFiles f = files(clientRef, a, effective, tone);
        return f.preview() == null ? store.get(clientRef, a.getPreviewKey()) : f.preview();
    }

    /**
     * The print file of a product line in the tone its colour takes, or empty to use the design's
     * own files (its main tone, no tones, or the tone version could not be made).
     */
    public Optional<ClientAssetStore.StoredFormat> printFile(ClientResource r, String colourKey, boolean raster) {
        String clientRef = r.getClientRef();
        try {
            String tone = toneFor(clientRef, r, colourKey);
            ClientAsset a = asset(clientRef, r).orElse(null);
            if (tone == null || a == null || tone.equals(ink(clientRef, a).mainTone())) return Optional.empty();
            ToneFiles f = files(clientRef, a, effective(r), tone);
            if (raster && f.printPngKey() != null) return Optional.of(new ClientAssetStore.StoredFormat("print-png", "image/png", f.printPngKey()));
            if (f.pdfKey() != null) return Optional.of(new ClientAssetStore.StoredFormat("pdf", "application/pdf", f.pdfKey()));
            if (f.printPngKey() != null) return Optional.of(new ClientAssetStore.StoredFormat("print-png", "image/png", f.printPngKey()));
        } catch (IOException | RuntimeException e) {
            log.warn("No {} print file for product {}: {}", colourKey, r.getId(), e.getMessage());
        }
        return Optional.empty();
    }

    // ---- the tone version ------------------------------------------------------------------

    private ToneFiles files(String clientRef, ClientAsset a, PrintTemplate t, String tone) throws IOException {
        String base = "tone-" + tone + "-" + version(a) + "-" + t.getId();
        Object lock = locks.computeIfAbsent(a.getId(), k -> new Object());
        synchronized (lock) {
            try {
                byte[] preview = store.get(clientRef, ClientAssetStore.keyFor(clientRef, a.getId(), base + "-png"));
                if (preview != null && preview.length > 0) {
                    return new ToneFiles(preview, existing(clientRef, a, base + "-print-png"), existing(clientRef, a, base + "-pdf"));
                }
            } catch (IOException | RuntimeException miss) {
                // not rendered yet
            }
            DefaultLayoutRenderer r = renderer.getIfAvailable();
            if (r == null || !r.canRasterize()) return new ToneFiles(null, null, null);
            Map<String, Object> direction = direction(clientRef, a);
            BrandTokens tokens = toneTokens(clientRef, direction, tone);
            Map<String, Object> content = LogoTone.content(FaceContent.clean(content(clientRef, a)));
            DefaultLayoutRenderer.RenderSet out = r.renderAll(t, LogoTone.tokens(tokens, tone).toMap(), content, false);
            String png = out.previewPng() == null ? null : store.put(clientRef, a.getId(), base + "-png", out.previewPng());
            String print = out.printPng() == null ? null : store.put(clientRef, a.getId(), base + "-print-png", out.printPng());
            String pdf = out.pdf() == null ? null : store.put(clientRef, a.getId(), base + "-pdf", out.pdf());
            log.info("Rendered the {} logo version of design {} ({})", tone, a.getId(), png == null ? "no preview" : "ok");
            return new ToneFiles(out.previewPng(), print, pdf);
        }
    }

    /**
     * The brand with the logo in the tone: the logo family's own one-colour or reversed file when
     * the placed version has one, else the placed logo recoloured to the ink.
     */
    BrandTokens toneTokens(String clientRef, Map<String, Object> direction, String tone) {
        String version = direction.get("logoVersion") instanceof String v ? v : null;
        String colourway = direction.get("colourway") instanceof String c ? c : null;
        String family = LogoTone.colourwayOf(tone);
        if (version != null) {
            ClientBrand b = brands.brand(clientRef).orElse(null);
            ClientBrand.LogoVersion lv = b == null ? null : b.logo(version);
            if (lv != null && lv.files().containsKey(family)) {
                Optional<BrandTokens> own = brands.forClient(clientRef, version, family);
                if (own.isPresent()) return own.get();
            }
        }
        BrandTokens t = (version == null ? brands.forClient(clientRef) : brands.forClient(clientRef, version, colourway))
            .orElse(BrandTokens.sampleBrand());
        return recolour(t, LogoTone.inkOf(tone));
    }

    static BrandTokens recolour(BrandTokens t, String ink) {
        if (t.logoSvg() != null && !t.logoSvg().isBlank()) {
            return new BrandTokens(t.name(), t.tagline(), t.primary(), t.secondary(), t.accent(), t.neutral(), t.paper(),
                t.headingFont(), t.bodyFont(), LogoTone.recolourSvg(t.logoSvg(), ink), t.logoDataUri(), t.logoUrl(), t.sample());
        }
        String uri = t.logoDataUri();
        if (uri == null || !uri.startsWith("data:") || !uri.contains(";base64,")) return t;
        try {
            byte[] bytes = Base64.getDecoder().decode(uri.substring(uri.indexOf(";base64,") + 8));
            byte[] png = LogoTone.recolourRaster(bytes, ink);
            return t.withLogoDataUri("data:image/png;base64," + Base64.getEncoder().encodeToString(png));
        } catch (IOException | IllegalArgumentException e) {
            log.warn("Could not recolour the logo: {}", e.getMessage());
            return t;
        }
    }

    // ---- helpers ---------------------------------------------------------------------------

    private String existing(String clientRef, ClientAsset a, String formatKey) {
        String key = ClientAssetStore.keyFor(clientRef, a.getId(), formatKey);
        try {
            byte[] b = store.get(clientRef, key);
            return b == null || b.length == 0 ? null : key;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private PrintTemplate effective(ClientResource r) {
        return Decorations.effective(resources.templateOf(r), resources.optionsOf(r));
    }

    private Optional<ClientAsset> asset(String clientRef, ClientResource r) {
        return r.getAssetId() == null ? Optional.empty() : library.ownedAsset(clientRef, r.getAssetId());
    }

    private LogoTone.Setting setting(ClientResource r) {
        return LogoTone.Setting.of(resources.optionsOf(r).get(LogoTone.OPTION));
    }

    private List<MockupColours.Swatch> swatches(PrintTemplate t) {
        return MockupColours.of(t.getOptionsSchemaJson(), resources.offeredColours(t));
    }

    private static long version(ClientAsset a) {
        return a.getUpdatedAt() == null ? 0 : a.getUpdatedAt().toEpochMilli();
    }

    private Map<String, Object> direction(String clientRef, ClientAsset a) {
        return readJson(clientRef, a, "direction");
    }

    private Map<String, Object> content(String clientRef, ClientAsset a) {
        return readJson(clientRef, a, "content");
    }

    private Map<String, Object> readJson(String clientRef, ClientAsset a, String formatKey) {
        try {
            if (a.getFormatsJson() == null) return Map.of();
            List<ClientAssetStore.StoredFormat> formats =
                json.readValue(a.getFormatsJson(), new TypeReference<List<ClientAssetStore.StoredFormat>>() {});
            for (ClientAssetStore.StoredFormat f : formats) {
                if (formatKey.equals(f.key())) {
                    return json.readValue(store.get(clientRef, f.storageKey()), new TypeReference<LinkedHashMap<String, Object>>() {});
                }
            }
        } catch (IOException | RuntimeException e) {
            log.warn("Could not read {} of design {}: {}", formatKey, a.getId(), e.getMessage());
        }
        return Map.of();
    }
}
