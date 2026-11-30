package ai.genesisbrands.fulfilment.library;

import ai.genesisbrands.service.ClientWorkspaceProvider.Space;

import java.time.Instant;
import java.util.List;

/** Test access to the package-private {@link LibraryService#spaceOf}. */
public final class LibraryServiceSpaces {
    private LibraryServiceSpaces() {}

    public static String spaceOf(String tag, Instant createdAt, List<Space> spaces) {
        return LibraryService.spaceOf(tag, createdAt, spaces);
    }
}
