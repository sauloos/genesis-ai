package ai.genesisbrands.service;

import ai.genesisbrands.model.AgentCatalogConfig;
import ai.genesisbrands.platform.CoreAgent;
import ai.genesisbrands.platform.OutputMode;
import ai.genesisbrands.repository.AgentCatalogConfigRepository;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentCatalogServiceCustomerToolsTest {

    private final AgentCatalogConfigRepository repo = mock(AgentCatalogConfigRepository.class);
    private final AgentCatalogService service = new AgentCatalogService(List.of(agent("logo"), agent("stationery")), repo);

    @Test
    void liveViewDefaultOnPassesWithNoConfigRow() {
        when(repo.findById("logo")).thenReturn(Optional.empty());
        assertThat(service.isAvailableForCustomerTools("logo")).isTrue();
        assertThatCode(() -> service.requireAvailableForCustomerTools("logo")).doesNotThrowAnyException();
    }

    @Test
    void consultantFlagAlonePassesWhileLiveViewIsOff() {
        when(repo.findById("stationery")).thenReturn(Optional.of(config("stationery", false, true)));
        assertThat(service.isAvailableForLiveView("stationery")).isFalse();
        assertThat(service.isAvailableForCustomerTools("stationery")).isTrue();
    }

    @Test
    void bothFlagsOffIsRefusedWith404() {
        when(repo.findById("stationery")).thenReturn(Optional.of(config("stationery", false, false)));
        assertThat(service.isAvailableForCustomerTools("stationery")).isFalse();
        assertThatThrownBy(() -> service.requireAvailableForCustomerTools("stationery"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("404");
    }

    @Test
    void unknownAgentIsNeverReachable() {
        assertThat(service.isAvailableForCustomerTools("nope")).isFalse();
        assertThat(service.isAvailableForCustomerTools(null)).isFalse();
    }

    @Test
    void catalogEntryCarriesTheNewDeclarations() {
        when(repo.findById("logo")).thenReturn(Optional.empty());
        AgentCatalogService.AgentCatalogEntry entry = service.listCatalog().get(0);
        assertThat(entry.outputMode()).isEqualTo(OutputMode.SLOT);
        assertThat(entry.producesAssetKinds()).isEmpty();
        assertThat(entry.availableForConsultant()).isFalse();
    }

    @Test
    void updateConfigSetsTheConsultantFlag() {
        when(repo.findById("stationery")).thenReturn(Optional.empty());
        AgentCatalogConfig[] saved = new AgentCatalogConfig[1];
        when(repo.save(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> saved[0] = inv.getArgument(0));
        service.updateConfig("stationery",
            new AgentCatalogService.UpdateAgentConfigRequest(false, null, null, null, null, true, null, null));
        assertThat(saved[0].isAvailableForConsultant()).isTrue();
        assertThat(saved[0].isAvailableForLiveView()).isFalse();
    }

    @Test
    void agentDeclaredDefaultsApplyWithNoConfigRow() {
        AgentCatalogService svc = new AgentCatalogService(List.of(assetAgent("signage")), repo);
        when(repo.findById("signage")).thenReturn(Optional.empty());
        assertThat(svc.isAvailableForLiveView("signage")).isFalse();
        assertThat(svc.isAvailableForCustomerTools("signage")).isTrue();
        AgentCatalogService.AgentCatalogEntry entry = svc.listCatalog().get(0);
        assertThat(entry.availableForLiveView()).isFalse();
        assertThat(entry.availableForPlayground()).isTrue();
        assertThat(entry.availableForConsultant()).isTrue();
    }

    @Test
    void firstSavedRowStartsFromTheAgentsDefaults() {
        AgentCatalogService svc = new AgentCatalogService(List.of(assetAgent("signage")), repo);
        when(repo.findById("signage")).thenReturn(Optional.empty());
        AgentCatalogConfig[] saved = new AgentCatalogConfig[1];
        when(repo.save(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> saved[0] = inv.getArgument(0));
        svc.updateConfig("signage", new AgentCatalogService.UpdateAgentConfigRequest(null, false, null, null, null, null, null, null));
        assertThat(saved[0].isAvailableForLiveView()).isFalse();
        assertThat(saved[0].isAvailableForConsultant()).isTrue();
        assertThat(saved[0].isAvailableForPlayground()).isFalse();
    }

    private static CoreAgent assetAgent(String id) {
        return new CoreAgent() {
            public String agentId() { return id; }
            public String displayName() { return id; }
            public String description() { return id; }
            public String testEndpoint() { return "/x"; }
            public boolean defaultAvailableForLiveView() { return false; }
            public boolean defaultAvailableForConsultant() { return true; }
        };
    }

    private static AgentCatalogConfig config(String id, boolean live, boolean consultant) {
        AgentCatalogConfig c = new AgentCatalogConfig();
        c.setAgentId(id);
        c.setAvailableForLiveView(live);
        c.setAvailableForConsultant(consultant);
        return c;
    }

    private static CoreAgent agent(String id) {
        return new CoreAgent() {
            public String agentId() { return id; }
            public String displayName() { return id; }
            public String description() { return id; }
            public String testEndpoint() { return "/x"; }
        };
    }
}
