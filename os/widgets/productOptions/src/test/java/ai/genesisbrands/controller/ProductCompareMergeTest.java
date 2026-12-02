package ai.genesisbrands.controller;

import ai.genesisbrands.service.compare.ProductCompareContributor;
import ai.genesisbrands.service.compare.ProductCompareContributor.Cell;
import ai.genesisbrands.service.compare.ProductCompareContributor.Group;
import ai.genesisbrands.service.compare.ProductCompareContributor.Row;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ProductCompareMergeTest {

    private static Row row(String key, int order) {
        return new Row(key, key, null, order, Map.of("a", Cell.text("yes")));
    }

    @Test
    void twoContributorsInOneGroupWithoutNotesMerge() {
        // Kit rows and direction rows both land in "included" and neither gives a note: this threw before.
        ProductCompareContributor kits = ctx -> List.of(new Group("included", "What you get", null, null, 10,
            List.of(row("kit", 2))));
        ProductCompareContributor directions = ctx -> List.of(new Group("included", null, null, null, 10,
            List.of(row("directions", 1))));

        List<Group> groups = ProductCompareController.merge(List.of(kits, directions),
            new ProductCompareContributor.Context(null, List.of(), false, null));

        assertThat(groups).hasSize(1);
        assertThat(groups.get(0).label()).isEqualTo("What you get");
        assertThat(groups.get(0).note()).isNull();
        assertThat(groups.get(0).rows()).extracting(Row::key).containsExactly("directions", "kit");
    }

    @Test
    void laterContributorFillsAMissingNote() {
        ProductCompareContributor first = ctx -> List.of(new Group("g", null, null, null, 1, List.of(row("x", 1))));
        ProductCompareContributor second = ctx -> List.of(new Group("g", "Label", "Note", null, 1, List.of(row("y", 2))));

        Group g = ProductCompareController.merge(List.of(first, second),
            new ProductCompareContributor.Context(null, List.of(), false, null)).get(0);

        assertThat(g.label()).isEqualTo("Label");
        assertThat(g.note()).isEqualTo("Note");
    }
}
