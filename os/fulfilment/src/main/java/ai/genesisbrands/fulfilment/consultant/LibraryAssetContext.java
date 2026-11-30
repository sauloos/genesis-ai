package ai.genesisbrands.fulfilment.consultant;

import ai.genesisbrands.fulfilment.library.LibraryEntry;
import ai.genesisbrands.fulfilment.library.LibraryService;
import ai.genesisbrands.service.ConsultantAssetContextProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Resolves "Refine with Consultant" refs against the client's own brand-kit library: deliverables,
 * assets and resources alike, with every direction visible. The ref is a library entry id; anything
 * else, or a locked entry the client has not bought, resolves to nothing.
 */
@Component
@ConditionalOnClass(name = "ai.genesisbrands.service.ConsultantAssetContextProvider")
public class LibraryAssetContext implements ConsultantAssetContextProvider {

    private static final int META_VALUE_MAX = 600;

    private final LibraryService library;

    public LibraryAssetContext(LibraryService library) {
        this.library = library;
    }

    @Override
    public Optional<AssetContext> describe(String clientUserId, String assetRef) {
        if (clientUserId == null || assetRef == null) return Optional.empty();
        return library.library(clientUserId, true).entries().stream()
            .filter(e -> assetRef.equals(e.id()) && !e.locked())
            .findFirst()
            .map(e -> new AssetContext(e.label(), describe(e)));
    }

    static String describe(LibraryEntry e) {
        StringBuilder sb = new StringBuilder("## ").append(e.label() == null ? "Brand kit item" : e.label()).append('\n');
        line(sb, "Kind", e.kind());
        line(sb, "Group", e.group());
        line(sb, "Stage", e.stage());
        line(sb, "Direction", e.direction() == null ? null
            : e.direction() + (e.chosen() ? " (the client's chosen direction)" : " (not the chosen direction)"));
        if (e.formats() != null && !e.formats().isEmpty()) {
            line(sb, "Formats", e.formats().stream().map(LibraryEntry.Format::key).collect(Collectors.joining(", ")));
        }
        if (e.versions() != null && e.versions().size() > 1) line(sb, "Versions", String.valueOf(e.versions().size()));
        if (e.derivedFrom() != null) line(sb, "Made from", e.derivedFrom());
        for (Map.Entry<String, String> m : e.meta().entrySet()) {
            String v = m.getValue();
            if (v == null || v.isBlank()) continue;
            line(sb, m.getKey(), v.length() > META_VALUE_MAX ? v.substring(0, META_VALUE_MAX) + "…" : v);
        }
        return sb.toString();
    }

    private static void line(StringBuilder sb, String name, String value) {
        if (value != null && !value.isBlank()) sb.append("- ").append(name).append(": ").append(value).append('\n');
    }
}
