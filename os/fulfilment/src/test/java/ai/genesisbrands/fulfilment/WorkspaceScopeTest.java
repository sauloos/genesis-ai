package ai.genesisbrands.fulfilment;

import ai.genesisbrands.fulfilment.library.LibraryServiceSpaces;
import ai.genesisbrands.service.ClientWorkspaceProvider.Space;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Untagged brand-kit rows belong to the brand that already existed when they were made. */
class WorkspaceScopeTest {

    private static final Space FIRST = new Space("name:one-way", "One Way", null, false, Instant.ofEpochSecond(100));
    private static final Space SECOND = new Space("name:two-way", "Two Way", null, true, Instant.ofEpochSecond(500));
    private static final List<Space> BOTH = List.of(SECOND, FIRST);

    @Test
    void aRowMadeBeforeTheSecondBrandBelongsToTheFirst() {
        assertThat(WorkspaceScope.inferFor(Instant.ofEpochSecond(300), BOTH)).isEqualTo("name:one-way");
    }

    @Test
    void aRowMadeAfterTheSecondBrandStartedBelongsToIt() {
        assertThat(WorkspaceScope.inferFor(Instant.ofEpochSecond(600), BOTH)).isEqualTo("name:two-way");
    }

    @Test
    void aRowOlderThanEveryBrandGoesToTheOldest() {
        assertThat(WorkspaceScope.inferFor(Instant.ofEpochSecond(10), BOTH)).isEqualTo("name:one-way");
    }

    @Test
    void theActiveOneIsTheMarkedOne() {
        assertThat(WorkspaceScope.activeId(BOTH)).isEqualTo("name:two-way");
        assertThat(WorkspaceScope.activeId(List.of())).isNull();
    }

    @Test
    void aTagWinsUnlessItNoLongerNamesABrand() {
        // Tagged for the first brand, though made after the second started: the tag wins.
        assertThat(LibraryServiceSpaces.spaceOf("name:one-way", Instant.ofEpochSecond(600), BOTH)).isEqualTo("name:one-way");
        // Tagged while the brand was still unnamed: the tag is stale, so the time decides.
        assertThat(LibraryServiceSpaces.spaceOf("new", Instant.ofEpochSecond(600), BOTH)).isEqualTo("name:two-way");
    }
}
