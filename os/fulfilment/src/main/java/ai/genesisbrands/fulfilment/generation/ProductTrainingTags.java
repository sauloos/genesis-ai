package ai.genesisbrands.fulfilment.generation;

import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.training.TrainingTagSource;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The catalogue's product types as training tags ("Mug", "T-shirt"...), so a trainer can write
 * best practice for one product type; {@link ProductArtDirector} retrieves it by the same kind.
 */
@Component
public class ProductTrainingTags implements TrainingTagSource {

    private final PrintTemplateRepository templates;

    public ProductTrainingTags(PrintTemplateRepository templates) {
        this.templates = templates;
    }

    @Override
    public List<TrainingTag> trainingTags() {
        Map<String, TrainingTag> out = new LinkedHashMap<>();
        for (PrintTemplate t : templates.findByActiveTrueOrderByCategoryAscNameAsc()) {
            String kind = t.getAssetKind();
            if (kind == null || kind.isBlank() || out.containsKey(kind)) continue;
            out.put(kind, new TrainingTag(kind, label(kind), "Product types"));
        }
        return out.values().stream().sorted((a, b) -> a.label().compareToIgnoreCase(b.label())).toList();
    }

    /** {@code BUSINESS_CARD_PREMIUM} → "Business card premium". */
    static String label(String kind) {
        String s = kind.replace('_', ' ').replace('-', ' ').trim().toLowerCase(Locale.ROOT);
        return s.isEmpty() ? kind : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
