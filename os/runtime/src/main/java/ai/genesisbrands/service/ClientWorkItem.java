package ai.genesisbrands.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Generic shape for one client-owned deliverable, consumed by the core
 * {@code dashboardAssets}/{@code dashboardAgents} widgets. Mirrors the
 * ConsultantSubject split: the platform defines this shape, {@link ClientWorkspaceProvider}'s
 * tenant implementation decides what's inside it (today, an Engagement's DirectionOutputs).
 *
 * @param inProgress the item is still being produced; the dashboard re-checks until it isn't
 * @param statusNote a client-facing line about the item's state (e.g. why it has no assets
 *                   yet), or null
 * @param current    true for the client's newest delivered item: the one agents regenerate
 *                   into and the dashboard treats as "your brand now"
 * @param completedAt when the item was delivered, or null while it is not finished
 * @param stage      while {@code inProgress}: a plain-words line on what is being made now
 *                   ("Writing your copy"), or null
 * @param estimate   while {@code inProgress}: a rough range of how long the whole item takes, or null
 * @param failure    set when the item failed and produced nothing; says what the client can do next
 * @param updatedAt  when the item last changed, or null
 * @param progress   while {@code inProgress} (or after a failure): the step-by-step record of the
 *                   work, or null when the tenant keeps none
 * @param switchesLeft how many more times the client may switch the chosen variant, or null for no limit
 */
public record ClientWorkItem(
    String id,
    String title,
    boolean unlocked,
    List<Variant> variants,
    boolean inProgress,
    String statusNote,
    boolean current,
    Instant completedAt,
    String stage,
    Estimate estimate,
    Failure failure,
    Instant updatedAt,
    Progress progress,
    Integer switchesLeft
) {
    /** Without a switch limit: switchesLeft stays null (no limit, or the tenant keeps none). */
    public ClientWorkItem(String id, String title, boolean unlocked, List<Variant> variants,
                          boolean inProgress, String statusNote, boolean current, Instant completedAt,
                          String stage, Estimate estimate, Failure failure, Instant updatedAt, Progress progress) {
        this(id, title, unlocked, variants, inProgress, statusNote, current, completedAt, stage, estimate,
            failure, updatedAt, progress, null);
    }

    /** The twelve-field shape from before progress records; progress stays null. */
    public ClientWorkItem(String id, String title, boolean unlocked, List<Variant> variants,
                          boolean inProgress, String statusNote, boolean current, Instant completedAt,
                          String stage, Estimate estimate, Failure failure, Instant updatedAt) {
        this(id, title, unlocked, variants, inProgress, statusNote, current, completedAt, stage, estimate,
            failure, updatedAt, null);
    }

    /** The original six-field shape; everything after statusNote stays empty. */
    public ClientWorkItem(String id, String title, boolean unlocked, List<Variant> variants,
                          boolean inProgress, String statusNote) {
        this(id, title, unlocked, variants, inProgress, statusNote, false, null, null, null, null, null, null);
    }

    /** With the current/delivered flags only; stage, estimate, failure and updatedAt stay null. */
    public ClientWorkItem(String id, String title, boolean unlocked, List<Variant> variants,
                          boolean inProgress, String statusNote, boolean current, Instant completedAt) {
        this(id, title, unlocked, variants, inProgress, statusNote, current, completedAt, null, null, null, null, null);
    }

    /** With progress and failure details only; not current, not delivered. */
    public ClientWorkItem(String id, String title, boolean unlocked, List<Variant> variants,
                          boolean inProgress, String statusNote, String stage, Estimate estimate,
                          Failure failure, Instant updatedAt) {
        this(id, title, unlocked, variants, inProgress, statusNote, false, null, stage, estimate, failure, updatedAt);
    }

    /**
     * The live record of work on an item. Generic: a step is anything the tenant does in order, a
     * group is a parallel strand of steps (for Genesis Brands, one per direction).
     *
     * @param steps      the shared steps, in order
     * @param groups     parallel strands, each with its own steps (empty when there are none)
     * @param startedAt  when the work began
     * @param heartbeatAt the last sign of life from whatever is doing the work, or null
     * @param estimate   a range for the whole job, from history where there is some
     * @param readBack   short lines that say the client's own answers back to them while they wait
     */
    public record Progress(List<Step> steps, List<Group> groups, Instant startedAt, Instant heartbeatAt,
                           Estimate estimate, List<String> readBack) {
        public Progress {
            steps = steps == null ? List.of() : List.copyOf(steps);
            groups = groups == null ? List.of() : List.copyOf(groups);
            readBack = readBack == null ? List.of() : List.copyOf(readBack);
        }
    }

    /** @param state one of {@code pending}, {@code active}, {@code done}, {@code failed}, {@code skipped} */
    public record Step(String key, String label, String state, String detail, Instant startedAt, Instant finishedAt) {}

    /** A parallel strand of steps; {@code variantKey} ties it to a variant when it is one. */
    public record Group(String variantKey, String label, List<Step> steps) {
        public Group {
            steps = steps == null ? List.of() : List.copyOf(steps);
        }
    }

    /** A rough duration range in minutes; never a promise. */
    public record Estimate(int minMinutes, int maxMinutes) {}

    /**
     * What a client sees when an item failed. {@code message} is in customer words (never an
     * exception text). {@code retryUrl} is a POST the client's session authorises, set only
     * when the tenant has a safe customer retry; {@code supportUrl} overrides the widget's own
     * support link.
     */
    public record Failure(String message, boolean retryable, String retryUrl, String supportUrl) {}

    /**
     * What it costs to unlock a locked variant, from the tenant's product catalogue.
     *
     * @param priceLabel the price as the client reads it ("$49")
     * @param url        where to buy it
     */
    public record Offer(String priceLabel, long priceCents, String currency, String url) {}

    /**
     * @param decision what a client needs to compare variants and pick one, or null when the
     *                 tenant offers no choice for this item
     * @param locked   the client's package does not include this variant: it can be previewed
     *                 but has no assets, and the dashboard offers an upgrade instead
     * @param offer    for a locked variant: the price and link to unlock it, or null when the
     *                 tenant has none (the dashboard then falls back to its own unlock link)
     * @param identity the variant's identity facts (colours, type, voice) the brand kit shows as
     *                 their own items, or null when the tenant has none
     * @param preview  the client-safe "look inside" block, present whether or not the variant is
     *                 owned; it never carries a file URL for a locked variant. Null when the tenant has none
     */
    public record Variant(
        String key,
        boolean chosen,
        List<Asset> assets,
        List<VersionRef> versions,
        Decision decision,
        boolean locked,
        Offer offer,
        Identity identity,
        Preview preview
    ) {
        public Variant(String key, boolean chosen, List<Asset> assets, List<VersionRef> versions,
                       Decision decision, boolean locked, Offer offer, Identity identity) {
            this(key, chosen, assets, versions, decision, locked, offer, identity, null);
        }
        public Variant(String key, boolean chosen, List<Asset> assets, List<VersionRef> versions,
                       Decision decision, boolean locked, Offer offer) {
            this(key, chosen, assets, versions, decision, locked, offer, null, null);
        }
        public Variant(String key, boolean chosen, List<Asset> assets, List<VersionRef> versions,
                       Decision decision, boolean locked) {
            this(key, chosen, assets, versions, decision, locked, null);
        }
        public Variant(String key, boolean chosen, List<Asset> assets, List<VersionRef> versions) {
            this(key, chosen, assets, versions, null, false);
        }
        public Variant(String key, boolean chosen, List<Asset> assets, List<VersionRef> versions, Decision decision) {
            this(key, chosen, assets, versions, decision, false);
        }
    }

    /**
     * What "look inside" shows of one variant before (or without) buying it. Client-safe by
     * construction: the tenant fills it from the deliverables the client is shown anyway (words,
     * colours, voice), never from internal working documents, and a locked variant carries no
     * file URL at all.
     *
     * @param purpose       the variant's mission in the client's own terms, or null
     * @param logoVersions  the logo's versions; {@code fullUrl}/{@code reversedUrl} only when owned
     * @param colourRoles   each colour with what it is for
     * @param voiceSay      example lines the brand says
     * @param voiceNever    example lines the brand never says
     * @param applications  where the brand is shown in use (card, banner, signature)
     */
    public record Preview(String purpose, List<PreviewLogo> logoVersions, List<ColourRole> colourRoles,
                          List<String> voiceSay, List<String> voiceNever, List<Application> applications) {
        public Preview {
            logoVersions = logoVersions == null ? List.of() : List.copyOf(logoVersions);
            colourRoles = colourRoles == null ? List.of() : List.copyOf(colourRoles);
            voiceSay = voiceSay == null ? List.of() : List.copyOf(voiceSay);
            voiceNever = voiceNever == null ? List.of() : List.copyOf(voiceNever);
            applications = applications == null ? List.of() : List.copyOf(applications);
        }
    }

    /** One logo version in a preview; the URLs are plain session-authorised GETs, null when locked. */
    public record PreviewLogo(String key, String label, String note, String fullUrl, String reversedUrl) {}

    public record ColourRole(String name, String hex, String role) {}

    /** One place the brand is shown in use; {@code imageUrl} null means the widget draws an illustration. */
    public record Application(String kind, String label, String imageUrl) {}

    /**
     * A variant's identity as facts, not files: what the brand kit shows as the Colours, Typography
     * and Voice items. Generic on purpose (any brand has colours, type and a voice); the tenant
     * decides what fills it. Every part is optional.
     */
    public record Identity(List<Colour> colours, Typography typography, Voice voice, LogoFamily logo) {
        public Identity {
            colours = colours == null ? List.of() : List.copyOf(colours);
            if (logo != null && logo.versions().isEmpty()) logo = null;
        }

        public Identity(List<Colour> colours, Typography typography, Voice voice) {
            this(colours, typography, voice, null);
        }

        public boolean isEmpty() {
            return colours.isEmpty() && (typography == null || typography.isEmpty())
                && (voice == null || voice.isEmpty()) && logo == null;
        }
    }

    /**
     * Every version of the logo, each in its colour ways, as files a client downloads.
     *
     * @param primary     the key of the version that is "the" logo
     * @param versions    in the order to show them, the primary first
     * @param downloadUrl the package of every version, or null
     * @param clearSpace  one plain line on the room to leave around it, or null
     * @param minimumSize one plain line on the smallest size, or null
     */
    public record LogoFamily(String primary, List<LogoVersion> versions, String downloadUrl, String clearSpace,
                             String minimumSize) {
        public LogoFamily {
            versions = versions == null ? List.of() : List.copyOf(versions);
        }
    }

    /**
     * One version of the logo ("horizontal", "stacked", "symbol", "wordmark", "icon").
     *
     * @param note what it is for, or null
     * @param ways its colour ways, full colour first
     */
    public record LogoVersion(String key, String label, String note, List<LogoWay> ways) {
        public LogoVersion {
            ways = ways == null ? List.of() : List.copyOf(ways);
        }
    }

    /**
     * One colour way of a version: a transparent PNG.
     *
     * @param key      "full", "one" or "reversed"
     * @param onDark   true when it is meant for a dark ground (reversed), so a preview shows it on one
     */
    public record LogoWay(String key, String label, String url, boolean onDark) {}

    /**
     * One brand colour with the values printers and developers ask for.
     *
     * @param hex     {@code #rrggbb}
     * @param role    what it is for ("Primary", "Accent"), or null
     * @param usage   one plain line on how to use it, or null
     * @param rgb     "47 93 80", or null
     * @param cmyk    "72 30 55 35", or null
     * @param pantone a Pantone reference, or null
     */
    public record Colour(String name, String hex, String role, String usage, String rgb, String cmyk,
                         String pantone) {}

    /** The brand's typefaces, as plain font-family names. */
    public record Typography(String headlineFont, String bodyFont, String notes) {
        public boolean isEmpty() { return headlineFont == null && bodyFont == null; }
    }

    /**
     * How the brand speaks and the lines a client pastes most often.
     *
     * @param principles how it sounds, each with a "say" and a "not" example where there is one
     * @param words      the brand's own words and what they mean
     */
    public record Voice(String tagline, String elevatorPitch, String mission, String story,
                        List<Principle> principles, List<NamedText> values, List<NamedText> words) {
        public Voice {
            principles = principles == null ? List.of() : List.copyOf(principles);
            values = values == null ? List.of() : List.copyOf(values);
            words = words == null ? List.of() : List.copyOf(words);
        }

        public boolean isEmpty() {
            return tagline == null && elevatorPitch == null && mission == null && story == null
                && principles.isEmpty() && values.isEmpty() && words.isEmpty();
        }
    }

    public record Principle(String name, String say, String not) {}

    public record NamedText(String name, String text) {}

    /**
     * The comparison card for one variant, consumed by the core {@code variantChooser} widget.
     * Every field is optional; the widget renders what is present. Tenant wording only, so the
     * platform never decides what a "direction" means.
     *
     * @param descriptor   one plain-words line on what makes this variant different
     * @param headlineFont a plain font-family name the tagline is set in (widget validates it)
     * @param palette      up to five {@code #rrggbb} colours
     * @param keeps        what this variant keeps from today
     * @param letsGo       what it deliberately lets go of
     * @param previewUrl   cover image, a plain GET the client's session authorises
     * @param mission      the variant's mission statement, or null
     * @param suggested    the tenant suggests this variant to the client
     * @param suggestionReason one plain line, drawn from the client's own answers, on why; null when there is none
     */
    public record Decision(
        String label,
        String descriptor,
        String tagline,
        String headlineFont,
        String summary,
        String personality,
        List<String> palette,
        List<String> keeps,
        List<String> letsGo,
        String bet,
        String risk,
        String previewUrl,
        String mission,
        boolean suggested,
        String suggestionReason
    ) {
        /** The twelve-field shape from before mission and suggestion. */
        public Decision(String label, String descriptor, String tagline, String headlineFont, String summary,
                        String personality, List<String> palette, List<String> keeps, List<String> letsGo,
                        String bet, String risk, String previewUrl) {
            this(label, descriptor, tagline, headlineFont, summary, personality, palette, keeps, letsGo, bet, risk,
                previewUrl, null, false, null);
        }
    }

    /**
     * @param downloadUrl the dashboard downloads by navigating to it, so it must be a plain
     *     GET that the client's session cookie authorises (no X-Api-Key or other custom
     *     header; exempt it with an {@code ApiKeyExemption}) and that answers with
     *     {@code Content-Disposition: attachment}.
     * @param id          optional stable asset id (a stored {@code ClientAsset} id in
     *                    os/fulfilment, or a tenant's own id); null for legacy provider items
     * @param formats     optional extra downloadable formats of the same asset (PDF, PNG, SVG,
     *                    ...); empty when the asset has only {@code downloadUrl}
     * @param derivedFrom optional id of the asset this one was made from (a business card made
     *                    from the logo), or null
     * @param thumbnailUrl optional real preview image (a brand book's cover, the logo PNG), a plain
     *                    GET the session authorises; null when there is none
     * @param updatedAt   optional time the asset last changed
     * @param meta        optional small facts to show ({@code format}, {@code pages}, {@code size});
     *                    empty when none
     * @param printKind   optional asset kind under which the file itself can be printed as a
     *                    product (a print template lists it in its spec's {@code accepts}); null
     *                    when the deliverable is not printed as it is. The tenant names the kind;
     *                    the platform only matches it against templates.
     */
    public record Asset(
        String kind,
        String label,
        boolean ready,
        String previewUrl,
        String downloadUrl,
        String inlineSvg,
        String id,
        List<AssetFormat> formats,
        String derivedFrom,
        String thumbnailUrl,
        Instant updatedAt,
        Map<String, String> meta,
        String printKind
    ) {
        public Asset {
            formats = formats == null ? List.of() : List.copyOf(formats);
            meta = meta == null ? Map.of() : Map.copyOf(meta);
        }

        /** The twelve-field shape; not printable as it is. */
        public Asset(String kind, String label, boolean ready, String previewUrl, String downloadUrl,
                     String inlineSvg, String id, List<AssetFormat> formats, String derivedFrom,
                     String thumbnailUrl, Instant updatedAt, Map<String, String> meta) {
            this(kind, label, ready, previewUrl, downloadUrl, inlineSvg, id, formats, derivedFrom, thumbnailUrl,
                updatedAt, meta, null);
        }

        /** The nine-field shape; thumbnail, updatedAt and meta stay empty. */
        public Asset(String kind, String label, boolean ready, String previewUrl, String downloadUrl,
                     String inlineSvg, String id, List<AssetFormat> formats, String derivedFrom) {
            this(kind, label, ready, previewUrl, downloadUrl, inlineSvg, id, formats, derivedFrom, null, null, Map.of());
        }

        /** The original six-field shape; id, formats and derivedFrom stay empty. */
        public Asset(String kind, String label, boolean ready, String previewUrl, String downloadUrl, String inlineSvg) {
            this(kind, label, ready, previewUrl, downloadUrl, inlineSvg, null, List.of(), null, null, null, Map.of());
        }
    }

    /**
     * One downloadable format of an asset.
     *
     * @param key  stable format key, e.g. {@code pdf}, {@code png}, {@code svg}, {@code print-pdf}
     * @param mime its media type
     * @param url  a plain GET the client's session authorises, like {@link Asset#downloadUrl()}
     */
    public record AssetFormat(String key, String mime, String url) {}

    public record VersionRef(int versionNumber, Instant createdAt) {}
}
