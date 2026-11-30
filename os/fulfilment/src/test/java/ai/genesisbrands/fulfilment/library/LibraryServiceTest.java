package ai.genesisbrands.fulfilment.library;

import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.PrintOrder;
import ai.genesisbrands.service.ClientWorkItem;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LibraryServiceTest {

    private static ClientWorkItem.Asset asset(String label) {
        return new ClientWorkItem.Asset("pdf", label, true, "/p", "/d", null);
    }

    private static ClientWorkItem item(String id, String chosenKey) {
        List<ClientWorkItem.Variant> vs = List.of("ANCHORED", "EVOLVED", "DISRUPTIVE").stream()
            .map(k -> new ClientWorkItem.Variant(k, k.equals(chosenKey), List.of(asset("Brand book")), List.of()))
            .toList();
        return new ClientWorkItem(id, "Brand", true, vs, false, null, false, null);
    }

    @Test
    void hidesPastEngagementsAndNonChosenDirections() {
        var v = LibraryService.visibleVariants(List.of(item("new", "EVOLVED"), item("old", "ANCHORED")), false);
        assertEquals(1, v.variants().size());
        assertEquals("EVOLVED", v.variants().get(0).variant().key());
        // the current item's other directions sit on the alternates shelf; only the past item is hidden
        assertEquals(List.of("ANCHORED", "DISRUPTIVE"), v.alternates().stream().map(r -> r.variant().key()).toList());
        assertEquals(3, v.hidden());
    }

    @Test
    void alternateCarriesNameColourChosenAndOffer() {
        var offer = new ClientWorkItem.Offer("$49", 4900, "usd", "/buy");
        var dec = new ClientWorkItem.Decision("Bold", "Louder", null, null, null, null, List.of("nope", "#112233"),
            null, null, null, null, "/cover");
        var locked = new ClientWorkItem.Variant("DISRUPTIVE", false, List.of(), List.of(), dec, true, offer);
        var chosen = new ClientWorkItem.Variant("EVOLVED", true, List.of(asset("Brand book")), List.of());
        var w = new ClientWorkItem("w", "B", true, List.of(chosen, locked), false, null, false, null);
        var a = LibraryService.alternate(new LibraryService.VariantRef(w, locked, false));
        assertEquals("Bold", a.label());
        assertEquals("#112233", a.colour());
        assertEquals("/cover", a.previewUrl());
        assertTrue(a.locked());
        assertEquals(offer, a.offer());
        assertEquals("EVOLVED", a.chosenKey());
        assertEquals("Evolved", a.chosenLabel());
        assertEquals(null, a.logoUrl());
    }

    @Test
    void anOwnedAlternateCarriesItsLogo() {
        var logo = new ClientWorkItem.Asset("image", "Anchored Logo", true, "/logo.png", "/zip", null);
        var owned = new ClientWorkItem.Variant("ANCHORED", false, List.of(asset("Brand book"), logo), List.of());
        var chosen = new ClientWorkItem.Variant("EVOLVED", true, List.of(asset("Brand book")), List.of());
        var w = new ClientWorkItem("w", "B", true, List.of(chosen, owned), false, null, false, null);
        var a = LibraryService.alternate(new LibraryService.VariantRef(w, owned, false));
        assertEquals("/logo.png", a.logoUrl());
        assertEquals(2, a.assetCount());
    }

    @Test
    void showsEveryDirectionWhenNoneChosen() {
        var v = LibraryService.visibleVariants(List.of(item("new", null)), false);
        assertEquals(3, v.variants().size());
        assertEquals(0, v.hidden());
        assertTrue(v.alternates().isEmpty());
    }

    @Test
    void showAllRevealsEverything() {
        var v = LibraryService.visibleVariants(List.of(item("new", "EVOLVED"), item("old", "ANCHORED")), true);
        assertEquals(6, v.variants().size());
        assertEquals(0, v.hidden());
    }

    @Test
    void deliverableEntriesGetStableIdsAndFormats() {
        var v = LibraryService.visibleVariants(List.of(item("w1", "EVOLVED")), false);
        var e = LibraryService.deliverableEntries(v.variants().get(0));
        assertEquals("w1:EVOLVED:0", e.get(0).id());
        assertEquals("Brand book", e.get(0).label());
        assertEquals("pdf", e.get(0).formats().get(0).key());
        assertTrue(e.get(0).ready());
        assertEquals("Design", e.get(0).stage());
    }

    @Test
    void lockedVariantIsNotDownloadable() {
        var locked = new ClientWorkItem.Variant("DISRUPTIVE", false, List.of(), List.of(), null, true);
        var w = new ClientWorkItem("w", "B", true, List.of(locked), false, null, false, null);
        var e = LibraryService.deliverableEntries(new LibraryService.VariantRef(w, locked, false));
        assertTrue(e.get(0).locked());
        assertFalse(e.get(0).ready());
    }

    @Test
    void resourceStagesFollowStatusAndOrderLine() {
        ClientResource r = new ClientResource();
        r.setStatus(ClientResource.DRAFT);
        assertEquals("Draft", LibraryService.resourceStage(r, null));
        r.setStatus(ClientResource.PROOF_READY);
        assertEquals("Draft", LibraryService.resourceStage(r, null));
        r.setStatus(ClientResource.APPROVED);
        assertEquals("Ready to order", LibraryService.resourceStage(r, null));
        r.setStatus(ClientResource.ORDERED);
        assertEquals("Ordered", LibraryService.resourceStage(r, null));
        assertEquals("In production", LibraryService.resourceStage(r, PrintOrder.IN_PRODUCTION));
        assertEquals("Shipped", LibraryService.resourceStage(r, PrintOrder.SHIPPED));
        assertEquals("Delivered", LibraryService.resourceStage(r, PrintOrder.DELIVERED));
    }

    @Test
    void linkFillsMadeFromThisChildren() {
        var logo = new LibraryEntry("logo", "asset", "Logo", "logo", "Design", "design", null, null, List.of(), null,
            List.of(), null, null, true, false, null, null, List.of(), false);
        var card = new LibraryEntry("card", "asset", "Card", "business-card", "Draft", "print", null, null, List.of(),
            "logo", List.of(), null, null, false, false, null, null, List.of(), false);
        var linked = LibraryService.link(List.of(logo, card));
        assertEquals(List.of("card"), linked.get(0).children());
        assertTrue(linked.get(1).children().isEmpty());
    }

    private static ClientWorkItem pending(String id, boolean failed) {
        return new ClientWorkItem(id, "Brand", false, List.of(), !failed, failed ? "x" : "working",
            failed ? null : "Drawing your logo", failed ? null : new ClientWorkItem.Estimate(5, 10),
            failed ? new ClientWorkItem.Failure("m", false, null, null) : null, null);
    }

    @Test
    void newerPendingWorkShowsWithItsStage() {
        var r = LibraryService.pendingItems(List.of(pending("p", false), item("old", "EVOLVED")), false);
        assertEquals(1, r.items().size());
        assertFalse(r.items().get(0).past());
        assertEquals("Drawing your logo", r.items().get(0).stage());
        assertEquals(0, r.hidden());
    }

    @Test
    void failedWorkOlderThanDeliveredWorkIsPastAndHidden() {
        var items = List.of(item("new", "EVOLVED"), pending("f", true));
        var hiddenR = LibraryService.pendingItems(items, false);
        assertTrue(hiddenR.items().isEmpty());
        assertEquals(1, hiddenR.hidden());
        var shown = LibraryService.pendingItems(items, true);
        assertEquals(1, shown.items().size());
        assertTrue(shown.items().get(0).past());
        assertTrue(shown.items().get(0).failed());
    }

    @Test
    void lockedEntryCarriesTheOffer() {
        var offer = new ClientWorkItem.Offer("$49", 4900, "usd", "/live/upgrade");
        var locked = new ClientWorkItem.Variant("EVOLVED", false, List.of(), List.of(), null, true, offer);
        var w = new ClientWorkItem("w", "Brand", false, List.of(locked), false, null);
        var entries = LibraryService.deliverableEntries(new LibraryService.VariantRef(w, locked, true));
        assertEquals("$49", entries.get(0).offer().priceLabel());
    }
}
