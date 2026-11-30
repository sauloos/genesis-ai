package ai.genesisbrands.fulfilment.photos;

import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class MockupColoursTest {

    private static final String SCHEMA = """
        {"colours":[{"key":"navy","label":"Navy","hex":"#1D2A44"},
                    {"key":"heather-grey","label":"Heather Grey"},
                    {"key":"mystery","label":"Mystery"},
                    {"key":"red","label":"Red","hex":"c8102e"}]}""";

    @Test
    void sold_colours_with_a_swatch_and_only_those_a_partner_makes() {
        var all = MockupColours.of(SCHEMA, Optional.empty());
        assertThat(all).extracting(MockupColours.Swatch::key).containsExactly("navy", "heather-grey", "red");
        assertThat(all.get(0).hex()).isEqualTo("#1d2a44");
        assertThat(all.get(1).hex()).isEqualTo("#a7a9ab");
        assertThat(all.get(2).hex()).isEqualTo("#c8102e");

        var offered = MockupColours.of(SCHEMA, Optional.of(Set.of("red", "mystery")));
        assertThat(offered).extracting(MockupColours.Swatch::key).containsExactly("red");
    }

    @Test
    void find_only_matches_a_listed_key() {
        var all = MockupColours.of(SCHEMA, Optional.empty());
        assertThat(MockupColours.find(all, "navy")).isPresent();
        assertThat(MockupColours.find(all, "#ff00ff")).isEmpty();
        assertThat(MockupColours.find(all, null)).isEmpty();
        assertThat(MockupColours.of(null, Optional.empty())).isEmpty();
        assertThat(MockupColours.of("not json", Optional.empty())).isEmpty();
    }

    @Test
    void hex_parsing() {
        assertThat(ProductPhotoService.parseHex("#1d2a44").getRGB() & 0xffffff).isEqualTo(0x1d2a44);
        assertThat(ProductPhotoService.parseHex("1D2A44")).isNotNull();
        assertThat(ProductPhotoService.parseHex("navy")).isNull();
        assertThat(ProductPhotoService.parseHex("#12345")).isNull();
    }
}
