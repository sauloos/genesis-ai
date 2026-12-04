package ai.genesisbrands.service;

import ai.genesisbrands.agent.logo.LogoFamily;
import ai.genesisbrands.agent.logo.LogoOutput;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.model.EngagementDirectionVersion;
import ai.genesisbrands.model.ProductOption;
import ai.genesisbrands.repository.ProductOptionRepository;
import ai.genesisbrands.repository.EngagementDirectionVersionRepository;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;
import ai.genesisbrands.service.EngagementOrchestratorService.EngagementResults;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Genesis Brands' answer to "what is a client's work item": a PAID/DONE Engagement, and
 * "what's inside it": its DirectionOutputs (Copy/Visual Identity/Logo/Playbook/Brand Book).
 * Implements the core {@link ClientWorkspaceProvider} SPI so the core
 * {@code dashboardAssets}/{@code dashboardAgents} widgets never call a genesis-brands
 * REST endpoint directly for this listing — only for the byte-serving mechanics
 * (PDF render, logo zip, preview image) that stay genuinely tenant-specific.
 */
@Component
@RequiredArgsConstructor
public class EngagementWorkspaceProvider implements ClientWorkspaceProvider, ClientVariantChooser {

    /** Pre-designs the client's kit once a direction is chosen (optional; absent in plain unit tests). */
    private ai.genesisbrands.service.StarterKitDelivery kitDelivery;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setKitDelivery(ai.genesisbrands.service.StarterKitDelivery kitDelivery) {
        this.kitDelivery = kitDelivery;
    }

    private static final Pattern HEX = Pattern.compile("#[0-9a-fA-F]{6}");

    private final EngagementRepository engagementRepo;
    private final EngagementDirectionVersionRepository versionRepo;
    private final ObjectMapper objectMapper;
    private final DirectionEntitlements entitlements;
    private final ProductOptionRepository productOptions;
    private final SoleDirectionAutoChooser autoChooser;
    private final AgentRegenerationService regeneration;
    private final ClientBrands brands;
    private final ProgressEstimator progressEstimator;

    // Plain-words lines under each direction's name; tenant wording, so they are config.
    @Value("${genesis.brands.directions.descriptor.anchored:Builds on who you are today}")
    private String anchoredDescriptor;
    @Value("${genesis.brands.directions.descriptor.evolved:A confident step forward}")
    private String evolvedDescriptor;
    @Value("${genesis.brands.directions.descriptor.disruptive:The boldest move in your category}")
    private String disruptiveDescriptor;

    // The direction suggested when the engagement has no suggestion of its own; blank turns the card off.
    @Value("${genesis.brands.directions.suggested:evolved}")
    private String suggestedDirection;

    // Where a locked direction is bought; the item and direction are appended as query parameters.
    @Value("${genesis.brands.directions.upgrade-url:/live/subscribe}")
    private String upgradeUrl;

    static final String STAGE_READING = "Reading your answers";
    static final String STAGE_SHAPING = "Shaping your three directions";
    static final String STAGE_WORKING = "Building your brand";
    static final String FAILURE_MESSAGE = EngagementProgressView.FAILURE_MESSAGE;

    /** The step a running engagement is on, from its progress record; saved fields only for runs that predate it. */
    static String stageOf(Engagement e, ObjectMapper mapper) {
        String active = EngagementProgressView.activeLabel(e, mapper);
        if (active != null) return active;
        if (e.getPurposePlaybookJson() == null && e.getBriefsJson() == null) return STAGE_READING;
        if (e.getBriefsJson() == null) return STAGE_SHAPING;
        return STAGE_WORKING;
    }

    @Override
    public List<ClientWorkItem> listMine(String clientUserId) {
        List<ClientWorkItem> items = brands.activeEngagements(clientUserId).stream()
            .map(e -> switch (e.getStatus()) {
                case DONE -> toWorkItem(autoChooser.apply(e));
                // No customer retry exists (a re-run is an admin action), so a failure is never retryable here.
                case FAILED -> {
                    String msg = EngagementProgressView.failureMessage(e);
                    yield new ClientWorkItem(e.getId(), "Your brand", false, List.of(), false, msg, false, null,
                        null, null, new ClientWorkItem.Failure(msg, false, null, null), e.getUpdatedAt(),
                        EngagementProgressView.of(e, objectMapper, null));
                }
                default -> {
                    ClientWorkItem.Estimate est = progressEstimator.estimate(3);
                    yield new ClientWorkItem(e.getId(), "Your brand", false, List.of(), true,
                        "Genesis AI is creating your brand.", false, null, stageOf(e, objectMapper), est, null,
                        e.getUpdatedAt(), EngagementProgressView.of(e, objectMapper, est));
                }
            })
            .filter(w -> !w.variants().isEmpty() || w.statusNote() != null)
            .toList();
        // Newest delivered item (the list is newest first) is the current one.
        int currentIdx = -1;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).completedAt() != null && !items.get(i).variants().isEmpty()) { currentIdx = i; break; }
        }
        if (currentIdx < 0) return items;
        List<ClientWorkItem> out = new java.util.ArrayList<>(items);
        ClientWorkItem c = out.get(currentIdx);
        out.set(currentIdx, new ClientWorkItem(c.id(), c.title(), c.unlocked(), c.variants(), c.inProgress(),
            c.statusNote(), true, c.completedAt(), c.stage(), c.estimate(), c.failure(), c.updatedAt(), c.progress()));
        return out;
    }

    @Override
    public List<Space> spaces(String clientUserId) {
        List<ClientBrands.Brand> all = brands.brands(clientUserId);
        String active = brands.active(clientUserId).map(ClientBrands.Brand::key).orElse(null);
        return all.stream()
            .map(b -> new Space(b.key(), b.name(), b.inProgress() ? "Being created" : null, b.key().equals(active),
                b.engagements().stream().map(Engagement::getCreatedAt).filter(java.util.Objects::nonNull)
                    .min(Instant::compareTo).orElse(null)))
            .toList();
    }

    @Override
    public Optional<ClientWorkItem.Variant> loadVersion(
        String workItemId, String variantKey, int versionNumber, String clientUserId) {
        Engagement e = engagementRepo.findById(workItemId).orElse(null);
        if (e == null || !clientUserId.equals(e.getClientUserId())) {
            return Optional.empty();
        }
        if (!entitlements.owns(e, variantKey)) {
            return Optional.empty();
        }
        return versionRepo.findByEngagementIdAndDirectionAndVersionNumber(
                workItemId, variantKey.toUpperCase(), versionNumber)
            .flatMap(this::parseArchivedVariant);
    }

    @Override
    public void restoreVersion(String workItemId, String variantKey, int versionNumber, String clientUserId) {
        Engagement e = engagementRepo.findById(workItemId).orElse(null);
        if (e == null || !clientUserId.equals(e.getClientUserId())) {
            throw new NoSuchElementException("Work item not found: " + workItemId);
        }
        regeneration.restoreVersion(workItemId, variantKey, versionNumber, clientUserId);
    }

    @Override
    public ClientWorkItem choose(String workItemId, String variantKey, String clientUserId) {
        Engagement e = engagementRepo.findById(workItemId).orElse(null);
        if (e == null || !clientUserId.equals(e.getClientUserId())) {
            throw new NoSuchElementException("Work item not found: " + workItemId);
        }
        if (e.getStatus() != Engagement.Status.DONE) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Your brand is not finished yet");
        }
        EngagementResults results = parseResults(e.getResultsJson());
        DirectionOutput chosen = results == null ? null : results.directions().stream()
            .filter(d -> d.direction().equalsIgnoreCase(variantKey)).findFirst().orElse(null);
        if (chosen == null) {
            throw new NoSuchElementException("Unknown direction: " + variantKey);
        }
        entitlements.choose(e, chosen.direction());
        e.setUpdatedAt(Instant.now());
        Engagement saved = engagementRepo.save(e);
        if (kitDelivery != null) kitDelivery.deliverForClient(saved.getClientUserId());
        return toWorkItem(saved);
    }

    private ClientWorkItem toWorkItem(Engagement e) {
        EngagementResults results = parseResults(e.getResultsJson());
        boolean unlocked = e.getPaymentStatus() == Engagement.PaymentStatus.PAID;
        List<DirectionOutput> dirs = results != null ? results.directions() : List.of();
        String title = dirs.isEmpty() || dirs.get(0).brief() == null ? "Your brand"
            : dirs.get(0).brief().brand().name();

        List<ClientWorkItem.Variant> variants = dirs.stream()
            .filter(dir -> dir.pdfBlobPath() != null || dir.logo() != null)
            .map(dir -> toVariant(e.getId(), e.getChosenDirection(), dir, true, true,
                entitlements.owns(e, dir.direction()), e.getUpdatedAt(), entitlements.isOneDirectionPackage(e),
                suggestionFor(e)))
            .toList();

        return new ClientWorkItem(e.getId(), title, unlocked, variants, false, null, false,
            e.getUpdatedAt(), null, null, null, e.getUpdatedAt(), deliveredProgress(e), entitlements.switchesLeft(e));
    }

    /**
     * For a delivered item only the timing, so the chooser can say "it took N minutes": no steps and
     * no read-back (those belong to the wait). Null when the start time is unknown.
     */
    private ClientWorkItem.Progress deliveredProgress(Engagement e) {
        EngagementProgress p = EngagementProgress.parse(e.getProgressJson(), objectMapper);
        Instant started = p != null && p.startedAt() > 0 ? Instant.ofEpochMilli(p.startedAt()) : e.getCreatedAt();
        if (started == null) return null;
        return new ClientWorkItem.Progress(List.of(), List.of(), started, null, null, List.of());
    }

    /** The suggested direction key (upper case) and its reason; the key is null when nothing is suggested. */
    record Suggestion(String direction, String reason) {}

    Suggestion suggestionFor(Engagement e) {
        String d = e.getSuggestedDirection() != null && !e.getSuggestedDirection().isBlank()
            ? e.getSuggestedDirection() : suggestedDirection;
        if (d == null || d.isBlank()) return new Suggestion(null, null);
        return new Suggestion(d.trim().toUpperCase(), clean(e.getSuggestionReason()));
    }

    private ClientWorkItem.Variant toVariant(String engagementId, String chosenDirection,
                                              DirectionOutput dir, boolean isCurrent, boolean withDecision,
                                              boolean owned, Instant updatedAt, boolean offerUpgrade) {
        return toVariant(engagementId, chosenDirection, dir, isCurrent, withDecision, owned, updatedAt,
            offerUpgrade, new Suggestion(null, null));
    }

    private ClientWorkItem.Variant toVariant(String engagementId, String chosenDirection,
                                              DirectionOutput dir, boolean isCurrent, boolean withDecision,
                                              boolean owned, Instant updatedAt, boolean offerUpgrade,
                                              Suggestion suggestion) {
        boolean chosen = dir.direction().equalsIgnoreCase(chosenDirection);
        List<ClientWorkItem.Asset> assets = new java.util.ArrayList<>();

        if (owned) {
            ClientWorkItem.Asset pdf = buildPdfAsset(engagementId, dir, isCurrent, updatedAt);
            if (pdf != null) assets.add(pdf);
            ClientWorkItem.Asset logo = buildLogoAsset(engagementId, dir, isCurrent, updatedAt);
            if (logo != null) assets.add(logo);
        }

        List<ClientWorkItem.VersionRef> versions = isCurrent
            ? versionRepo.findByEngagementIdAndDirectionOrderByVersionNumberDesc(engagementId, dir.direction())
                .stream()
                .map(v -> new ClientWorkItem.VersionRef(v.getVersionNumber(), v.getCreatedAt()))
                .toList()
            : List.of();

        ClientWorkItem.Decision decision = withDecision ? decisionOf(engagementId, dir, suggestion) : null;
        // Before payment a locked direction is bought through the package step, so no upgrade is offered;
        // an Essential client is offered Professional at the price difference.
        ClientWorkItem.Offer offer = owned || !offerUpgrade ? null : offerFor(engagementId, dir.direction());
        // Colours, type, voice and the logo family are part of what the client bought, like the files.
        ClientWorkItem.Identity identity = owned
            ? DirectionIdentity.of(dir, isCurrent, isCurrent ? logoZipUrl(engagementId, dir) : null) : null;
        ClientWorkItem.Preview preview = withDecision ? DirectionPreview.of(engagementId, dir, owned) : null;
        return new ClientWorkItem.Variant(dir.direction(), chosen, assets, versions, decision, !owned, offer, identity,
            preview);
    }

    /**
     * The price and link to unlock a locked direction for a client who holds the one-direction
     * package: the all-directions package at the price DIFFERENCE between the two package options
     * ({@link PackageUpgrade}), read from the catalogue. Null when the catalogue has no priced
     * all-directions option, so the widget keeps its own unlock link.
     */
    ClientWorkItem.Offer offerFor(String engagementId, String direction) {
        PackageUpgrade.Price price = PackageUpgrade.difference(productOptions).orElse(null);
        if (price == null || upgradeUrl == null || upgradeUrl.isBlank()) return null;
        String url = upgradeUrl + (upgradeUrl.contains("?") ? "&" : "?")
            + "item=" + java.net.URLEncoder.encode(engagementId, java.nio.charset.StandardCharsets.UTF_8)
            + "&direction=" + java.net.URLEncoder.encode(direction, java.nio.charset.StandardCharsets.UTF_8);
        return new ClientWorkItem.Offer(priceLabel(price.cents(), price.currency()),
            price.cents(), price.currency(), url);
    }

    static String priceLabel(long cents, String currency) {
        java.text.NumberFormat fmt = java.text.NumberFormat.getCurrencyInstance(java.util.Locale.US);
        try {
            fmt.setCurrency(java.util.Currency.getInstance(currency == null ? "USD" : currency.toUpperCase()));
        } catch (IllegalArgumentException ex) {
            // unknown code: keep dollars
        }
        fmt.setMinimumFractionDigits(cents % 100 == 0 ? 0 : 2);
        return fmt.format(cents / 100.0);
    }

    /** What the chooser shows for one direction: the brief's own words, palette and type. */
    private ClientWorkItem.Decision decisionOf(String engagementId, DirectionOutput dir, Suggestion suggestion) {
        boolean suggested = suggestion.direction() != null && suggestion.direction().equalsIgnoreCase(dir.direction());
        var purpose = dir.brief() == null ? null : dir.brief().purpose();
        var visual = dir.visualIdentity();
        List<String> palette = visual == null || visual.colorPalette() == null ? List.of()
            : visual.colorPalette().stream().map(c -> c == null ? null : c.hex())
                .filter(h -> h != null && HEX.matcher(h).matches()).limit(5).toList();
        String font = visual == null || visual.typography() == null ? null : visual.typography().headlineFont();
        String tagline = dir.copy() == null ? null : dir.copy().tagline();
        return new ClientWorkItem.Decision(
            capitalize(dir.direction()),
            descriptorOf(dir.direction()),
            clean(tagline),
            clean(font),
            purpose == null ? null : clean(purpose.summary()),
            purpose == null ? null : clean(purpose.archetype()),
            palette,
            purpose == null ? List.of() : cleanList(purpose.retains()),
            purpose == null ? List.of() : cleanList(purpose.releases()),
            purpose == null ? null : clean(purpose.bet()),
            purpose == null ? null : clean(purpose.risk()),
            "/api/engagements/" + engagementId + "/preview/" + dir.direction(),
            dir.copy() == null ? null : clean(dir.copy().missionStatement()),
            suggested, suggested ? suggestion.reason() : null);
    }

    private String descriptorOf(String direction) {
        return switch (direction.toUpperCase()) {
            case "ANCHORED" -> anchoredDescriptor;
            case "EVOLVED" -> evolvedDescriptor;
            case "DISRUPTIVE" -> disruptiveDescriptor;
            default -> null;
        };
    }

    private static String clean(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static List<String> cleanList(List<String> items) {
        return items == null ? List.of()
            : items.stream().map(EngagementWorkspaceProvider::clean).filter(java.util.Objects::nonNull).limit(3).toList();
    }

    private ClientWorkItem.Asset buildPdfAsset(String engagementId, DirectionOutput dir, boolean isCurrent,
                                               Instant updatedAt) {
        boolean ready = dir.pdfBlobPath() != null;
        if (!ready) return null;
        String label = capitalize(dir.direction()) + " Brand Book";
        String downloadUrl = isCurrent ? "/api/engagements/" + engagementId + "/pdf/" + dir.direction() : null;
        String previewUrl = isCurrent ? "/api/engagements/" + engagementId + "/preview/" + dir.direction() : null;
        // The preview route serves the brand book's cover (its first page), so it is the thumbnail too.
        // Its print kind lets the brand kit put it on a product that prints it as a book.
        return new ClientWorkItem.Asset("document", label, true, previewUrl, downloadUrl, null, null, List.of(), null,
            previewUrl, updatedAt, Map.of("format", "PDF"),
            isCurrent ? ai.genesisbrands.agent.brandbook.BrandBookPrintReadyPreparer.KIND : null);
    }

    private ClientWorkItem.Asset buildLogoAsset(String engagementId, DirectionOutput dir, boolean isCurrent,
                                                Instant updatedAt) {
        LogoOutput logo = dir.logo();
        if (logo == null) return null;
        String label = capitalize(dir.direction()) + " Logo";
        boolean hasZip = dir.logoZipBlobPath() != null;
        String downloadUrl = isCurrent ? logoZipUrl(engagementId, dir) : null;
        // A brand whose primary is a composed version shows that one; otherwise the approved image.
        String familyPrimary = primaryLogoUrl(dir.logoFamily());
        String previewUrl = !isCurrent ? null : familyPrimary != null ? familyPrimary : logo.imageUrl();
        String inlineSvg = isCurrent && logo.method() == LogoOutput.Method.SVG_CONCEPT ? logo.svgMarkup() : null;
        // The logo PNG itself is the thumbnail; an SVG logo has no image URL and renders from inlineSvg.
        Map<String, String> meta = hasZip ? Map.of("format", inlineSvg != null ? "SVG, PNG" : "PNG") : Map.of();
        return new ClientWorkItem.Asset("image", label, true, previewUrl, downloadUrl, inlineSvg, null, List.of(), null,
            previewUrl, updatedAt, meta);
    }

    private static String logoZipUrl(String engagementId, DirectionOutput dir) {
        return dir.logoZipBlobPath() == null ? null : "/api/engagements/" + engagementId + "/logos/" + dir.direction();
    }

    /** The primary version's full-colour file, when the primary is not the approved image itself. */
    static String primaryLogoUrl(LogoFamily family) {
        if (family == null || family.primary() == null || LogoFamily.LOCKUP.equals(family.primary())) return null;
        LogoFamily.Version v = family.version(family.primary());
        return v == null || v.files() == null ? null : v.files().get(LogoFamily.FULL);
    }

    private Optional<ClientWorkItem.Variant> parseArchivedVariant(EngagementDirectionVersion version) {
        try {
            DirectionOutput dir = objectMapper.readValue(version.getDirectionOutputJson(), DirectionOutput.class);
            return Optional.of(toVariant(version.getEngagementId(), null, dir, false, false, true, version.getCreatedAt(), false));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }

    private EngagementResults parseResults(String resultsJson) {
        if (resultsJson == null) return null;
        try {
            return objectMapper.readValue(resultsJson, EngagementResults.class);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String capitalize(String direction) {
        return direction.charAt(0) + direction.substring(1).toLowerCase();
    }
}
