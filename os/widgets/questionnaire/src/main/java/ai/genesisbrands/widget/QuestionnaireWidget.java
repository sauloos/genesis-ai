package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Embeds an existing Questionnaire's full question set inside a single PageFlow page —
 * the visitor steps through all of its questions internally via /api/questionnaires/**,
 * with no page-to-page transition until they submit. Unlike QuestionWidget (one field,
 * one page), this reuses the mature Questionnaire question-type system unchanged.
 */
@Component
public class QuestionnaireWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "questionnaire";
    }

    @Override
    public String displayName() {
        return "Questionnaire";
    }

    @Override
    public String description() {
        return "Embeds an existing questionnaire's full question set, stepped through in place.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("questionnaireId", "Questionnaire", OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("intro",
                "Start screen: false to begin at once, or JSON {title, lede, eyebrow, bullets[], begin, resumeTitle}",
                OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("reviewBeforeSubmit", "Show a review screen before the final submit",
                OptionType.BOOLEAN, List.of(), "false"),
            new WidgetConfigOption("readBack",
                "Say the client's own answers back after each part (false to turn off)",
                OptionType.BOOLEAN, List.of(), "true"),
            new WidgetConfigOption("help", "Show a \"Need a hand?\" help drawer on each question (false to hide)",
                OptionType.BOOLEAN, List.of(), "true"),
            new WidgetConfigOption("finished",
                "Finished screen: false to move on at once, or JSON {title, lede, nextTitle, next[], button}",
                OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("railEyebrow", "Small label above the parts panel title (wide screens), e.g. Brand discovery",
                OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("railTitle", "Parts panel title (wide screens); the questionnaire's title when empty",
                OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("railLogo", "Show the theme's logo at the top of the parts panel (above the progress bar on phones)",
                OptionType.BOOLEAN, List.of(), "false"),
            new WidgetConfigOption("railLogoAlt", "Text a screen reader says for the logo, e.g. the business name",
                OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("railNoteTitle", "Small heading of a note at the foot of the parts panel, e.g. What happens next",
                OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("railNote", "Note at the foot of the parts panel (wide screens), e.g. what the answers lead to",
                OptionType.STRING, List.of(), "")
        );
    }
}
