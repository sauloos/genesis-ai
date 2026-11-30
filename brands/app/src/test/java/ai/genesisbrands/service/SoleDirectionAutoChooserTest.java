package ai.genesisbrands.service;

import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;
import ai.genesisbrands.service.EngagementOrchestratorService.EngagementResults;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SoleDirectionAutoChooserTest {

    private final EngagementRepository repo = mock(EngagementRepository.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final SoleDirectionAutoChooser chooser = new SoleDirectionAutoChooser(repo, mapper);

    private static DirectionOutput dir(String key, boolean delivered) {
        return new DirectionOutput(key, null, null, null, null, null, null, delivered ? "pdf/" + key : null, null);
    }

    private Engagement done(String chosen, DirectionOutput... dirs) throws Exception {
        Engagement e = new Engagement();
        e.setStatus(Engagement.Status.DONE);
        e.setChosenDirection(chosen);
        e.setResultsJson(mapper.writeValueAsString(new EngagementResults(List.of(dirs))));
        return e;
    }

    @Test
    void soleDeliveredDirectionIsChosen() throws Exception {
        when(repo.save(any(Engagement.class))).thenAnswer(inv -> inv.getArgument(0));
        Engagement e = chooser.apply(done(null, dir("evolved", true), dir("anchored", false)));
        assertEquals("EVOLVED", e.getChosenDirection());
        verify(repo).save(e);
    }

    @Test
    void severalDeliveredLeaveTheChoiceToTheClient() throws Exception {
        Engagement e = chooser.apply(done(null, dir("anchored", true), dir("evolved", true)));
        assertNull(e.getChosenDirection());
        verify(repo, never()).save(any());
    }

    @Test
    void anExistingChoiceIsNeverOverridden() throws Exception {
        Engagement e = chooser.apply(done("ANCHORED", dir("evolved", true)));
        assertEquals("ANCHORED", e.getChosenDirection());
        verify(repo, never()).save(any());
    }

    @Test
    void unfinishedEngagementsAreLeftAlone() throws Exception {
        Engagement e = done(null, dir("evolved", true));
        e.setStatus(Engagement.Status.RUNNING);
        assertNull(chooser.apply(e).getChosenDirection());
        assertNull(chooser.apply(null));
    }
}
