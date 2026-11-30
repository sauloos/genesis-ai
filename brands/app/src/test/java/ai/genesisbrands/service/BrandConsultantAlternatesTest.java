package ai.genesisbrands.service;

import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;
import ai.genesisbrands.service.EngagementOrchestratorService.EngagementResults;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class BrandConsultantAlternatesTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final DirectionEntitlements entitlements = mock(DirectionEntitlements.class);
    private final BrandConsultantSubjectProvider provider =
        new BrandConsultantSubjectProvider(null, null, null, null, null, mapper, null, entitlements);

    private static DirectionOutput dir(String key) {
        return new DirectionOutput(key, null, null, null, null, null, null, "pdf/" + key, null);
    }

    @Test
    void listsOwnedAlternatesOnlyAndNeverTheChosenOne() throws Exception {
        Engagement e = new Engagement();
        e.setChosenDirection("EVOLVED");
        e.setResultsJson(mapper.writeValueAsString(new EngagementResults(List.of(dir("ANCHORED"), dir("EVOLVED"), dir("DISRUPTIVE")))));
        when(entitlements.owns(any(), eq("ANCHORED"))).thenReturn(true);
        when(entitlements.owns(any(), eq("DISRUPTIVE"))).thenReturn(false);

        String text = provider.buildAlternates(e, dir("EVOLVED"));
        assertTrue(text.contains("- ANCHORED"), text);
        assertFalse(text.contains("DISRUPTIVE"), text);
        assertFalse(text.contains("- EVOLVED"), text);
        assertTrue(text.contains("secondary"), text);
    }

    @Test
    void nothingWhenNoOtherOwnedDirection() throws Exception {
        Engagement e = new Engagement();
        e.setChosenDirection("EVOLVED");
        e.setResultsJson(mapper.writeValueAsString(new EngagementResults(List.of(dir("EVOLVED"), dir("ANCHORED")))));
        when(entitlements.owns(any(), any())).thenReturn(false);
        assertEquals("", provider.buildAlternates(e, dir("EVOLVED")));
    }
}
