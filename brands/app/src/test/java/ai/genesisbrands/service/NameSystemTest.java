package ai.genesisbrands.service;

import ai.genesisbrands.agent.copy.CopyAgent;
import ai.genesisbrands.agent.copy.CopyOutput;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class NameSystemTest {

    private static CopyOutput copy(CopyOutput.NameSystem names) {
        return new CopyOutput("e1", "t", "m", "s", "p", null, null, List.of(), List.of(), "r", 1, names);
    }

    @Test
    void parseNamesTidiesDedupesAndKeepsTheRecommendationAmongTheOptions() {
        CopyOutput.NameSystem n = CopyAgent.parseNames(Map.of(
            "descriptors", List.of(
                Map.of("text", "  \"Family  Bakery.\" ", "reason", "plain"),
                "family bakery",
                "Bread & Pastry",
                "This descriptor is far too long to ever sit under a logo",
                "Sourdough Kitchen", "Neighbourhood Bakers", "Fifth Option"),
            "recommended", "bread & pastry",
            "legalName", "null"));
        assertThat(n.descriptors()).extracting(CopyOutput.Descriptor::text)
            .containsExactly("Family Bakery", "Bread & Pastry", "Sourdough Kitchen", "Neighbourhood Bakers");
        assertThat(n.recommended()).isEqualTo("Bread & Pastry");
        assertThat(n.chosen()).isNull();
        assertThat(n.chosenBy()).isEqualTo("recommended");
        assertThat(n.legalName()).isNull();
        assertThat(n.descriptor()).isEqualTo("Bread & Pastry");
    }

    @Test
    void parseNamesFallsBackToTheFirstOptionAndIsNullWithoutOptions() {
        CopyOutput.NameSystem n = CopyAgent.parseNames(Map.of("descriptors", List.of("Coffee Roasters"), "recommended", "Tea"));
        assertThat(n.recommended()).isEqualTo("Coffee Roasters");
        assertThat(CopyAgent.parseNames(Map.of("descriptors", List.of()))).isNull();
        assertThat(CopyAgent.parseNames(null)).isNull();
    }

    @Test
    void aClientChoiceWinsOverTheRecommendation() {
        CopyOutput.NameSystem n = AgentRegenerationService.withClientDescriptor(
            new CopyOutput.NameSystem(List.of(new CopyOutput.Descriptor("A", null)), "A", null, "recommended", "Old Ltd"),
            "Coffee Roasters", "Hearth Coffee Ltd");
        assertThat(n.descriptor()).isEqualTo("Coffee Roasters");
        assertThat(n.chosenBy()).isEqualTo("client");
        assertThat(n.legalName()).isEqualTo("Hearth Coffee Ltd");
        assertThat(AgentRegenerationService.withClientDescriptor(null, "Bakers", null).descriptor()).isEqualTo("Bakers");
    }

    @Test
    void aCopyRegenerationKeepsTheClientsDescriptorButNotARecommendation() {
        CopyOutput.NameSystem chosen = new CopyOutput.NameSystem(List.of(), "A", "Mine", "client", null);
        CopyOutput fresh = copy(new CopyOutput.NameSystem(List.of(new CopyOutput.Descriptor("New", null)), "New", null, "recommended", null));
        CopyOutput kept = AgentRegenerationService.keepClientDescriptor(chosen, fresh);
        assertThat(kept.names().descriptor()).isEqualTo("Mine");
        assertThat(kept.names().descriptors()).extracting(CopyOutput.Descriptor::text).containsExactly("New");

        CopyOutput.NameSystem recommended = new CopyOutput.NameSystem(List.of(), "A", null, "recommended", null);
        assertThat(AgentRegenerationService.keepClientDescriptor(recommended, fresh).names().descriptor()).isEqualTo("New");
        assertThat(AgentRegenerationService.keepClientDescriptor(chosen, copy(null)).names().descriptor()).isEqualTo("Mine");
    }

    @Test
    void consultantToolOnlyAcceptsWordsFitForASign() {
        assertThat(ConsultantBrandNameTools.clean(" 'Coffee Roasters.' ")).isEqualTo("Coffee Roasters");
        assertThat(ConsultantBrandNameTools.clean("1234")).isNull();
        assertThat(ConsultantBrandNameTools.clean("<b>Bold</b>")).isNull();
        assertThat(ConsultantBrandNameTools.clean("x".repeat(41))).isNull();
        assertThat(ConsultantBrandNameTools.clean(null)).isNull();
    }

    @Test
    void namesShownToTheClientPreferTheLegalNameOnTheEngagement() {
        CopyOutput.NameSystem names = new CopyOutput.NameSystem(
            List.of(new CopyOutput.Descriptor("Family Bakery", "warm"), new CopyOutput.Descriptor("Bread Shop", null)),
            "Family Bakery", null, "recommended", "Echoed Ltd");
        EngagementOrchestratorService.DirectionOutput dir = new EngagementOrchestratorService.DirectionOutput(
            "ANCHORED", null, copy(names), null, null, null, null, null, null, null);
        var out = EngagementBrandName.namesOf(dir, " Hearth Bakery Ltd ");
        assertThat(out.descriptor()).isEqualTo("Family Bakery");
        assertThat(out.chosenBy()).isEqualTo("recommended");
        assertThat(out.legalName()).isEqualTo("Hearth Bakery Ltd");
        assertThat(out.options()).extracting(o -> o.recommended()).containsExactly(true, false);
        assertThat(EngagementBrandName.namesOf(dir, null).legalName()).isEqualTo("Echoed Ltd");
    }

    @Test
    void backfillSkipsCopyThatAlreadyHasNames() {
        CopyOutput.NameSystem names = new CopyOutput.NameSystem(List.of(), "Bakery", null, "recommended", null);
        assertThat(NamesBackfillService.skipReason(new EngagementOrchestratorService.DirectionOutput(
            "ANCHORED", null, copy(names), null, null, null, null, null, null, null))).isEqualTo("already has names");
        assertThat(NamesBackfillService.skipReason(new EngagementOrchestratorService.DirectionOutput(
            "ANCHORED", null, copy(null), null, null, null, null, null, null, null))).isEqualTo("no brief");
        assertThat(NamesBackfillService.skipReason(new EngagementOrchestratorService.DirectionOutput(
            "ANCHORED", null, null, null, null, null, null, null, null, null))).isEqualTo("no copy");
    }

    @Test
    void fullNameComesFromTheAgentsOptionOrTheClientsDecidedOne() {
        CopyOutput.NameSystem names = new CopyOutput.NameSystem(List.of(
            new CopyOutput.Descriptor("Coffee Roasters", "plain", "One Way Coffee Roasters"),
            new CopyOutput.Descriptor("Roastery & Bar", "warm", "One Way Coffee Roastery & Bar")),
            "Coffee Roasters", null, null, null);
        assertThat(names.fullName()).isEqualTo("One Way Coffee Roasters");
        assertThat(names.withChosen("roastery & bar", "client").fullName()).isEqualTo("One Way Coffee Roastery & Bar");
        CopyOutput.NameSystem own = AgentRegenerationService.withClientDescriptor(names, "Coffee Bar", "One Way Coffee Bar", null);
        assertThat(own.fullName()).isEqualTo("One Way Coffee Bar");
        assertThat(own.descriptor()).isEqualTo("Coffee Bar");
        CopyOutput kept = AgentRegenerationService.keepClientDescriptor(own,
            new CopyOutput("e", "t", "m", "s", "p", null, null, List.of(), List.of(), "r", 1).withNames(names));
        assertThat(kept.names().fullName()).isEqualTo("One Way Coffee Bar");
    }
}
