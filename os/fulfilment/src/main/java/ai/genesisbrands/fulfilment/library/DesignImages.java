package ai.genesisbrands.fulfilment.library;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetStore;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ProductPhoto;
import ai.genesisbrands.fulfilment.photos.MockupColours;
import ai.genesisbrands.fulfilment.photos.ProductPhotoService;
import ai.genesisbrands.fulfilment.render.BookSpread;
import ai.genesisbrands.fulfilment.render.Cylinder;
import ai.genesisbrands.fulfilment.render.Decoration;
import ai.genesisbrands.fulfilment.render.Decorations;
import ai.genesisbrands.fulfilment.render.LogoTone;
import ai.genesisbrands.fulfilment.render.MockupCompositor;
import ai.genesisbrands.fulfilment.render.PrintSpec;
import ai.genesisbrands.fulfilment.render.TwoUpScene;
import ai.genesisbrands.fulfilment.resources.ResourceService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;

/**
 * The pictures of a client's design: its flat preview, the design on its product's photos and
 * both sides of a two-sided design. Shared by the signed-in client's library and the connectors,
 * so both doors serve the same bytes. Every method takes the already-authenticated client and
 * answers 404 for an asset that is not theirs.
 */
@Service
@RequiredArgsConstructor
public class DesignImages {

    private final LibraryService library;
    private final ClientAssetStore store;
    private final PrintTemplateRepository templates;
    private final ObjectMapper json;
    private final ProductPhotoService photos;
    private final ResourceService resources;
    private final ObjectProvider<DesignTones> tones;

    /** The flat preview PNG of the design. */
    public byte[] preview(String clientRef, String assetId) throws IOException {
        ClientAsset a = owned(clientRef, assetId);
        if (a.getPreviewKey() == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No preview");
        return store.get(clientRef, a.getPreviewKey());
    }

    /** The design composited onto one of its product's photos (JPEG), in the default decoration. */
    public byte[] mockup(String clientRef, String assetId, String templateId, String photoId, String colour, Integer turn)
        throws IOException {
        return mockup(clientRef, assetId, templateId, photoId, colour, turn, null);
    }

    /**
     * The design composited onto one of its product's photos (JPEG), stitched or printed as the
     * named decoration shows it (an unknown one shows the default); cached per photo version.
     */
    public byte[] mockup(String clientRef, String assetId, String templateId, String photoId, String colour, Integer turn,
                         String decorationKey) throws IOException {
        return mockup(clientRef, assetId, templateId, photoId, colour, turn, decorationKey, null);
    }

    /**
     * As above, with the logo in a tone ({@link ai.genesisbrands.fulfilment.render.LogoTone}): the
     * design's dark or light version when the tone is not its own. A null tone shows the design as made.
     */
    public byte[] mockup(String clientRef, String assetId, String templateId, String photoId, String colour, Integer turn,
                         String decorationKey, String tone) throws IOException {
        ClientAsset a = owned(clientRef, assetId);
        if (a.getPreviewKey() == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No preview");
        PrintTemplate raw = templates.findById(templateId).filter(x -> !x.isDigitalOnly())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such product"));
        PrintTemplate t = Decorations.effective(raw,
            Decorations.find(raw.getPrintSpecJson(), decorationKey).map(Decorations.Option::key).orElse(null));
        ProductPhoto p = photos.find(photoId).filter(x -> photos.belongsTo(x, t))
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such photo"));
        long designVersion = a.getUpdatedAt() == null ? 0 : a.getUpdatedAt().toEpochMilli();
        // Only a colour the product is sold in, and only on a photo that can be recoloured.
        String hex = ProductPhotoService.recolourable(p) && colour != null
            ? MockupColours.find(swatches(t), colour).map(MockupColours.Swatch::hex).orElse(null) : null;
        Decoration decoration = Decoration.of(t.getPrintSpecJson());
        Cylinder cyl = t.getPrintSpecJson() == null ? null : Cylinder.of(PrintSpec.parse(t.getPrintSpecJson(), json));
        int view = cyl == null ? 0 : Cylinder.view(turn);
        // An open-book photo shows two inside pages of a multi-page design instead of its cover.
        String spread = photos.transform(p).spread() ? pdfKey(a) : null;
        String formatKey = "mockup-" + p.getId() + "-" + p.version() + "-" + designVersion
            + (hex == null ? "" : "-" + hex.substring(1)) + decoration.cacheTag()
            + (cyl == null ? "" : "-w" + view) + (photos.round(p) ? "-round" : "")
            + (photos.transform(p).wrap() ? "-aop" : "")
            + (spread != null ? "-spread" : toned(clientRef, a, t, tone) ? "-t" + tone : "");
        String key = ClientAssetStore.keyFor(clientRef, a.getId(), formatKey);
        byte[] jpg;
        try {
            jpg = store.get(clientRef, key);
        } catch (IOException | RuntimeException miss) {
            byte[] art = spread != null ? spreadArt(clientRef, a, spread)
                : toned(clientRef, a, t, tone) ? tones.getObject().preview(clientRef, a, t, tone)
                : store.get(clientRef, a.getPreviewKey());
            jpg = photos.composite(p, art, hex, decoration, cyl, view);
            try {
                store.put(clientRef, a.getId(), formatKey, jpg);
            } catch (IOException ignored) {
                // serve it anyway; the next view composites again
            }
        }
        return jpg;
    }

    /**
     * Both sides of a flat two-sided design (a business card) on a desk, front over back (JPEG);
     * cached per design version. 404 when the design does not have two flat sides.
     */
    public byte[] twoUp(String clientRef, String assetId) throws IOException {
        ClientAsset a = owned(clientRef, assetId);
        List<ClientAssetStore.StoredFormat> formats = storedFormats(a);
        PrintSpec spec = a.getTemplateId() == null ? null : templates.findById(a.getTemplateId())
            .filter(t -> t.getPrintSpecJson() != null)
            .map(t -> PrintSpec.parse(t.getPrintSpecJson(), json)).orElse(null);
        if (!TwoUpScene.fits(spec, formats)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No two sides");
        long designVersion = a.getUpdatedAt() == null ? 0 : a.getUpdatedAt().toEpochMilli();
        String formatKey = "two-up-" + designVersion;
        String key = ClientAssetStore.keyFor(clientRef, a.getId(), formatKey);
        byte[] jpg;
        try {
            jpg = store.get(clientRef, key);
        } catch (IOException | RuntimeException miss) {
            List<String> sides = TwoUpScene.sideKeys(formats);
            jpg = TwoUpScene.jpg(MockupCompositor.read(store.get(clientRef, sides.get(0))),
                MockupCompositor.read(store.get(clientRef, sides.get(1))));
            try {
                store.put(clientRef, a.getId(), formatKey, jpg);
            } catch (IOException ignored) {
                // serve it anyway; the next view draws it again
            }
        }
        return jpg;
    }

    /** The storage key of the design's PDF (a brand book), or null when it has none. */
    private String pdfKey(ClientAsset a) {
        return storedFormats(a).stream().filter(f -> "application/pdf".equals(f.mime()))
            .map(ClientAssetStore.StoredFormat::storageKey).findFirst().orElse(null);
    }

    /** Two inside pages of the PDF side by side (PNG), or the flat preview when it has none. */
    private byte[] spreadArt(String clientRef, ClientAsset a, String pdfKey) throws IOException {
        java.util.Optional<java.awt.image.BufferedImage> s = BookSpread.of(store.get(clientRef, pdfKey));
        return s.isPresent() ? MockupCompositor.encode(s.get(), "png") : store.get(clientRef, a.getPreviewKey());
    }

    /** True when the tone asks for a version other than the design as made. */
    private boolean toned(String clientRef, ClientAsset a, PrintTemplate t, String tone) {
        if (!LogoTone.isTone(tone) || !DesignTones.supports(t)) return false;
        DesignTones dt = tones.getIfAvailable();
        return dt != null && !tone.equals(dt.ink(clientRef, a).mainTone());
    }

    private List<MockupColours.Swatch> swatches(PrintTemplate t) {
        return MockupColours.of(t.getOptionsSchemaJson(), resources.offeredColours(t));
    }

    private List<ClientAssetStore.StoredFormat> storedFormats(ClientAsset a) {
        try {
            return a.getFormatsJson() == null ? List.of()
                : json.readValue(a.getFormatsJson(), new TypeReference<List<ClientAssetStore.StoredFormat>>() {});
        } catch (IOException e) {
            return List.of();
        }
    }

    private ClientAsset owned(String clientRef, String assetId) {
        return library.ownedAsset(clientRef, assetId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such asset"));
    }
}
