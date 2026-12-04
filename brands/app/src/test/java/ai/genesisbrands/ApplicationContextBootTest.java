package ai.genesisbrands;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Starts the whole genesis-brands application context, as the bootJar does. A deploy once crashed
 * on a duplicate bean name while every unit test passed, because nothing started the context:
 * duplicate bean names, missing or ambiguous dependencies, bad conditional wiring and invalid
 * {@code @ConfigurationProperties} all fail here instead of in prod.
 * <p>
 * Offline by design: an in-memory H2 database (the dev default is H2 too), and every external
 * service (Anthropic, OpenAI, Azure Blob, Qdrant, mail) gets a dummy key and an address that
 * refuses connections, so a stray call at startup fails fast instead of reaching a real account.
 */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:boot-brands;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "spring.ai.anthropic.api-key=test",
    "spring.ai.anthropic.base-url=http://127.0.0.1:9",
    "spring.ai.openai.api-key=test",
    "spring.ai.openai.base-url=http://127.0.0.1:9",
    "spring.ai.openai.embedding.base-url=http://127.0.0.1:9",
    "spring.ai.openai.embedding.api-key=test",
    "spring.ai.openai.image.base-url=http://127.0.0.1:9",
    "spring.ai.openai.image.api-key=test",
    "spring.mail.host=",
    "azure.storage.account-name=",
    "azure.storage.account-key=",
    "qdrant.rest.url=http://127.0.0.1:9",
    "qdrant.rest.api-key=",
})
class ApplicationContextBootTest {

    @Autowired
    ApplicationContext context;

    @Test
    void theApplicationContextStarts() {
        assertThat(context.getBeanDefinitionCount()).isPositive();
    }
}
