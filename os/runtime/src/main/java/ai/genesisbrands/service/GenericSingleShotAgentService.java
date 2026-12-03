package ai.genesisbrands.service;

import ai.genesisbrands.agent.config.AgentProperties;
import org.springframework.ai.anthropic.AnthropicChatOptions;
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
                .build())
            .call()
            .content();
    }
}
