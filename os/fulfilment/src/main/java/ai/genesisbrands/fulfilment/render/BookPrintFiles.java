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

    public BookPrintFiles(ClientAssetRepository assets, ObjectProvider<ClientAssetStore> store,
                          ObjectProvider<PrintReadyPreparer> preparers, SignedPrintFileLinks links, ObjectMapper mapper) {
        this.assets = assets;
        this.store = store;
        this.preparers = preparers;
        this.links = links;
        this.mapper = mapper;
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
        PrintReadyPreparer.Prepared out = run(asset, spec, book, cover);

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
        run(asset, spec, book, n -> book.fallbackCover(spec.trimWmm(), spec.trimHmm(), n));
    }

    private PrintReadyPreparer.Prepared run(ClientAsset asset, PrintSpec spec, BookSpec book, IntFunction<CoverDimensions> cover) {
        PrintReadyPreparer p = preparers.orderedStream().filter(x -> x.handles(asset.getKind())).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("This file cannot be printed as a book."));
        byte[] source = source(asset);
        return p.prepare(new PrintReadyPreparer.Request(asset.getKind(), source, spec.trimWmm(), spec.trimHmm(),
            spec.bleedMm(), book.minPages(), book.maxPages(), book.pageStep(), cover));
    }

    private Optional<CoverDimensions> partnerCover(PrintPartner partner, String sku, int pages) {
        if (partner == null || sku == null) return Optional.empty();
        try {
            return partner.coverDimensions(sku, pages);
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
