package ai.genesisbrands.fulfilment.consultant;

import ai.genesisbrands.fulfilment.library.LibraryEntry;
import ai.genesisbrands.fulfilment.library.LibraryService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LibraryAssetContextTest {

    private static LibraryEntry entry(String id, boolean locked) {
        return new LibraryEntry(id, "ASSET", "Business card", "business-card", "READY", "print", null, null,
            List.of(new LibraryEntry.Format("pdf", "application/pdf", "/x.pdf")), null, List.of(), null, null,
            true, locked, "w1", "EVOLVED", List.of(1, 2), true);
    }

    private final LibraryService library = mock(LibraryService.class);
    private final LibraryAssetContext provider = new LibraryAssetContext(library);

    private void libraryHas(LibraryEntry... entries) {
        when(library.library("c1", true)).thenReturn(new LibraryService.Library(List.of(entries), 0, true, false, null));
    }

    @Test
    void describesTheClientsOwnEntry() {
        libraryHas(entry("a1", false));
        var found = provider.describe("c1", "a1").orElseThrow();
        assertEquals("Business card", found.label());
        assertTrue(found.text().contains("Direction: EVOLVED (the client's chosen direction)"));
        assertTrue(found.text().contains("Formats: pdf"));
        assertTrue(found.text().contains("Versions: 2"));
    }

    @Test
    void unknownOrLockedRefsResolveToNothing() {
        libraryHas(entry("a1", false), entry("lock", true));
        assertTrue(provider.describe("c1", "nope").isEmpty());
        assertTrue(provider.describe("c1", "lock").isEmpty());
        assertTrue(provider.describe(null, "a1").isEmpty());
    }
}
