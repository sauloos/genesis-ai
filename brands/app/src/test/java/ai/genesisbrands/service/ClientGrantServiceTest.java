package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.service.CartService.CartItem;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ClientGrantServiceTest {

    private final ClientGrantRepository repo = mock(ClientGrantRepository.class);
    private final ClientGrantService service = new ClientGrantService(repo);
    private final List<ClientGrant> saved = new ArrayList<>();

    ClientGrantServiceTest() {
        when(repo.save(any())).thenAnswer(i -> { saved.add(i.getArgument(0)); return i.getArgument(0); });
    }

    private static CartItem item(String grantKey) {
        return new CartItem("w", "p", "o", "Package", "Basic", 9900, "usd", null, grantKey, null);
    }

    @Test
    void recordsEachGrantKeyOnceAndIgnoresItemsThatGrantNothing() {
        List<ClientGrant> out = service.record("pay1", "client1", "eng1",
            List.of(item("package.basic"), item("package.basic"), item(null), item("  ")));
        assertEquals(1, out.size());
        assertEquals("package.basic", out.get(0).getGrantKey());
        assertEquals("eng1", out.get(0).getEngagementId());
    }

    @Test
    void aRepeatedPaymentEventGrantsNothingTwice() {
        when(repo.existsByPaymentIdAndGrantKey("pay1", "package.basic")).thenReturn(true);
        assertTrue(service.record("pay1", "client1", null, List.of(item("package.basic"))).isEmpty());
        assertTrue(saved.isEmpty());
    }

    @Test
    void withoutAClientThereIsNothingToAttachTheGrantTo() {
        assertTrue(service.record("pay1", null, null, List.of(item("package.basic"))).isEmpty());
        assertTrue(service.record("pay1", "", null, List.of(item("package.basic"))).isEmpty());
        assertTrue(saved.isEmpty());
    }
}
