package ai.genesisbrands.fulfilment.library;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientAssetStore;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.ByteArrayInputStream;
import java.util.Iterator;
import java.util.Optional;

/**
 * Whether a brand kit file's pages run landscape or portrait, read from its preview image (its
 * first page), so a book is only offered the way round the file's pages run.
 */
@Component
public class AssetShape {

    private final ClientAssetRepository assets;
    private final ClientAssetStore store;

    public AssetShape(ClientAssetRepository assets, ClientAssetStore store) {
        this.assets = assets;
        this.store = store;
    }

    /** True for landscape, false for portrait, empty when the asset is not the client's or has no readable preview. */
    public Optional<Boolean> landscape(String clientRef, String assetId) {
        if (clientRef == null || assetId == null || assetId.isBlank()) return Optional.empty();
        return assets.findByIdAndClientRef(assetId, clientRef).flatMap(a -> landscape(clientRef, a));
    }

    /** The shape of the client's newest file of one of these kinds (e.g. their brand book). */
    public Optional<Boolean> newestOfKind(String clientRef, java.util.Collection<String> kinds) {
        if (clientRef == null || kinds == null || kinds.isEmpty()) return Optional.empty();
        return assets.findByClientRefOrderByCreatedAtDesc(clientRef).stream()
            .filter(a -> a.getKind() != null && kinds.contains(a.getKind().toLowerCase(java.util.Locale.ROOT)))
            .findFirst().flatMap(a -> landscape(clientRef, a));
    }

    public Optional<Boolean> landscape(String clientRef, ClientAsset a) {
        if (a == null || a.getPreviewKey() == null) return Optional.empty();
        try {
            byte[] png = store.get(clientRef, a.getPreviewKey());
            if (png == null || png.length == 0) return Optional.empty();
            return size(png).filter(d -> d[0] != d[1]).map(d -> d[0] > d[1]);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /** Width and height from the image header, without decoding the pixels. */
    static Optional<int[]> size(byte[] image) throws java.io.IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(image))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return Optional.empty();
            ImageReader r = readers.next();
            try {
                r.setInput(in);
                return Optional.of(new int[] {r.getWidth(0), r.getHeight(0)});
            } finally {
                r.dispose();
            }
        }
    }
}
