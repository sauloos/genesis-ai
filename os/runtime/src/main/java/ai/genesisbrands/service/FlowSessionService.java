package ai.genesisbrands.service;

import ai.genesisbrands.model.FlowSession;
import ai.genesisbrands.model.FlowSessionEvent;
import ai.genesisbrands.model.Page;
import ai.genesisbrands.model.PageFlow;
import ai.genesisbrands.model.PageTransition;
import ai.genesisbrands.repository.FlowSessionEventRepository;
import ai.genesisbrands.repository.FlowSessionRepository;
import ai.genesisbrands.repository.PageFlowRepository;
import ai.genesisbrands.repository.PageRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * Traverses the PageTransition graph on behalf of a visitor, persisting progress as a
 * FlowSession. Admin-gated harness for this pass (see FlowSessionController) — no
 * public/visitor-facing runtime route yet.
 */
@Service
@RequiredArgsConstructor
public class FlowSessionService {

    private static final int SESSION_HOURS = 24 * 30;

    private final FlowSessionRepository sessionRepo;
    private final FlowSessionEventRepository eventRepo;
    private final PageFlowRepository pageFlowRepo;
    private final PageRepository pageRepo;
    private final PageTransitionService pageTransitionService;
    private final FlowEngagementService flowEngagementService;
    private final ObjectMapper objectMapper;

    @Transactional
    public FlowSession start(String pageFlowId, boolean simulated) {
        PageFlow flow = pageFlowRepo.findById(pageFlowId)
            .orElseThrow(() -> new NoSuchElementException("PageFlow not found: " + pageFlowId));
        String startPageId = effectiveStartPageId(flow);
        if (startPageId == null) {
            throw new IllegalArgumentException("PageFlow has no pages to start from: " + pageFlowId);
        }
        FlowSession session = new FlowSession();
        session.setToken(UUID.randomUUID().toString());
        session.setPageFlowId(pageFlowId);
        session.setCurrentPageId(startPageId);
        session.setSimulated(simulated);
        session.setExpiresAt(Instant.now().plus(SESSION_HOURS, ChronoUnit.HOURS));
        return sessionRepo.save(session);
    }

    /** A live (not simulated) session on a flow that already belongs to one client, as if they had
     *  opened it signed in. An admin uses it to prepare work the client then finds under their own
     *  account, e.g. a questionnaire filled in for them that they carry on from their account menu. */
    @Transactional
    public FlowSession startForClient(String pageFlowId, String clientUserId) {
        if (clientUserId == null || clientUserId.isBlank()) {
            throw new IllegalArgumentException("clientUserId is required");
        }
        FlowSession session = start(pageFlowId, false);
        session.setClientUserId(clientUserId);
        return sessionRepo.save(session);
    }

    /** Explicit PageFlow.startPageId if set, else the flow's earliest-created page — mirrors
     *  the same default-if-unset convention as Page.effectivePreviousPageId/effectiveErrorPageId;
     *  an explicit start page always supersedes this fallback. */
    private String effectiveStartPageId(PageFlow flow) {
        if (flow.getStartPageId() != null) {
            return flow.getStartPageId();
        }
        return pageRepo.findByPageFlowId(flow.getId()).stream()
            .min(Comparator.comparing(Page::getCreatedAt))
            .map(Page::getId)
            .orElse(null);
    }

    public FlowSession get(String token) {
        return sessionRepo.findByTokenAndExpiresAtAfter(token, Instant.now())
            .orElseThrow(() -> new NoSuchElementException("FlowSession not found or expired: " + token));
    }

    /** Row-locked variant of get() — callers doing their own check-then-write against
     *  session state (e.g. "start the pipeline unless it's already started") should wrap
     *  this and their write in one @Transactional method so the lock spans both. */
    @Transactional
    public FlowSession getForUpdate(String token) {
        return sessionRepo.findWithLockByTokenAndExpiresAtAfter(token, Instant.now())
            .orElseThrow(() -> new NoSuchElementException("FlowSession not found or expired: " + token));
    }

    /** Associates this session with an authenticated ClientUser. First-write-wins — a
     *  no-op if clientUserId is null (visitor still anonymous) or the session is already
     *  linked, so a session can never be re-attributed to a different account mid-flow. */
    @Transactional
    public void linkClientUser(String token, String clientUserId) {
        if (clientUserId == null) {
            return;
        }
        FlowSession session = get(token);
        if (session.getClientUserId() != null) {
            return;
        }
        session.setClientUserId(clientUserId);
        session.setUpdatedAt(Instant.now());
        sessionRepo.save(session);
    }

    /** Reverses linkClientUser — called on sign-out so a session sitting on a
     *  requiresAuth page re-triggers AuthRequiredException instead of continuing to
     *  render from its now-stale cached link (the LogoutWidget has no effect on a
     *  requiresAuth page otherwise, since renderCurrentPage only ever checks
     *  session.getClientUserId(), never the request's live auth cookie). */
    @Transactional
    public void unlinkClientUser(String token) {
        FlowSession session = get(token);
        if (session.getClientUserId() == null) {
            return;
        }
        session.setClientUserId(null);
        session.setUpdatedAt(Instant.now());
        sessionRepo.save(session);
    }

    @Transactional
    public FlowSession updateContext(String token, String contextPatchJson) {
        FlowSession session = get(token);
        Map<String, Object> patch;
        try {
            patch = objectMapper.readValue(contextPatchJson, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            throw new IllegalArgumentException("contextPatchJson must be a valid JSON object");
        }
        Map<String, Object> merged;
        try {
            merged = session.getContextJson() == null || session.getContextJson().isBlank()
                ? new java.util.LinkedHashMap<>()
                : new java.util.LinkedHashMap<>(objectMapper.readValue(session.getContextJson(), new TypeReference<Map<String, Object>>() {}));
        } catch (Exception e) {
            merged = new java.util.LinkedHashMap<>();
        }
        merged.putAll(patch);
        try {
            session.setContextJson(objectMapper.writeValueAsString(merged));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize merged context", e);
        }
        session.setUpdatedAt(Instant.now());
        return sessionRepo.save(session);
    }

    @Transactional
    public AdvanceResult advance(String token, String outcomeKey) {
        FlowSession session = get(token);
        if (session.isEnded()) {
            throw new IllegalStateException("FlowSession has already ended: " + token);
        }
        PageTransition transition = pageTransitionService.resolve(session.getCurrentPageId(), outcomeKey)
            .orElseThrow(() -> new IllegalArgumentException(
                "No transition for outcome '" + outcomeKey + "' from page " + session.getCurrentPageId()));

        FlowSessionEvent event = new FlowSessionEvent();
        event.setId(UUID.randomUUID().toString());
        event.setFlowSessionToken(token);
        event.setSourcePageId(session.getCurrentPageId());
        event.setOutcomeKey(outcomeKey);
        event.setTargetKind(transition.getTargetKind());
        event.setTargetPageId(transition.getTargetPageId());
        event.setSimulated(session.isSimulated());
        eventRepo.save(event);

        String redirectToFlowId = null;
        String nextUrl = null;
        if ("PAGE".equals(transition.getTargetKind())) {
            Page targetPage = pageRepo.findById(transition.getTargetPageId())
                .orElseThrow(() -> new NoSuchElementException("Page not found: " + transition.getTargetPageId()));
            if (targetPage.isRequiresAuth() && session.getClientUserId() == null && !session.isSimulated()) {
                throw new AuthRequiredException("Page requires authentication: " + targetPage.getId());
            }
            session.setCurrentPageId(transition.getTargetPageId());
        } else {
            PageFlow flow = pageFlowRepo.findById(session.getPageFlowId())
                .orElseThrow(() -> new NoSuchElementException("PageFlow not found: " + session.getPageFlowId()));
            String endAction = flow.getEndAction();
            session.setEnded(true);
            if ("END_PAGE".equals(endAction)) {
                session.setCurrentPageId(flow.getEndPageId());
            } else if ("REDIRECT_FLOW".equals(endAction)) {
                session.setCurrentPageId(null);
                redirectToFlowId = flow.getEndTargetFlowId();
            } else if ("CREATE_ENGAGEMENT".equals(endAction)) {
                session.setCurrentPageId(null);
                // Never trigger a real downstream engagement from an admin Simulate preview —
                // the simulated session still ends normally, with no next URL.
                if (!session.isSimulated()) {
                    String engagementId = flowEngagementService.triggerEngagement(flow, session);
                    nextUrl = flowEngagementService.nextUrl(engagementId, session);
                }
            } else {
                session.setCurrentPageId(null);
            }
        }
        session.setUpdatedAt(Instant.now());
        return new AdvanceResult(sessionRepo.save(session), redirectToFlowId, nextUrl);
    }

    /** Admin-only simulate jump: sets the session's current page directly, bypassing
     *  the transition graph. Only valid on simulated sessions so it can never be misused
     *  to skip pages in a live visitor session. */
    @Transactional
    public FlowSession jumpSimulated(String token, String targetPageId) {
        FlowSession session = get(token);
        if (!session.isSimulated()) {
            throw new IllegalStateException("Jump is only allowed on simulated sessions");
        }
        Page page = pageRepo.findById(targetPageId)
            .orElseThrow(() -> new NoSuchElementException("Page not found: " + targetPageId));
        if (!page.getPageFlowId().equals(session.getPageFlowId())) {
            throw new IllegalArgumentException("Page does not belong to this session's flow");
        }
        session.setCurrentPageId(targetPageId);
        session.setEnded(false);
        session.setUpdatedAt(Instant.now());
        return sessionRepo.save(session);
    }

    public List<FlowSessionEvent> history(String token) {
        get(token); // validate exists and not expired
        return eventRepo.findByFlowSessionTokenOrderByOccurredAtAsc(token);
    }

    public record AdvanceResult(FlowSession session, String redirectToFlowId, String nextUrl) {}
}
