package ai.genesisbrands.service;

import ai.genesisbrands.agent.config.AgentProperties;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.anthropic.api.AnthropicCacheOptions;
import org.springframework.ai.anthropic.api.AnthropicCacheStrategy;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Service;
import org.springframework.util.MimeTypeUtils;

import java.util.List;

/**
 * Shared single-shot ("CREATE") execution path for every generic core agent that isn't
 * a stateful chat (e.g. Summarizer, RFP Response, Research & Synthesis, Writer). Mirrors
 * {@code CopyAgent}'s model/prompt pattern (one shared {@link ChatClient} bean, per-call
 * {@link AnthropicChatOptions}) but driven entirely by {@link AgentProperties} instead of
 * one bespoke class per agent.
 */
@Service
public class GenericSingleShotAgentService {

    private final ChatClient chatClient;
    private final AgentProperties agentProperties;
    private final AgentRagContextService ragContext;

    public GenericSingleShotAgentService(ChatClient.Builder chatClientBuilder,
                                          AgentProperties agentProperties,
                                          AgentRagContextService ragContext) {
        this.chatClient = chatClientBuilder.build();
        this.agentProperties = agentProperties;
        this.ragContext = ragContext;
    }

    /**
     * @param liveSubjectId null on Playground (no owning client); the caller's own
     *                      resolved subject id on a customer-facing Live request.
     */
    public String generate(String agentId, String input, String liveSubjectId) {
        return generate(agentId, input, liveSubjectId, List.of());
    }

    /**
     * Generates with a stable context block placed in the system message (cached across repeated calls
     * for the same client) and a variable user message (the specific request). The stable context is
     * appended to the agent's own system prompt, so the combined system message is cached by
     * {@code SYSTEM_AND_TOOLS}. Use this when most of the input is the same across a burst of calls
     * (e.g. the product art director sending brand kit + foundation for every product in a kit).
     */
    public String generateWithStableContext(String agentId, String stableContext, String variableContent,
                                            String liveSubjectId) {
        return generateWithStableContext(agentId, stableContext, variableContent, liveSubjectId, List.of());
    }

    public String generateWithStableContext(String agentId, String stableContext, String variableContent,
                                            String liveSubjectId, List<byte[]> pngs) {
        AgentProperties.AgentConfig config = agentProperties.get(agentId);
        String systemPrompt = agentProperties.systemPrompt(agentId);
        String combined = stableContext == null || stableContext.isBlank()
            ? systemPrompt
            : systemPrompt + "\n\n---\n\n" + stableContext;

        return chatClient.prompt()
            .system(combined)
            .user(u -> {
                u.text(variableContent);
                if (pngs != null) {
                    for (byte[] png : pngs) {
                        if (png != null && png.length > 0) u.media(MimeTypeUtils.IMAGE_PNG, new ByteArrayResource(png));
                    }
                }
            })
            .options(AnthropicChatOptions.builder()
                .model(config.getModel())
                .maxTokens(config.getMaxTokens())
                .cacheOptions(AnthropicCacheOptions.builder().strategy(AnthropicCacheStrategy.SYSTEM_AND_TOOLS).build())
                .build())
            .call()
            .content();
    }

    /**
     * The same call with PNG images attached to the user message, for agents that judge what was
     * rendered (a proof, a mockup) rather than only its text.
     */
    public String generate(String agentId, String input, String liveSubjectId, List<byte[]> pngs) {
        AgentProperties.AgentConfig config = agentProperties.get(agentId);
        String systemPrompt = agentProperties.systemPrompt(agentId);

        String context = agentProperties.get(agentId).getRag().isEnabled()
            ? ragContext.buildContext(input, liveSubjectId)
            : "";

        String userPrompt = context.isBlank()
            ? input
            : context + "\n\n# Request\n\n" + input;

        return chatClient.prompt()
            .system(systemPrompt)
            .user(u -> {
                u.text(userPrompt);
                if (pngs != null) {
                    for (byte[] png : pngs) {
                        if (png != null && png.length > 0) u.media(MimeTypeUtils.IMAGE_PNG, new ByteArrayResource(png));
                    }
                }
            })
            .options(AnthropicChatOptions.builder()
                .model(config.getModel())
                .maxTokens(config.getMaxTokens())
                .cacheOptions(AnthropicCacheOptions.builder().strategy(AnthropicCacheStrategy.SYSTEM_AND_TOOLS).build())
                .build())
            .call()
            .content();
    }
}
