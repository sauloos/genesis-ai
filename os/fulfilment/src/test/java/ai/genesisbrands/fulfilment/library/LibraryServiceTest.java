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

    private static ClientResource product(String art, String rounds, boolean retired) {
        ClientResource r = new ClientResource();
        r.setAssetId(art);
        r.setRoundsJson(rounds);
        if (retired) r.setRetiredAt(java.time.Instant.now());
        return r;
    }

    @Test
    void artworkNoLiveProductPrintsIsDropped() {
        var dropped = LibraryService.droppedArtwork(List.of(
            product("live", "[\"v1\",\"v2\"]", false),
            product("gone", null, true),
            product("shared", null, true),
            product("shared", null, false)));
        assertEquals(java.util.Set.of("v1", "v2", "gone"), dropped);
    }

    @Test
    void hidesPastEngagementsAndNonChosenDirections() {
        var v = LibraryService.visibleVariants(List.of(item("new", "EVOLVED"), item("old", "ANCHORED")), false);
        assertEquals(1, v.variants().size());
        assertEquals("EVOLVED", v.variants().get(0).variant().key());
        // the current item's other directions sit on the alternates shelf; the past run is not offered
        assertEquals(List.of("ANCHORED", "DISRUPTIVE"), v.alternates().stream().map(r -> r.variant().key()).toList());
        assertEquals(0, v.hidden());
    }

    @Test
    void identityShowsOnlyWhenOneDirectionIsOnShow() {
        var identity = new ClientWorkItem.Identity(
            List.of(new ClientWorkItem.Colour("Green", "#2F5D50", "Primary", null, null, null, null)), null, null);
        List<ClientWorkItem.Variant> vs = List.of("ANCHORED", "EVOLVED").stream()
            .map(k -> new ClientWorkItem.Variant(k, k.equals("EVOLVED"), List.of(asset("Brand book")), List.of(),
                null, false, null, identity))
            .toList();
        var chosen = new ClientWorkItem("w", "Brand", true, vs, false, null, false, null);
        assertEquals(identity, LibraryService.identityOf(LibraryService.visibleVariants(List.of(chosen), false)));

        // no choice yet: every direction shows, so no one identity is "the" brand's
        List<ClientWorkItem.Variant> open = vs.stream()
            .map(x -> new ClientWorkItem.Variant(x.key(), false, x.assets(), x.versions(), null, false, null, identity))
            .toList();
        var unchosen = new ClientWorkItem("w", "Brand", true, open, false, null, false, null);
        assertEquals(null, LibraryService.identityOf(LibraryService.visibleVariants(List.of(unchosen), false)));

        // an empty identity is the same as none
        var empty = new ClientWorkItem.Variant("EVOLVED", true, List.of(asset("Brand book")), List.of(), null, false, null,
            new ClientWorkItem.Identity(List.of(), null, null));
        var e = new ClientWorkItem("w", "Brand", true, List.of(empty), false, null, false, null);
        assertEquals(null, LibraryService.identityOf(LibraryService.visibleVariants(List.of(e), false)));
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
    void showAllRevealsTheCurrentRunsDirectionsButNeverAnEarlierRun() {
        var v = LibraryService.visibleVariants(List.of(item("new", "EVOLVED"), item("old", "ANCHORED")), true);
        assertEquals(3, v.variants().size());
        assertTrue(v.variants().stream().allMatch(r -> r.item().id().equals("new")));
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
    void failedWorkOlderThanDeliveredWorkIsNeverOffered() {
        var items = List.of(item("new", "EVOLVED"), pending("f", true));
        assertTrue(LibraryService.pendingItems(items, false).items().isEmpty());
        assertTrue(LibraryService.pendingItems(items, true).items().isEmpty());
        assertEquals(0, LibraryService.pendingItems(items, true).hidden());
    }

    @Test
    void lockedEntryCarriesTheOffer() {
        var offer = new ClientWorkItem.Offer("$49", 4900, "usd", "/live/upgrade");
        var locked = new ClientWorkItem.Variant("EVOLVED", false, List.of(), List.of(), null, true, offer);
        var w = new ClientWorkItem("w", "Brand", false, List.of(locked), false, null);
        var entries = LibraryService.deliverableEntries(new LibraryService.VariantRef(w, locked, true));
        assertEquals("$49", entries.get(0).offer().priceLabel());
    }

    @Test
    void aPrintableDeliverableCarriesItsPrintKind() {
        var book = new ClientWorkItem.Asset("document", "Brand book", true, "/p", "/d", null, null, List.of(), null,
            "/p", null, java.util.Map.of(), "brand-book");
        var plain = new ClientWorkItem.Asset("document", "Notes", true, "/p", "/d", null, null, List.of(), null,
            "/p", null, java.util.Map.of(), " ");
        var w = new ClientWorkItem("w", "Brand", true,
            List.of(new ClientWorkItem.Variant("EVOLVED", true, List.of(book, plain), List.of())), false, null, false, null);
        var entries = LibraryService.deliverableEntries(new LibraryService.VariantRef(w, w.variants().get(0), true));
        assertEquals("brand-book", entries.get(0).printKind());
        assertEquals(null, entries.get(1).printKind());
    }

    @Test
    void aPrintKindNoProductTakesIsNotOffered() {
        var book = new ClientWorkItem.Asset("document", "Brand book", true, "/p", "/d", null, null, List.of(), null,
            "/p", null, java.util.Map.of(), "brand-book");
        var w = new ClientWorkItem("w", "Brand", true,
            List.of(new ClientWorkItem.Variant("EVOLVED", true, List.of(book), List.of())), false, null, false, null);
        var entries = LibraryService.deliverableEntries(new LibraryService.VariantRef(w, w.variants().get(0), true), k -> false);
        assertEquals(null, entries.get(0).printKind());
    }

    @Test
    void aPrintCopyGetsAPreviewOfItsFirstPage() throws Exception {
        try (var doc = new org.apache.pdfbox.pdmodel.PDDocument()) {
            doc.addPage(new org.apache.pdfbox.pdmodel.PDPage(org.apache.pdfbox.pdmodel.common.PDRectangle.A6));
            var out = new java.io.ByteArrayOutputStream();
            doc.save(out);
            byte[] png = LibraryService.firstPagePng(out.toByteArray());
            assertTrue(png != null && png.length > 8 && png[1] == 'P' && png[2] == 'N' && png[3] == 'G');
        }
        assertEquals(null, LibraryService.firstPagePng(new byte[] {1, 2, 3}));
    }

    @Test
    void aFileAKitDeliveredIsADesignEvenOnAPrintableTemplate() {
        var letterhead = new ai.genesisbrands.fulfilment.PrintTemplate();
        assertTrue(LibraryService.printGroup(letterhead, false));
        assertFalse(LibraryService.printGroup(letterhead, true));
        var signature = new ai.genesisbrands.fulfilment.PrintTemplate();
        signature.setDigitalOnly(true);
        assertFalse(LibraryService.printGroup(signature, false));
        assertFalse(LibraryService.printGroup(null, false));
    }
}
