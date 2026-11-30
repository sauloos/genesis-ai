package ai.genesisbrands.fulfilment.photos;

import ai.genesisbrands.fulfilment.templates.ColourSwatches;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The colours a product's mockups can be shown in: the template's sold colours
 * ({@code optionsSchema.colours[{key, label, hex}]}) that a partner makes and that have a swatch
 * (their own {@code hex}, else one known for their name).
 */
public final class MockupColours {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** A colour a mockup can be recoloured to. */
    public record Swatch(String key, String label, String hex) {}

    private MockupColours() {}

    /** {@code offered} empty: every colour in the schema is on offer. */
    public static List<Swatch> of(String optionsSchemaJson, Optional<Set<String>> offered) {
        if (optionsSchemaJson == null || optionsSchemaJson.isBlank()) return List.of();
        List<Swatch> out = new ArrayList<>();
        try {
            JsonNode arr = JSON.readTree(optionsSchemaJson).path("colours");
            if (!arr.isArray()) return List.of();
            for (JsonNode c : arr) {
                String key = c.path("key").asText("");
                if (key.isEmpty() || offered.map(s -> !s.contains(key)).orElse(false)) continue;
                String label = c.path("label").asText(key);
                String hex = c.path("hex").asText("");
                if (ProductPhotoService.parseHex(hex) == null) hex = ColourSwatches.hex(label);
                if (hex == null || ProductPhotoService.parseHex(hex) == null) continue;
                out.add(new Swatch(key, label, hex.startsWith("#") ? hex.toLowerCase() : "#" + hex.toLowerCase()));
            }
        } catch (Exception e) {
            return List.of();
        }
        return out;
    }

    /** The swatch for {@code key}, if it is one of {@code swatches}. */
    public static Optional<Swatch> find(List<Swatch> swatches, String key) {
        if (key == null || key.isBlank()) return Optional.empty();
        return swatches.stream().filter(s -> s.key().equals(key)).findFirst();
    }
}
