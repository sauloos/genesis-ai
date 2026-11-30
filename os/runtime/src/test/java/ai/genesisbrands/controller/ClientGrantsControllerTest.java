package ai.genesisbrands.controller;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ClientGrantsControllerTest {

    @Test
    void noProviderIsAnEmptyList() {
        assertThat(ClientGrantsController.view(null, "c1").get("keys")).isEqualTo(Set.of());
    }

    @Test
    void ownedKeysAreSortedForTheClient() {
        var v = ClientGrantsController.view(id -> "c1".equals(id) ? Set.of("package.medium", "package.basic") : Set.of(), "c1");
        assertThat(v.get("keys").toString()).isEqualTo("[package.basic, package.medium]");
    }
}
