package ai.genesisbrands.agent.copy;

import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import ai.genesisbrands.agent.config.AgentProperties;
import ai.genesisbrands.agent.core.AgentRevision;
import ai.genesisbrands.agent.core.DirectionBrief;
import ai.genesisbrands.service.RetrievalService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.anthropic.api.AnthropicCacheOptions;
import org.springframework.ai.anthropic.api.AnthropicCacheStrategy;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

@Service
public class CopyAgent {

    private static final Logger log = LoggerFactory.getLogger(CopyAgent.class);
    private static final String AGENT_ID = "copy";

    private final ChatClient chatClient;
    private final AgentProperties agentProperties;
    private final ObjectMapper objectMapper;
    private final RetrievalService retrievalService;

    public CopyAgent(ChatClient.Builder chatClientBuilder,
                     AgentProperties agentProperties,
                     ObjectMapper objectMapper,
                     RetrievalService retrievalService) {
        this.chatClient = chatClientBuilder.build();
        this.agentProperties = agentProperties;
        this.objectMapper = objectMapper;
        this.retrievalService = retrievalService;
    }

    // ── Public interface (defines the SpecialistAgent contract) ───────────────

    public CopyOutput execute(DirectionBrief brief) {
        return run(brief, null, null, 1);
    }

    public CopyOutput executeWithRevision(DirectionBrief brief, CopyOutput previous, AgentRevision revision) {
        return run(brief, previous, revision, previous.iteration() + 1);
    }

    /**
     * Only the names (descriptor options and a recommendation) for copy made before names existed.
     * Same system prompt as a full run, so an admin's prompt override applies; the rest of the copy
     * is given as context and left as it is. Null when the model gives no usable descriptor.
     */
    @SuppressWarnings("unchecked")
    public CopyOutput.NameSystem suggestNames(DirectionBrief brief, CopyOutput existing) {
        AgentProperties.AgentConfig config = agentProperties.get(AGENT_ID);
        StringBuilder sb = new StringBuilder(assemblePrompt(brief, List.of(), null, null));
        if (existing != null) {
            sb.append("## Copy already written for this brand (keep to its voice)\n")
              .append("Tagline: ").append(existing.tagline()).append("\n")
              .append("Elevator pitch: ").append(existing.elevatorPitch()).append("\n\n");
        }
        sb.append("## Task\nThis brand's copy is already done. Write ONLY the names part: return a raw JSON object")
          .append(" {\"names\": {...}} with the names schema and rules from your instructions, and nothing else.\n");
        for (int attempt = 1; attempt <= 2; attempt++) {
            String raw = chatClient.prompt()
                .system(agentProperties.systemPrompt(AGENT_ID))
                .user(sb.toString())
                .options(AnthropicChatOptions.builder().model(config.getModel()).maxTokens(1500).cacheOptions(AnthropicCacheOptions.builder().strategy(AnthropicCacheStrategy.SYSTEM_AND_TOOLS).build()).build())
                .call()
                .content();
            try {
                String json = raw.strip();
                if (json.startsWith("```")) json = json.replaceAll("^```[a-z]*\\n?", "").replaceAll("```$", "").strip();
                Map<String, Object> map = objectMapper.reader().with(JsonReadFeature.ALLOW_TRAILING_COMMA).readValue(json, Map.class);
                CopyOutput.NameSystem names = parseNames(map.containsKey("names") ? map.get("names") : map);
                if (names != null) return names.withChosen(null, "suggested");
            } catch (Exception e) {
                log.warn("CopyAgent names parse failed on attempt {}/2: {}", attempt, e.getMessage());
            }
        }
        return null;
    }

    // ── Runtime extraction seam: assemblePrompt moves to AgentRuntime ─────────

    private CopyOutput run(DirectionBrief brief, CopyOutput previous, AgentRevision revision, int iteration) {
        AgentProperties.AgentConfig config = agentProperties.get(AGENT_ID);

        List<String> precedent = config.getRag().isEnabled()
            ? retrievePrecedent(brief, config.getRag().getTopK())
            : List.of();

        String userPrompt = assemblePrompt(brief, precedent, previous, revision);

        // Claude occasionally emits structurally malformed JSON (a dropped comma,
        // stray character) — retry once before failing the request, since a
        // second sample is very likely well-formed.
        IllegalStateException lastFailure = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            String raw = chatClient.prompt()
                .system(agentProperties.systemPrompt(AGENT_ID))
                .user(userPrompt)
                .options(AnthropicChatOptions.builder()
                    .model(config.getModel())
                    .maxTokens(config.getMaxTokens())
                    .cacheOptions(AnthropicCacheOptions.builder().strategy(AnthropicCacheStrategy.SYSTEM_AND_TOOLS).build())
                    .build())
                .call()
                .content();
            try {
                return parse(raw, brief.engagementId(), iteration);
            } catch (IllegalStateException e) {
                lastFailure = e;
                log.warn("CopyAgent output parse failed on attempt {}/2: {}", attempt, e.getMessage());
            }
        }
        throw lastFailure;
    }

    private List<String> retrievePrecedent(DirectionBrief brief, int topK) {
        DirectionBrief.BrandContext b = brief.brand();
        String query = String.join(" ", b.name(), b.industry(), b.coreOffer(), b.tone());
        return retrievalService.retrieveForAgent(query, AGENT_ID, topK);
    }

    private String assemblePrompt(DirectionBrief brief, List<String> precedent,
                                   CopyOutput previous, AgentRevision revision) {
        StringBuilder sb = new StringBuilder();

        sb.append("## Creative Direction: ").append(brief.direction().name()).append("\n\n");

        DirectionBrief.BrandContext b = brief.brand();
        sb.append("## Brand Context\n");
        sb.append("Name: ").append(b.name()).append("\n");
        sb.append("Industry: ").append(b.industry()).append("\n");
        sb.append("Target audience: ").append(b.targetAudience()).append("\n");
        sb.append("Core offer: ").append(b.coreOffer()).append("\n");
        sb.append("Differentiator: ").append(b.differentiator()).append("\n");
        sb.append("Personality: ").append(String.join(", ", b.personality())).append("\n");
        sb.append("Tone: ").append(b.tone()).append("\n\n");

        if (!brief.trainingInstructions().isEmpty()) {
            sb.append("## Specific Instructions\n");
            brief.trainingInstructions().forEach(i -> sb.append("- ").append(i).append("\n"));
            sb.append("\n");
        }

        if (!precedent.isEmpty()) {
            sb.append("## Precedent — Similar Brand Copy\n");
            sb.append("Use these as stylistic reference only — not to copy:\n\n");
            for (int i = 0; i < precedent.size(); i++) {
                sb.append("Example ").append(i + 1).append(":\n").append(precedent.get(i)).append("\n\n");
            }
        }

        if (brief.additionalContext() != null && !brief.additionalContext().isBlank()) {
            sb.append("## Additional Context\n").append(brief.additionalContext()).append("\n\n");
        }

        if (previous != null && revision != null) {
            sb.append("## Revision Request\n");
            sb.append("Creative Director feedback: ").append(revision.feedback()).append("\n");
            if (!revision.specificIssues().isEmpty()) {
                sb.append("Issues to address:\n");
                revision.specificIssues().forEach(i -> sb.append("- ").append(i).append("\n"));
            }
            if (!revision.fieldsToRevise().isEmpty()) {
                sb.append("Fields to revise: ").append(String.join(", ", revision.fieldsToRevise())).append("\n");
            }
            sb.append("\nPrevious output for reference:\n");
            sb.append("Tagline: ").append(previous.tagline()).append("\n");
            sb.append("Mission: ").append(previous.missionStatement()).append("\n\n");
        }

        return sb.toString();
    }

    /**
     * The descriptor options, tidied: trimmed, de-duplicated (ignoring case), at most four, each
     * short enough to sit under a logo. The recommendation must be one of them, else the first.
     * Null when the model gave none, so older copy and failed fields read the same.
     */
    @SuppressWarnings("unchecked")
    public static CopyOutput.NameSystem parseNames(Object raw) {
        if (!(raw instanceof Map<?, ?> m)) return null;
        Map<String, Object> names = (Map<String, Object>) m;
        List<CopyOutput.Descriptor> out = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        if (names.get("descriptors") instanceof List<?> list) {
            for (Object o : list) {
                String text = null;
                String reason = null;
                String fullName = null;
                if (o instanceof Map<?, ?> d) {
                    text = d.get("text") == null ? null : d.get("text").toString();
                    reason = d.get("reason") == null ? null : d.get("reason").toString().strip();
                    fullName = tidyFullName(d.get("fullName") == null ? null : d.get("fullName").toString());
                } else if (o != null) {
                    text = o.toString();
                }
                text = tidyDescriptor(text);
                if (text == null || !seen.add(text.toLowerCase(java.util.Locale.ROOT))) continue;
                out.add(new CopyOutput.Descriptor(text, reason == null || reason.isBlank() ? null : reason, fullName));
                if (out.size() == 4) break;
            }
        }
        if (out.isEmpty()) return null;
        String rec = tidyDescriptor(names.get("recommended") == null ? null : names.get("recommended").toString());
        String recommended = out.stream().map(CopyOutput.Descriptor::text)
            .filter(t -> t.equalsIgnoreCase(rec == null ? "" : rec)).findFirst().orElse(out.get(0).text());
        Object legalRaw = names.get("legalName");
        String legal = legalRaw == null ? null : legalRaw.toString().strip();
        if (legal != null && (legal.isEmpty() || "null".equalsIgnoreCase(legal))) legal = null;
        return new CopyOutput.NameSystem(List.copyOf(out), recommended, null, "recommended", legal);
    }

    /** A full name fit for running text: one line, no surrounding quotes or full stop, at most 80 characters; else null. */
    public static String tidyFullName(String text) {
        if (text == null) return null;
        String t = text.replaceAll("\\s+", " ").strip().replaceAll("^[\"'“‘]+|[\"'”’.]+$", "").strip();
        return t.isEmpty() || "null".equalsIgnoreCase(t) || t.length() > 80 ? null : t;
    }

    /**
     * How the brand name and a descriptor the client wrote themselves read as one name in running
     * text, decided by the Copy model under the same rule it follows for its own options. One short
     * call; null when it gives nothing usable, and callers then fall back to {@code BrandNames.fullName}.
     */
    public String fullName(String brandName, String descriptor) {
        if (brandName == null || brandName.isBlank() || descriptor == null || descriptor.isBlank()) return null;
        try {
            AgentProperties.AgentConfig config = agentProperties.get(AGENT_ID);
            String raw = chatClient.prompt()
                .system(agentProperties.systemPrompt(AGENT_ID))
                .user("## Task\nThe brand is \"" + brandName.strip() + "\" and the client chose the descriptor \""
                    + descriptor.strip() + "\" (it sits under the name as written). Apply your rule for the full "
                    + "name and write ONLY that name as plain text on one line: no JSON, no quotes, nothing else.")
                .options(AnthropicChatOptions.builder().model(config.getModel()).maxTokens(60).cacheOptions(AnthropicCacheOptions.builder().strategy(AnthropicCacheStrategy.SYSTEM_AND_TOOLS).build()).build())
                .call()
                .content();
            String t = tidyFullName(raw == null ? null : raw.lines().findFirst().orElse(null));
            return t != null && t.toLowerCase(java.util.Locale.ROOT).contains(brandName.strip().toLowerCase(java.util.Locale.ROOT)) ? t : null;
        } catch (Exception e) {
            log.warn("CopyAgent full name failed for {}: {}", brandName, e.getMessage());
            return null;
        }
    }

    /** A descriptor fit for a sign: one line, no surrounding quotes or full stop, at most 40 characters. */
    public static String tidyDescriptor(String text) {
        if (text == null) return null;
        String t = text.replaceAll("\\s+", " ").strip();
        t = t.replaceAll("^[\"'“‘]+|[\"'”’.]+$", "").strip();
        if (t.isEmpty() || "null".equalsIgnoreCase(t) || t.length() > CopyOutput.NameSystem.MAX_DESCRIPTOR) return null;
        return t;
    }

    // ── Runtime extraction seam: parse moves to AgentRuntime ─

    @SuppressWarnings("unchecked")
    private CopyOutput parse(String raw, String engagementId, int iteration) {
        try {
            String json = raw.strip();
            if (json.startsWith("```")) {
                json = json.replaceAll("^```[a-z]*\\n?", "").replaceAll("```$", "").strip();
            }
            // Claude occasionally emits raw newlines inside multi-paragraph string
            // values (e.g. brandStory) instead of escaping them as \n — tolerate that
            // rather than failing the whole parse.
            Map<String, Object> map = objectMapper.reader()
                .with(JsonReadFeature.ALLOW_UNESCAPED_CONTROL_CHARS)
                .with(JsonReadFeature.ALLOW_TRAILING_COMMA)
                .readValue(json, Map.class);

            Map<String, Object> tgMap = (Map<String, Object>) map.get("toneGuide");
            List<String> principles = (List<String>) tgMap.get("principles");
            List<Map<String, String>> exMaps = (List<Map<String, String>>) tgMap.get("examples");
            List<CopyOutput.ToneExample> examples = exMaps.stream()
                .map(e -> new CopyOutput.ToneExample(e.get("principle"), e.get("doThis"), e.get("notThis")))
                .collect(Collectors.toList());

            Map<String, String> vMap = (Map<String, String>) map.getOrDefault("vision", Map.of());
            CopyOutput.VisionPillars vision = new CopyOutput.VisionPillars(
                vMap.get("growth"), vMap.get("environment"), vMap.get("philanthropy"),
                vMap.get("fame"), vMap.get("productivity"), vMap.get("location"));

            List<Map<String, String>> valMaps = (List<Map<String, String>>) map.getOrDefault("values", List.of());
            List<CopyOutput.BrandValue> values = valMaps.stream()
                .map(v -> new CopyOutput.BrandValue(
                    v.get("name"),
                    v.get("description"),
                    parseIconCategory(v.get("iconCategory"))))
                .collect(Collectors.toList());

            List<Map<String, String>> vocabMaps = (List<Map<String, String>>) map.getOrDefault("vocabulary", List.of());
            List<CopyOutput.VocabularyEntry> vocabulary = vocabMaps.stream()
                .map(v -> new CopyOutput.VocabularyEntry(v.get("word"), v.get("meaning")))
                .collect(Collectors.toList());

            return new CopyOutput(
                engagementId,
                (String) map.get("tagline"),
                (String) map.get("missionStatement"),
                (String) map.get("brandStory"),
                (String) map.get("elevatorPitch"),
                new CopyOutput.ToneGuide(principles, examples),
                vision,
                values,
                vocabulary,
                (String) map.get("reasoning"),
                iteration,
                parseNames(map.get("names"))
            );
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse CopyAgent output: " + e.getMessage() + "\nRaw: " + raw, e);
        }
    }

    private CopyOutput.IconCategory parseIconCategory(String raw) {
        if (raw == null) return CopyOutput.IconCategory.ACHIEVEMENT;
        try { return CopyOutput.IconCategory.valueOf(raw.trim().toUpperCase()); }
        catch (IllegalArgumentException ignored) { return CopyOutput.IconCategory.ACHIEVEMENT; }
    }
}
