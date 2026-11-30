package ai.genesisbrands.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RegenerationActionHandlerTest {

    private final AbilityEntitlements abilities = mock(AbilityEntitlements.class);

    @Test
    void quotasOffStateNoNumber() {
        when(abilities.isEnforced()).thenReturn(false);
        assertArrayEquals(new String[] { "Uses one improvement run", null }, RegenerationActionHandler.cost(abilities, "c"));
    }

    @Test
    void showsRunsLeftAndBlocksAtZero() {
        when(abilities.isEnforced()).thenReturn(true);
        when(abilities.quotaStatus("c")).thenReturn(new AbilityEntitlements.QuotaStatus("growth", 50, 60, 7, 10, 3, 15, false));
        assertArrayEquals(new String[] { "Uses 1 of your 7 improvement runs left this month", null },
            RegenerationActionHandler.cost(abilities, "c"));
        when(abilities.quotaStatus("c")).thenReturn(new AbilityEntitlements.QuotaStatus("growth", 50, 60, 0, 10, 3, 15, false));
        String[] none = RegenerationActionHandler.cost(abilities, "c");
        assertNotNull(none[1]);
        assertTrue(none[1].contains("all 10 improvement runs"));
        when(abilities.quotaStatus("c")).thenReturn(new AbilityEntitlements.QuotaStatus(null, 0, 0, 0, 0, 0, 0, false));
        assertNotNull(RegenerationActionHandler.cost(abilities, "c")[1]);
    }
}
