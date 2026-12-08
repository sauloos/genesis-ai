package ai.genesisbrands.agent.logo;

import ai.genesisbrands.agent.config.AgentProperties;
import ai.genesisbrands.service.BlobStorageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.anthropic.api.AnthropicCacheOptions;
import org.springframework.ai.anthropic.api.AnthropicCacheStrategy;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Service;
import org.springframework.util.MimeTypeUtils;

import java.util.Locale;

/**
 * Says what a stored logo is made of, for logos drawn before {@link LogoOutput#form()} was
 * recorded: one vision call per logo, with the selector's model. Used only by the logo family
 * backfill; new logos record their form when they are made.
 */
@Service
public class LogoFormClassifier {

    private static final Logger log = LoggerFactory.getLogger(LogoFormClassifier.class);
    private static final String CONFIG_KEY = "logo-selector";
    private static final String ASSET_URL_PREFIX = "/api/assets/";

    static final String SYSTEM = """
        You classify one logo image. Answer with exactly one word:
        WORDMARK when the logo is the brand name set as type, with any device living inside or attached \
        to the letters and no separate picture;
        COMBINATION when a distinct symbol or picture sits beside, above or around the name;
        SYMBOL when there is a picture or mark and no readable name.""";

    private final ChatClient chatClient;
    private final AgentProperties agentProperties;
    private final BlobStorageService blobStorageService;

    public LogoFormClassifier(ChatClient.Builder chatClientBuilder, AgentProperties agentProperties,
                              BlobStorageService blobStorageService) {
        this.chatClient = chatClientBuilder.build();
        this.agentProperties = agentProperties;
        this.blobStorageService = blobStorageService;
    }

    /** WORDMARK, COMBINATION or SYMBOL, or null when the image cannot be read or the answer is unclear. */
    public String classify(LogoOutput logo) {
        if (logo == null || !logo.isImage() || logo.imageUrl() == null) return null;
        try {
            String url = logo.imageUrl();
            byte[] png = blobStorageService.download(url.startsWith(ASSET_URL_PREFIX) ? url.substring(ASSET_URL_PREFIX.length()) : url);
            AgentProperties.AgentConfig config = agentProperties.get(CONFIG_KEY);
            String raw = chatClient.prompt()
                .system(SYSTEM)
                .user(u -> {
                    u.text("What is this logo made of?");
                    u.media(MimeTypeUtils.IMAGE_PNG, new ByteArrayResource(png));
                })
                .options(AnthropicChatOptions.builder().model(config.getModel()).maxTokens(20).cacheOptions(AnthropicCacheOptions.builder().strategy(AnthropicCacheStrategy.SYSTEM_AND_TOOLS).build()).build())
                .call()
                .content();
            return parse(raw);
        } catch (Exception e) {
            log.warn("Logo form check failed for {} (left unknown): {}", logo.imageUrl(), e.getMessage());
            return null;
        }
    }

    static String parse(String raw) {
        if (raw == null) return null;
        String a = raw.toUpperCase(Locale.ROOT);
        if (a.contains(LogoOutput.WORDMARK)) return LogoOutput.WORDMARK;
        if (a.contains(LogoOutput.COMBINATION)) return LogoOutput.COMBINATION;
        if (a.contains(LogoOutput.SYMBOL)) return LogoOutput.SYMBOL;
        return null;
    }
}
