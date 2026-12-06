package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientAssetStore;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.orders.PreparedPrintFiles;
import ai.genesisbrands.platform.print.CoverDimensions;
import ai.genesisbrands.platform.print.PrintPartner;
import ai.genesisbrands.platform.print.PrintReadyPreparer;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntFunction;

/**
 * The {@link PreparedPrintFiles} implementation for templates with a {@code book} spec
 * ({@link BookSpec}): it finds the {@link PrintReadyPreparer} bean for the asset's kind, asks the
 * partner for its cover size (falling back to the template's figures), stores the cover and inside
 * files next to the resource ({@code print-cover}, {@code print-inside}) and signs a link to each.
 * It never knows what the asset is; the preparer does.
 */
@Component
public class BookPrintFiles implements PreparedPrintFiles {

    private static final Logger log = LoggerFactory.getLogger(BookPrintFiles.class);
    static final String SOURCE_FORMAT = "pdf";

    private final ClientAssetRepository assets;
    private final ObjectProvider<ClientAssetStore> store;
    private final ObjectProvider<PrintReadyPreparer> preparers;
    private final SignedPrintFileLinks links;
    private final ObjectMapper mapper;
    private final ObjectProvider<PrintPartner> partners;
    private final ObjectProvider<ai.genesisbrands.fulfilment.generation.BookSpineDesigner> spines;

    /** How a draw gets the book's spine design. */
    enum Spine {
        /** Ask the designer and wait (an order prints the designed spine). */
        WAIT,
        /** Use a design already made, else start one and draw the derived spine meanwhile. */
        IF_READY
    }

    /** Partner cover sizes by SKU and page count; they only change when the partner changes the product. */
    private final Map<String, Optional<CoverDimensions>> coverSizes = new java.util.concurrent.ConcurrentHashMap<>();
    /** The last few cover sheets drawn, by asset, version and template: one book's photos and pages share one. */
    private final Map<String, CoverSheet> sheets = java.util.Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CoverSheet> eldest) {
            return size() > 6;
        }
    });

    public BookPrintFiles(ClientAssetRepository assets, ObjectProvider<ClientAssetStore> store,
                          ObjectProvider<PrintReadyPreparer> preparers, SignedPrintFileLinks links, ObjectMapper mapper,
                          ObjectProvider<PrintPartner> partners,
                          ObjectProvider<ai.genesisbrands.fulfilment.generation.BookSpineDesigner> spines) {
        this.assets = assets;
        this.store = store;
        this.preparers = preparers;
        this.links = links;
        this.mapper = mapper;
        this.partners = partners;
        this.spines = spines;
    }

    /**
     * The cover file this asset would print with on this book template, drawn for the screen: the
     * same file an order sends, at the size the template's partner gives (the template's own
     * figures when no partner answers). Empty when the template is not a book or the asset cannot
     * be made into one.
     */
    public Optional<CoverSheet> coverSheet(ClientAsset asset, PrintTemplate template) {
        BookSpec book = template == null || asset == null ? null : BookSpec.of(template.getPrintSpecJson(), mapper);
        if (book == null) return Optional.empty();
        long version = asset.getUpdatedAt() == null ? 0 : asset.getUpdatedAt().toEpochMilli();
        try {
            byte[] source = source(asset);
            ai.genesisbrands.platform.print.SpineDesign spine = spine(asset, source, Spine.IF_READY);
            String key = asset.getId() + ":" + version + ":" + template.getId() + ":" + template.getPartnerVariantsJson()
                + (spine == null ? ":derived" : ":designed");
            CoverSheet cached = sheets.get(key);
            if (cached != null) return Optional.of(cached);
            PrintSpec spec = PrintSpec.parse(template.getPrintSpecJson(), mapper);
            Map.Entry<PrintPartner, String> partnerSku = previewPartner(template);
            CoverDimensions[] used = new CoverDimensions[1];
            IntFunction<CoverDimensions> cover = n -> used[0] = (partnerSku == null ? Optional.<CoverDimensions>empty()
                : partnerCover(partnerSku.getKey(), partnerSku.getValue(), n))
                .orElseGet(() -> book.fallbackCover(spec.trimWmm(), spec.trimHmm(), n));
            PrintReadyPreparer.Prepared out = run(asset, source, spec, book, cover, spine);
            byte[] pdf = out.files().get(PrintReadyPreparer.COVER);
            if (pdf == null || used[0] == null) return Optional.empty();
            java.awt.image.BufferedImage img = BookPages.page(pdf, 0, BookPages.SCREEN_DPI).orElse(null);
            if (img == null) return Optional.empty();
            CoverSheet sheet = new CoverSheet(img, img.getWidth() / used[0].widthMm(), used[0], spine != null);
            sheets.put(key, sheet);
            return Optional.of(sheet);
        } catch (Exception e) {
            log.warn("Could not draw the cover of asset {} on template {}: {}", asset.getId(), template.getId(), e.getMessage());
            return Optional.empty();
        }
    }

    /** The first partner that makes this template, with its SKU for the default options. */
    private Map.Entry<PrintPartner, String> previewPartner(PrintTemplate template) {
        for (PrintPartner p : partners.orderedStream().toList()) {
            Optional<ai.genesisbrands.fulfilment.routing.PartnerVariants.Resolved> r =
                ai.genesisbrands.fulfilment.routing.PartnerVariants.resolve(template, p.partnerId(), Map.of(), null);
            if (r.isPresent() && r.get().sku() != null && !r.get().sku().isBlank()) return Map.entry(p, r.get().sku());
        }
        return null;
    }

    @Override
    public Optional<Files> prepare(ClientResource resource, PrintTemplate template, PrintPartner partner, String sku) {
        BookSpec book = template == null ? null : BookSpec.of(template.getPrintSpecJson(), mapper);
        if (book == null) return Optional.empty();
        ClientAsset asset = resource.getAssetId() == null ? null : assets.findById(resource.getAssetId())
            .filter(a -> a.getClientRef() != null && a.getClientRef().equals(resource.getClientRef())).orElse(null);
        if (asset == null) throw new IllegalArgumentException("This book has no file to print.");
        PrintSpec spec = PrintSpec.parse(template.getPrintSpecJson(), mapper);
        IntFunction<CoverDimensions> cover = n -> partnerCover(partner, sku, n)
            .orElseGet(() -> book.fallbackCover(spec.trimWmm(), spec.trimHmm(), n));
        byte[] source = source(asset);
        PrintReadyPreparer.Prepared out = run(asset, source, spec, book, cover, spine(asset, source, Spine.WAIT));

        ClientAssetStore s = store.getIfAvailable();
        if (s == null) throw new IllegalStateException("No file store for print files");
        Map<String, String> byArea = new LinkedHashMap<>();
        for (String role : List.of(PrintReadyPreparer.COVER, PrintReadyPreparer.INSIDE)) {
            byte[] bytes = out.files().get(role);
            if (bytes == null || bytes.length == 0) throw new IllegalStateException("The " + role + " file was not made");
            String key;
            try {
                key = s.put(resource.getClientRef(), resource.getId(), "print-" + role, bytes);
            } catch (Exception e) {
                throw new IllegalStateException("Could not store the " + role + " file: " + e.getMessage(), e);
            }
            String area = PrintReadyPreparer.COVER.equals(role) ? book.coverArea() : book.insideArea();
            byArea.put(area, links.link("application/pdf", key)
                .orElseThrow(() -> new IllegalStateException("Print-file links are off")));
        }
        return Optional.of(new Files(byArea, out.pageCount()));
    }

    @Override
    public void check(String clientRef, String assetId, PrintTemplate template) {
        BookSpec book = template == null ? null : BookSpec.of(template.getPrintSpecJson(), mapper);
        if (book == null) return;
        ClientAsset asset = assets.findByIdAndClientRef(assetId, clientRef)
            .orElseThrow(() -> new IllegalArgumentException("We could not find that file in your brand kit."));
        PrintSpec spec = PrintSpec.parse(template.getPrintSpecJson(), mapper);
        byte[] source = source(asset);
        run(asset, source, spec, book, n -> book.fallbackCover(spec.trimWmm(), spec.trimHmm(), n), null);
        // The book will be shown and may be ordered: have its spine designed meanwhile.
        spine(asset, source, Spine.IF_READY);
    }

    private PrintReadyPreparer.Prepared run(ClientAsset asset, byte[] source, PrintSpec spec, BookSpec book,
                                            IntFunction<CoverDimensions> cover, ai.genesisbrands.platform.print.SpineDesign spine) {
        PrintReadyPreparer p = preparers.orderedStream().filter(x -> x.handles(asset.getKind())).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("This file cannot be printed as a book."));
        return p.prepare(new PrintReadyPreparer.Request(asset.getKind(), source, spec.trimWmm(), spec.trimHmm(),
            spec.bleedMm(), book.minPages(), book.maxPages(), book.pageStep(), cover, spine));
    }

    /** The book's designed spine, or null for the spine derived from its covers. Never fails the draw. */
    private ai.genesisbrands.platform.print.SpineDesign spine(ClientAsset asset, byte[] source, Spine how) {
        ai.genesisbrands.fulfilment.generation.BookSpineDesigner d = spines.getIfAvailable();
        if (d == null) return null;
        try {
            if (how == Spine.WAIT) return d.design(asset, source).orElse(null);
            Optional<ai.genesisbrands.platform.print.SpineDesign> ready = d.stored(asset, source);
            if (ready.isEmpty()) d.warm(asset, source);
            return ready.orElse(null);
        } catch (RuntimeException e) {
            log.warn("No spine design for asset {}: {}", asset.getId(), e.getMessage());
            return null;
        }
    }

    private Optional<CoverDimensions> partnerCover(PrintPartner partner, String sku, int pages) {
        if (partner == null || sku == null) return Optional.empty();
        String key = partner.partnerId() + ":" + sku + ":" + pages;
        Optional<CoverDimensions> known = coverSizes.get(key);
        if (known != null) return known;
        try {
            Optional<CoverDimensions> d = partner.coverDimensions(sku, pages);
            coverSizes.put(key, d);
            return d;
        } catch (RuntimeException e) {
            log.warn("{} gave no cover size for {} ({} pages), using the template's: {}",
                partner.partnerId(), sku, pages, e.getMessage());
            return Optional.empty();
        }
    }

    private byte[] source(ClientAsset a) {
        ClientAssetStore s = store.getIfAvailable();
        if (s == null || a.getFormatsJson() == null) throw new IllegalArgumentException("This book has no file to print.");
        try {
            List<ClientAssetStore.StoredFormat> formats = mapper.readValue(a.getFormatsJson(), new TypeReference<>() {});
            for (ClientAssetStore.StoredFormat f : formats) {
                if (!SOURCE_FORMAT.equals(f.key())) continue;
                byte[] bytes = s.get(a.getClientRef(), f.storageKey());
                if (bytes != null && bytes.length > 0) return bytes;
            }
        } catch (Exception e) {
            log.warn("Could not read the file of asset {}: {}", a.getId(), e.getMessage());
        }
        throw new IllegalArgumentException("This book has no file to print.");
    }
}
