package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.platform.print.CoverDimensions;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class BookSpecTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void aSpecWithoutABookIsNotABook() {
        assertThat(BookSpec.of("{\"trim\":{\"w\":85,\"h\":55,\"unit\":\"mm\"}}", mapper)).isNull();
        assertThat(BookSpec.of(null, mapper)).isNull();
        assertThat(BookSpec.of("nope", mapper)).isNull();
    }

    @Test
    void pagesArePaddedToTheMinimumAndTheStep() {
        BookSpec b = BookSpec.of("{\"book\":{\"minPages\":24,\"maxPages\":200,\"pageStep\":4}}", mapper);
        assertThat(b.printedPages(10)).isEqualTo(24);
        assertThat(b.printedPages(25)).isEqualTo(28);
        assertThat(b.printedPages(28)).isEqualTo(28);
        assertThat(b.coverArea()).isEqualTo("cover");
        assertThat(b.insideArea()).isEqualTo("inside");
    }

    @Test
    void theFallbackCoverWrapsBothPanelsAndASpineThatGrowsWithThePages() {
        BookSpec b = BookSpec.of("""
            {"book":{"minPages":24,"maxPages":200,"pageStep":2,"spineBaseMm":4,"spineMmPerPage":0.1,
                     "coverWrapMm":17,"boardOverhangMm":3}}""", mapper);
        CoverDimensions c = b.fallbackCover(210, 280, 40);
        assertThat(c.spineMm()).isCloseTo(8, within(1e-9));
        assertThat(c.panelWidthMm()).isCloseTo(210 + 3 + 17, within(1e-9));
        assertThat(c.widthMm()).isCloseTo(2 * 230 + 8, within(1e-9));
        assertThat(c.heightMm()).isCloseTo(280 + 6 + 34, within(1e-9));
        assertThat(c.wrapMm()).isEqualTo(17);
    }
}
