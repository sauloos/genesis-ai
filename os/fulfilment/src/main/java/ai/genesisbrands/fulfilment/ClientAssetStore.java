package ai.genesisbrands.fulfilment;

import ai.genesisbrands.service.BlobStorageService;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.regex.Pattern;

/**
 * Stores the bytes of {@link ClientAsset} formats in the runtime's {@link BlobStorageService}
 * (Azure Blob in production, local disk in dev). Agents never touch storage: the fulfilment
 * services call this store with what an agent returned.
 * <p>
 * Keys are {@code fulfilment/assets/<clientRef>/<assetId>/<formatKey>}. Every read and delete
 * takes the caller's {@code clientRef} and refuses a key outside that client's own prefix, so a
 * key from one client's row can never serve another client's bytes.
 */
@Service
public class ClientAssetStore {

    /** One stored format of an asset, as kept in {@link ClientAsset#getFormatsJson()}. */
    public record StoredFormat(String key, String mime, String storageKey) {}

    static final String ROOT = "fulfilment/assets/";
    private static final Pattern SAFE_SEGMENT = Pattern.compile("[A-Za-z0-9._@-]{1,120}");

    private final BlobStorageService blobs;

    public ClientAssetStore(BlobStorageService blobs) {
        this.blobs = blobs;
    }

    /**
     * Writes one format of an asset and returns its storage key.
     *
     * @param clientRef the owning client
     * @param assetId   the {@link ClientAsset#getId()}
     * @param formatKey the format key, e.g. {@code pdf}, {@code png}, {@code svg}
     * @param bytes     the file contents
     * @throws IOException when storage fails
     */
    public String put(String clientRef, String assetId, String formatKey, byte[] bytes) throws IOException {
        String key = keyFor(clientRef, assetId, formatKey);
        blobs.upload(key, bytes);
        return key;
    }

    /**
     * Reads a stored format, only when {@code storageKey} is under {@code clientRef}'s prefix.
     *
     * @throws IllegalArgumentException when the key belongs to another client or is malformed
     * @throws IOException              when the bytes cannot be read
     */
    public byte[] get(String clientRef, String storageKey) throws IOException {
        requireOwned(clientRef, storageKey);
        return blobs.download(storageKey);
    }

    /** Deletes a stored format, only when {@code storageKey} is under {@code clientRef}'s prefix. */
    public void delete(String clientRef, String storageKey) {
        requireOwned(clientRef, storageKey);
        blobs.delete(storageKey);
    }

    /** The storage key for one format of an asset. Segments are validated, never path-joined raw. */
    public static String keyFor(String clientRef, String assetId, String formatKey) {
        return ROOT + segment(clientRef) + "/" + segment(assetId) + "/" + segment(formatKey);
    }

    static void requireOwned(String clientRef, String storageKey) {
        String prefix = ROOT + segment(clientRef) + "/";
        if (storageKey == null || !storageKey.startsWith(prefix) || storageKey.contains("..")) {
            throw new IllegalArgumentException("Asset key does not belong to this client");
        }
    }

    private static String segment(String value) {
        if (value == null || !SAFE_SEGMENT.matcher(value).matches() || value.equals(".") || value.equals("..")) {
            throw new IllegalArgumentException("Invalid asset key segment");
        }
        return value;
    }
}
