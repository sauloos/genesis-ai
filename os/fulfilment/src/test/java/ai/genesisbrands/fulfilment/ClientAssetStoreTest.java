package ai.genesisbrands.fulfilment;

import ai.genesisbrands.service.BlobStorageService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ClientAssetStoreTest {

    private final BlobStorageService blobs = mock(BlobStorageService.class);
    private final ClientAssetStore store = new ClientAssetStore(blobs);

    @Test
    void putWritesUnderTheClientsPrefix() throws Exception {
        String key = store.put("client-1", "asset-1", "pdf", new byte[]{1});
        assertEquals("fulfilment/assets/client-1/asset-1/pdf", key);
        verify(blobs).upload(key, new byte[]{1});
    }

    @Test
    void getReadsOwnKey() throws Exception {
        when(blobs.download("fulfilment/assets/client-1/asset-1/png")).thenReturn(new byte[]{7});
        assertArrayEquals(new byte[]{7}, store.get("client-1", "fulfilment/assets/client-1/asset-1/png"));
    }

    @Test
    void getRefusesAnotherClientsKey() throws Exception {
        assertThrows(IllegalArgumentException.class,
            () -> store.get("client-1", "fulfilment/assets/client-2/asset-1/png"));
        assertThrows(IllegalArgumentException.class,
            () -> store.get("client-1", "fulfilment/assets/client-1/../client-2/asset-1/png"));
        assertThrows(IllegalArgumentException.class, () -> store.get("client-1", null));
        verify(blobs, never()).download(anyString());
    }

    @Test
    void deleteRefusesAnotherClientsKey() {
        assertThrows(IllegalArgumentException.class,
            () -> store.delete("client-1", "knowledge/layer1/x"));
        verify(blobs, never()).delete(anyString());
    }

    @Test
    void rejectsUnsafeSegments() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> store.put("a/b", "x", "pdf", new byte[0]));
        assertThrows(IllegalArgumentException.class, () -> store.put("a", "..", "pdf", new byte[0]));
        assertThrows(IllegalArgumentException.class, () -> store.put("a", "x", "", new byte[0]));
        verify(blobs, never()).upload(anyString(), any());
    }
}
