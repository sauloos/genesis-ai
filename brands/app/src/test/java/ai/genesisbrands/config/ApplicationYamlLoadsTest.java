package ai.genesisbrands.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Loads every module's main application*.yml with Spring Boot's own YAML loader, which refuses
 * duplicate keys. Two merged branches once each added a {@code genesis.fulfilment:} block and the
 * app crashed at startup in prod while every unit test passed.
 */
class ApplicationYamlLoadsTest {

    @Test
    void everyApplicationYamlLoads() throws IOException {
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.exists(root.resolve("settings.gradle"))) root = root.getParent();
        assertThat(root).as("repo root").isNotNull();
        // Filter on the path inside the repo: a git worktree itself lives under .claude/worktrees/.
        Path repo = root;
        List<Path> files;
        try (Stream<Path> s = Files.walk(root)) {
            files = s.filter(p -> ("/" + repo.relativize(p)).contains("/src/main/resources/"))
                    .filter(p -> {
                        String rel = "/" + repo.relativize(p);
                        return !rel.contains("/build/") && !rel.contains("/.claude/");
                    })
                    .filter(p -> p.getFileName().toString().matches("application.*\\.ya?ml"))
                    .toList();
        }
        assertThat(files).isNotEmpty();
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        for (Path f : files) {
            loader.load(f.toString(), new FileSystemResource(f)); // throws on a duplicate key
        }
    }
}
