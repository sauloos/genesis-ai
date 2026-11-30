package ai.genesisbrands.service;

import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EngagementNextStepProviderTest {

    private List<ClientNextStep> run(Engagement... engagements) {
        EngagementRepository repo = mock(EngagementRepository.class);
        when(repo.findAllByClientUserIdOrderByCreatedAtDesc("u")).thenReturn(List.of(engagements));
        return new EngagementNextStepProvider(repo, null, new ClientBrands(repo, null, new com.fasterxml.jackson.databind.ObjectMapper())).nextSteps("u");
    }

    private Engagement eng(Engagement.Status status, String chosen) {
        Engagement e = new Engagement();
        e.setStatus(status);
        e.setChosenDirection(chosen);
        return e;
    }

    @Test
    void noEngagementStartsBrand() {
        List<ClientNextStep> s = run();
        assertEquals("start-brand", s.get(0).id());
        assertEquals("/get-started", s.get(0).ctaUrl());
    }

    @Test
    void failedLatestStartsBrandAgain() {
        assertEquals("start-brand", run(eng(Engagement.Status.FAILED, null)).get(0).id());
    }

    @Test
    void runningHasNoCta() {
        ClientNextStep s = run(eng(Engagement.Status.RUNNING, null)).get(0);
        assertEquals("Your brand is being made", s.title());
        assertNull(s.ctaUrl());
    }

    @Test
    void deliveredWithoutChoiceAsksToChoose() {
        assertEquals("choose-direction", run(eng(Engagement.Status.DONE, null)).get(0).id());
    }

    @Test
    void deliveredAndChosenOffersDownload() {
        assertEquals("download-brand-book", run(eng(Engagement.Status.DONE, "EVOLVED")).get(0).id());
    }
}
