package ai.genesisbrands.fulfilment.templates;

import ai.genesisbrands.fulfilment.PrintTemplate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AcceptedKindsTest {

    private static PrintTemplate t(String id, String spec) {
        PrintTemplate t = new PrintTemplate();
        t.setId(id);
        t.setPrintSpecJson(spec);
        return t;
    }

    private final PrintTemplate card = t("card", "{\"trim\":{\"w\":85,\"h\":55,\"unit\":\"mm\"}}");
    private final PrintTemplate tee = t("tee", null);
    private final PrintTemplate book = t("book", "{\"trim\":{\"w\":210,\"h\":280,\"unit\":\"mm\"},\"accepts\":[\"Brand-Book\",\"brand-book\"]}");
    private final List<PrintTemplate> active = List.of(card, tee, book);

    @Test
    void readsTheListLowerCasedAndOnce() {
        assertThat(AcceptedKinds.of(book)).containsExactly("brand-book");
        assertThat(AcceptedKinds.of(card)).isEmpty();
        assertThat(AcceptedKinds.of("not json")).isEmpty();
        assertThat(AcceptedKinds.printsAsIs(book)).isTrue();
        assertThat(AcceptedKinds.printsAsIs(tee)).isFalse();
    }

    @Test
    void aListedKindSeesOnlyTheTemplatesThatListIt() {
        assertThat(AcceptedKinds.filter("brand-book", active)).containsExactly(book);
    }

    @Test
    void anUnlistedKindSeesEveryTemplateThatListsNone() {
        assertThat(AcceptedKinds.filter("business-card", active)).containsExactly(card, tee);
        assertThat(AcceptedKinds.filter(null, active)).containsExactly(card, tee);
    }

    @Test
    void aBookRefusesAnythingElse() {
        assertThat(AcceptedKinds.allows(book, "logo", active)).isFalse();
        assertThat(AcceptedKinds.allows(book, null, active)).isFalse();
        assertThat(AcceptedKinds.allows(book, "BRAND-BOOK", active)).isTrue();
        assertThat(AcceptedKinds.allows(card, "brand-book", active)).isFalse();
    }

    @Test
    void aBookIsOfferedOnlyTheWayRoundTheFileRuns() {
        PrintTemplate wide = t("wide", "{\"trim\":{\"w\":280,\"h\":210},\"accepts\":[\"brand-book\"]}");
        List<PrintTemplate> books = List.of(book, wide, card);
        assertThat(AcceptedKinds.landscapeTrim(book)).isFalse();
        assertThat(AcceptedKinds.landscapeTrim(wide)).isTrue();
        assertThat(AcceptedKinds.landscapeTrim(tee)).isNull();
        assertThat(AcceptedKinds.fitShape(books, true)).containsExactly(wide, card);
        assertThat(AcceptedKinds.fitShape(books, false)).containsExactly(book, card);
        assertThat(AcceptedKinds.fitShape(books, null)).containsExactly(book, wide, card);
    }
}
