package ai.genesisbrands.service;

import ai.genesisbrands.model.QuestionnaireAnswer;
import ai.genesisbrands.model.QuestionnaireQuestion;
import ai.genesisbrands.repository.QuestionnaireRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The lines a client reads while they wait: their own answers said back. Resolved once, when the
 * engagement is created, from each questionnaire part's {@code reflect} template (the same
 * template the questionnaire widget fills on screen) and stored on the engagement. Only the
 * client's own answers are ever substituted; no model call, and never any Playbook text.
 */
@Component
public class EngagementReadBack {

    private static final Pattern SLOT = Pattern.compile("\\{([^{}]+)\\}");
    static final int MAX_LINES = 12;
    static final int MAX_LENGTH = 400;

    private final QuestionnaireRepository questionnaires;
    private final ObjectMapper mapper;

    public EngagementReadBack(QuestionnaireRepository questionnaires, ObjectMapper mapper) {
        this.questionnaires = questionnaires;
        this.mapper = mapper;
    }

    /** The resolved lines as a JSON array, or null when there are none (or anything goes wrong). */
    public String resolveJson(List<QuestionnaireQuestion> questions, List<QuestionnaireAnswer> answers) {
        try {
            if (questions == null || questions.isEmpty()) return null;
            String questionnaireId = questions.get(0).getQuestionnaireId();
            if (questionnaireId == null) return null;
            String sections = questionnaires.findById(questionnaireId)
                .map(q -> q.getSectionsJson()).orElse(null);
            List<String> lines = resolve(sections, QuestionnaireSignals.collect(questions, answers), mapper);
            return lines.isEmpty() ? null : mapper.writeValueAsString(lines);
        } catch (Exception e) {
            return null; // read-back is a courtesy; it must never stop an engagement being created
        }
    }

    /**
     * Fills each section's {@code reflect} template from the signals. A template is used only when
     * every {signal} in it has an answer, exactly as the widget does; otherwise it is skipped.
     */
    static List<String> resolve(String sectionsJson, Map<String, Object> signals, ObjectMapper mapper) {
        List<String> lines = new ArrayList<>();
        if (sectionsJson == null || sectionsJson.isBlank()) return lines;
        JsonNode root;
        try {
            root = mapper.readTree(sectionsJson);
        } catch (Exception e) {
            return lines;
        }
        if (root == null || !root.isArray()) return lines;
        for (JsonNode section : root) {
            String template = section.path("reflect").asText("");
            if (template.isBlank()) continue;
            String line = fill(template, signals);
            if (line != null && !line.isBlank()) {
                lines.add(line.length() > MAX_LENGTH ? line.substring(0, MAX_LENGTH - 1).trim() + "…" : line.trim());
            }
            if (lines.size() >= MAX_LINES) break;
        }
        return lines;
    }

    /** The template with every slot filled, or null when any slot has no answer. */
    static String fill(String template, Map<String, Object> signals) {
        Matcher m = SLOT.matcher(template);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            Object value = signals.get(m.group(1).trim());
            String text = text(value);
            if (text == null) return null;
            m.appendReplacement(out, Matcher.quoteReplacement(text));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String text(Object value) {
        if (value == null) return null;
        if (value instanceof Collection<?> c) {
            List<String> parts = c.stream().map(String::valueOf).filter(s -> !s.isBlank()).toList();
            if (parts.isEmpty()) return null;
            if (parts.size() == 1) return parts.get(0);
            return String.join(", ", parts.subList(0, parts.size() - 1)) + " and " + parts.get(parts.size() - 1);
        }
        if (value instanceof Map<?, ?>) return null; // structured answers have no sentence form
        String s = String.valueOf(value);
        return s.isBlank() ? null : s;
    }
}
