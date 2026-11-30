package ai.genesisbrands.service;

import java.time.Instant;
import java.util.List;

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
 */
public record ClientWorkItem(
    String id,
    String title,
    boolean unlocked,
    List<Variant> variants,
    boolean inProgress,
    String statusNote,
    boolean current,
    Instant completedAt
) {
    /**
     * @param decision what a client needs to compare variants and pick one, or null when the
     *                 tenant offers no choice for this item
     * @param locked   the client's package does not include this variant: it can be previewed
     *                 but has no assets, and the dashboard offers an upgrade instead
     */
    public record Variant(
        String key,
        boolean chosen,
        List<Asset> assets,
        List<VersionRef> versions,
        Decision decision,
        boolean locked
    ) {
        public Variant(String key, boolean chosen, List<Asset> assets, List<VersionRef> versions) {
            this(key, chosen, assets, versions, null, false);
        }
        public Variant(String key, boolean chosen, List<Asset> assets, List<VersionRef> versions, Decision decision) {
            this(key, chosen, assets, versions, decision, false);
        }
    }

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
        String previewUrl
    ) {}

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
        String derivedFrom
    ) {
        public Asset {
            formats = formats == null ? List.of() : List.copyOf(formats);
        }

        /** The original six-field shape; id, formats and derivedFrom stay empty. */
        public Asset(String kind, String label, boolean ready, String previewUrl, String downloadUrl, String inlineSvg) {
            this(kind, label, ready, previewUrl, downloadUrl, inlineSvg, null, List.of(), null);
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
