package ai.genesisbrands.service;

import ai.genesisbrands.agent.brandbook.BrandBookAgent;
import ai.genesisbrands.agent.brandbook.BrandBookOutput;
import ai.genesisbrands.agent.brandbook.BrandBookTemplateRenderer;
import ai.genesisbrands.agent.copy.CopyAgent;
import ai.genesisbrands.agent.copy.CopyOutput;
import ai.genesisbrands.agent.core.DirectionBrief;
import ai.genesisbrands.agent.logo.LogoAgent;
import ai.genesisbrands.agent.logo.LogoOutput;
import ai.genesisbrands.agent.playbook.PlaybookAgent;
import ai.genesisbrands.agent.playbook.PlaybookOutput;
import ai.genesisbrands.agent.visualidentity.VisualIdentityAgent;
import ai.genesisbrands.agent.visualidentity.VisualIdentityOutput;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.usage.UsageContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The directions of one run are built side by side, each finished as soon as its own book is written. */
class EngagementOrchestratorParallelTest {

    private static final long STEP_MS = 150;

    private final ObjectMapper mapper = new ObjectMapper()
        .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private final Map<Class<?>, Object> deps = new ConcurrentHashMap<>();
    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicInteger peak = new AtomicInteger();
    private final AtomicInteger books = new AtomicInteger();
    private final Set<String> unmetered = ConcurrentHashMap.newKeySet();
    private Engagement engagement;
    private EngagementOrchestratorService orchestrator;

    private <T> T dep(Class<T> type) {
        return type.cast(deps.computeIfAbsent(type, t -> mock(t)));
    }

    private <T> T work(String what, Supplier<T> out) {
        if (UsageContext.current() == null) unmetered.add(what);
        peak.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
        try {
            Thread.sleep(STEP_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            inFlight.decrementAndGet();
        }
        return out.get();
    }

    private <T> T read(String json, Class<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        engagement = new Engagement();
        engagement.setId("e1");
        engagement.setClientUserId("u1");
        engagement.setPurposePlaybookJson("{}");
        List<Map<String, Object>> briefs = new ArrayList<>();
        for (String d : List.of("ANCHORED", "EVOLVED", "DISRUPTIVE")) briefs.add(Map.of("engagementId", "e1", "direction", d));
        engagement.setBriefsJson(mapper.writeValueAsString(briefs));

        EngagementRepository repo = dep(EngagementRepository.class);
        when(repo.findById("e1")).thenAnswer(i -> Optional.of(engagement));
        when(repo.save(any())).thenAnswer(i -> i.getArgument(0));

        when(dep(CopyAgent.class).execute(any())).thenAnswer(i -> work("copy", () -> read("{\"tagline\":\"t\"}", CopyOutput.class)));
        when(dep(VisualIdentityAgent.class).execute(any())).thenAnswer(i -> work("visual",
            () -> read("{\"colorPalette\":[{\"name\":\"Ink\",\"hex\":\"#112233\"}]}", VisualIdentityOutput.class)));
        when(dep(LogoAgent.class).execute(any(), any(), any())).thenAnswer(i -> {
            DirectionBrief b = i.getArgument(0);
            if (b.direction() == DirectionBrief.CreativeDirection.EVOLVED && failEvolvedLogo) {
                throw new IllegalStateException("logo service down");
            }
            return work("logo", () -> read("{\"engagementId\":\"e1\",\"method\":\"DALLE\"}", LogoOutput.class));
        });
        when(dep(PlaybookAgent.class).execute(any())).thenAnswer(i -> work("playbook", () -> read("{}", PlaybookOutput.class)));
        when(dep(BrandBookAgent.class).execute(any())).thenAnswer(i -> {
            BrandBookOutput out = work("book", () -> read("{}", BrandBookOutput.class));
            books.incrementAndGet();
            return out;
        });
        when(dep(BrandBookTemplateRenderer.class).render(any(), any())).thenReturn(new byte[] {1});
        when(dep(ai.genesisbrands.agent.logo.LogoExportService.class).export(any(), any(), any(), any(), any(), any()))
            .thenReturn(new ai.genesisbrands.agent.logo.LogoExportService.Package("assets/logos/e1.zip", null));

        Constructor<?> c = EngagementOrchestratorService.class.getDeclaredConstructors()[0];
        Object[] args = new Object[c.getParameterCount()];
        for (int i = 0; i < args.length; i++) {
            Class<?> t = c.getParameterTypes()[i];
            args[i] = t == ObjectMapper.class ? mapper : dep(t);
        }
        orchestrator = (EngagementOrchestratorService) c.newInstance(args);
    }

    private boolean failEvolvedLogo;

    @Test
    void theThreeDirectionsAreBuiltSideBySide_andComeBackInBriefOrder() throws Exception {
        long t0 = System.nanoTime();
        orchestrator.resume("e1");
        long tookMs = (System.nanoTime() - t0) / 1_000_000;

        assertThat(engagement.getStatus()).isEqualTo(Engagement.Status.DONE);
        var results = mapper.readValue(engagement.getResultsJson(), EngagementOrchestratorService.EngagementResults.class);
        assertThat(results.directions()).extracting(EngagementOrchestratorService.DirectionOutput::direction)
            .containsExactly("ANCHORED", "EVOLVED", "DISRUPTIVE");
        assertThat(results.directions()).allSatisfy(d -> assertThat(d.pdfBlobPath()).startsWith("assets/brand-books/e1/"));
        assertThat(engagement.getPartialDirectionsJson()).isNull();
        // Three directions, words beside colours: up to six model calls at once.
        assertThat(peak.get()).isGreaterThanOrEqualTo(4);
        // One direction's path is max(words, colours + logo) + notes + book = 4 steps; fifteen in a row before.
        assertThat(tookMs).isLessThan(STEP_MS * 9);
        assertThat(unmetered).as("every model call is metered to the engagement").isEmpty();

        EngagementProgress p = EngagementProgress.parse(engagement.getProgressJson(), mapper);
        assertThat(p.steps()).allSatisfy(s -> assertThat(s.state()).isEqualTo(EngagementProgress.DONE));
        assertThat(p.steps()).extracting(EngagementProgress.Step::key).contains("photos", "pdfs");
    }

    @Test
    void whenOneDirectionFails_theOthersFinishAndAreSavedBeforeTheFailureIsReported() throws Exception {
        failEvolvedLogo = true;
        int[] booksWhenReported = {-1};
        when(dep(EngagementFailureHandler.class).onFailure(eq("e1"), anyString())).thenAnswer(i -> {
            booksWhenReported[0] = books.get();
            return EngagementFailureHandler.Decision.HAND_FINISH;
        });

        orchestrator.resume("e1");

        assertThat(booksWhenReported[0]).as("the other two books were written before the failure was reported").isEqualTo(2);
        assertThat(engagement.getStatus()).isNotEqualTo(Engagement.Status.DONE);
        Map<String, Object> partial = mapper.readValue(engagement.getPartialDirectionsJson(),
            new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
        assertThat(partial.keySet()).containsExactlyInAnyOrder("ANCHORED", "DISRUPTIVE");
        EngagementProgress p = EngagementProgress.parse(engagement.getProgressJson(), mapper);
        assertThat(p.steps()).filteredOn(s -> "logo".equals(s.key()) && "EVOLVED".equals(s.group()))
            .singleElement().satisfies(s -> assertThat(s.state()).isEqualTo(EngagementProgress.FAILED));
        assertThat(p.steps()).filteredOn(s -> "EVOLVED".equals(s.group()) && "words".equals(s.key()))
            .singleElement().satisfies(s -> assertThat(s.state()).isEqualTo(EngagementProgress.DONE));
    }
}
