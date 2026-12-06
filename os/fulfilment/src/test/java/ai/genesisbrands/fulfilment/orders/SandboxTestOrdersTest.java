package ai.genesisbrands.fulfilment.orders;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientResourceRepository;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.platform.print.PartnerOrder;
import ai.genesisbrands.platform.print.PartnerStatus;
import ai.genesisbrands.platform.print.PrintPartner;
import ai.genesisbrands.platform.print.ShipTo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SandboxTestOrdersTest {

    PrintPartner partner = mock(PrintPartner.class);
    ClientResourceRepository resources = mock(ClientResourceRepository.class);
    ClientAssetRepository assets = mock(ClientAssetRepository.class);
    PrintTemplateRepository templates = mock(PrintTemplateRepository.class);
    PreparedPrintFiles prepared = mock(PreparedPrintFiles.class);
    SandboxTestOrders service;

    ShipTo to = new ShipTo("Test Buyer", null, "1 Test St", null, "London", null, "E1 6AN", "GB",
        "orders@example.com", null);

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        ObjectProvider<PrintPartner> partners = mock(ObjectProvider.class);
        when(partners.stream()).thenAnswer(i -> Stream.of(partner));
        ObjectProvider<PrintFileLinks> links = mock(ObjectProvider.class);
        when(partner.partnerId()).thenReturn("gelato");
        when(partner.displayName()).thenReturn("Gelato");
        when(partner.configured()).thenReturn(true);
        PrintTemplate t = new PrintTemplate();
        t.setId("tpl1");
        t.setPartnerSkusJson("{\"gelato\":\"BOOK-SKU\"}");
        when(templates.findById("tpl1")).thenReturn(Optional.of(t));
        ClientAsset a = new ClientAsset();
        a.setId("asset1");
        a.setClientRef("c1");
        when(assets.findByIdAndClientRef("asset1", "c1")).thenReturn(Optional.of(a));
        service = new SandboxTestOrders(partners, resources, assets, templates, links);
        service.setPreparedPrintFiles(prepared);
    }

    private SandboxTestOrders.Request request() {
        return new SandboxTestOrders.Request("c1", null, "asset1", "tpl1", "gelato", null, 1, "USD", to);
    }

    @Test
    void aLivePartnerIsRefusedBeforeAnythingIsSent() {
        when(partner.sandbox()).thenReturn(false);
        OrderException e = assertThrows(OrderException.class, () -> service.place(request()));
        assertEquals(409, e.status());
        verify(partner, never()).submit(any());
    }

    @Test
    void aSandboxPartnerGetsTheBookFilesAndPageCount() {
        when(partner.sandbox()).thenReturn(true);
        when(prepared.prepare(any(), any(), any(), any())).thenReturn(Optional.of(
            new PreparedPrintFiles.Files(Map.of("cover", "https://f/c.pdf", "inside", "https://f/i.pdf"), 28)));
        when(partner.submit(any())).thenReturn(new PartnerStatus("G-1", PartnerStatus.State.RECEIVED, null, null, null, null, null));

        SandboxTestOrders.Result r = service.place(request());

        ArgumentCaptor<PartnerOrder> sent = ArgumentCaptor.forClass(PartnerOrder.class);
        verify(partner).submit(sent.capture());
        assertEquals("BOOK-SKU", sent.getValue().lines().get(0).sku());
        assertEquals(28, sent.getValue().lines().get(0).pageCount());
        assertTrue(sent.getValue().orderId().startsWith("test-"));
        assertEquals("G-1", r.partnerRef());
        assertTrue(r.sandbox());
    }

    @Test
    void anAssetOfAnotherClientIsRefused() {
        when(partner.sandbox()).thenReturn(true);
        SandboxTestOrders.Request other = new SandboxTestOrders.Request("c2", null, "asset1", "tpl1", "gelato", null, 1, null, to);
        assertThrows(OrderException.class, () -> service.place(other));
        verify(partner, never()).submit(any());
    }

    @Test
    void cancellingAtALivePartnerIsRefused() {
        when(partner.sandbox()).thenReturn(false);
        assertThrows(OrderException.class, () -> service.cancel("gelato", "G-1"));
        when(partner.sandbox()).thenReturn(true);
        when(partner.cancel("G-1")).thenReturn(true);
        assertTrue(service.cancel("gelato", "G-1"));
        assertFalse(!service.cancel("gelato", "G-1"));
    }
}
