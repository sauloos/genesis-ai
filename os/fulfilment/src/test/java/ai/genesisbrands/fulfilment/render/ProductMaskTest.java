package ai.genesisbrands.fulfilment.render;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class ProductMaskTest {

    /** A light-grey backdrop with a white "shirt": a rectangle shaded from light to darker, with a dark logo-sized patch. */
    private static BufferedImage studioShot() {
        BufferedImage img = new BufferedImage(200, 160, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(0x9aa0a8));
        g.fillRect(0, 0, 200, 160);
        for (int x = 50; x < 150; x++) {
            int v = 245 - (x - 50) / 4; // a gentle fold: 245 → 221
            g.setColor(new Color(v, v, v));
            g.drawLine(x, 30, x, 130);
        }
        g.setColor(new Color(0x202020));
        g.fillRect(90, 70, 12, 12); // a printed logo: a hole the region cannot grow into
        g.dispose();
        return img;
    }

    private static int at(BufferedImage mask, int x, int y) {
        return mask.getRaster().getSample(x, y, 0);
    }

    @Test
    void clickingTheProductSelectsItAndFillsHolesButNotTheBackdrop() {
        BufferedImage mask = ProductMask.fromPoint(studioShot(), 60, 40, 12);
        assertThat(at(mask, 60, 40)).isEqualTo(255);
        assertThat(at(mask, 140, 120)).isEqualTo(255);   // across the fold
        assertThat(at(mask, 95, 75)).isEqualTo(255);     // the logo is inside the product: filled
        assertThat(at(mask, 10, 10)).isZero();           // backdrop
        assertThat(at(mask, 180, 150)).isZero();
        assertThat(ProductMask.coverage(mask)).isBetween(0.28, 0.36);
    }

    @Test
    void aPointOutsideThePhotoIsRefused() {
        assertThatThrownBy(() -> ProductMask.fromPoint(studioShot(), 500, 5, 10))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theMarkedCopyGivesTheProductEvenWhenRedrawnSlightlyBigger() {
        BufferedImage photo = studioShot();
        // The model's copy is a different size and the magenta has a little shading and noise.
        BufferedImage marked = new BufferedImage(400, 320, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = marked.createGraphics();
        g.setColor(new Color(0x9aa0a8));
        g.fillRect(0, 0, 400, 320);
        g.setColor(new Color(0xf010e8));
        g.fillRect(100, 60, 200, 200);
        g.setColor(new Color(0xd020d0));
        g.fillRect(200, 60, 100, 200);
        g.setColor(new Color(0xf010e8));
        g.fillRect(20, 20, 3, 3); // a speck elsewhere: dropped
        g.dispose();
        BufferedImage mask = ProductMask.fromMarkedCopy(photo, marked);
        assertThat(mask.getWidth()).isEqualTo(200);
        assertThat(at(mask, 100, 80)).isEqualTo(255);
        assertThat(at(mask, 140, 120)).isEqualTo(255);
        assertThat(at(mask, 11, 11)).isZero();
        assertThat(at(mask, 30, 140)).isZero();
    }

    @Test
    void magentaIsTellingApartFromRedsPurplesAndGreys() {
        assertThat(ProductMask.magenta(0xff00ff)).isTrue();
        assertThat(ProductMask.magenta(0xd828c8)).isTrue();
        assertThat(ProductMask.magenta(0xff2020)).isFalse();
        assertThat(ProductMask.magenta(0x4020a0)).isFalse();
        assertThat(ProductMask.magenta(0xc0c0c0)).isFalse();
    }

    @Test
    void recolouringKeepsTheFoldAndLeavesTheBackdrop() {
        BufferedImage photo = studioShot();
        BufferedImage mask = ProductMask.fromPoint(photo, 60, 40, 12);
        Color navy = new Color(0x1d2a44);
        BufferedImage out = ProductMask.recolour(photo, mask, navy);
        assertThat(out.getRGB(10, 10) & 0xffffff).isEqualTo(photo.getRGB(10, 10) & 0xffffff);
        double[] target = ProductMask.lab(navy.getRGB());
        double[] lit = ProductMask.lab(out.getRGB(55, 100));
        double[] shaded = ProductMask.lab(out.getRGB(145, 100));
        double[] middle = ProductMask.lab(out.getRGB(100, 100));
        // The product's middle tone is the target, and the shaded side is still darker than the lit side.
        assertThat(Math.abs(middle[1] - target[1]) + Math.abs(middle[2] - target[2])).isLessThan(8);
        assertThat(Math.abs(middle[0] - target[0])).isLessThan(6);
        assertThat(shaded[0]).isLessThan(lit[0]);
    }

    @Test
    void aDarkColourOnAWhiteProductKeepsItsShadeAndSheen() {
        double ym = 0.70;                               // a white cap's median
        double[] spruce = {0.0284, 0.0685, 0.0420};     // #2f4a3a, linear
        double[] mid = ProductMask.lab(ProductMask.shaded(ym, ym, spruce));
        double[] swatch = ProductMask.lab(0x2f4a3a);
        assertThat(Math.abs(mid[0] - swatch[0])).isLessThan(1.5);
        double[] fold = ProductMask.lab(ProductMask.shaded(0.45, ym, spruce));
        double[] lit = ProductMask.lab(ProductMask.shaded(0.95, ym, spruce));
        // Folds and light both show: several levels either side, not a flat cut-out.
        assertThat(mid[0] - fold[0]).isGreaterThan(6);
        assertThat(lit[0] - mid[0]).isGreaterThan(6);
        // Sheen is near-white light, so the lit side is less saturated relative to its lightness.
        assertThat(Math.hypot(lit[1], lit[2]) / lit[0]).isLessThan(Math.hypot(mid[1], mid[2]) / mid[0]);
    }

    @Test
    void lightnessMapsTheMedianOntoTheTarget() {
        assertThat(ProductMask.mapLightness(80, 80, 30)).isEqualTo(30);
        assertThat(ProductMask.mapLightness(40, 80, 30)).isEqualTo(15);
        assertThat(ProductMask.mapLightness(100, 80, 30)).isCloseTo(37.5, within(1e-9));
        assertThat(ProductMask.mapLightness(90, 80, 30)).isCloseTo(33.75, within(1e-9));
        // Dark product made light: highlights use the remaining room, and stop at white.
        assertThat(ProductMask.mapLightness(100, 20, 90)).isCloseTo(100, within(1e-9));
        assertThat(ProductMask.mapLightness(60, 20, 90)).isCloseTo(95, within(1e-9));
        // A very dark colour keeps a share of the photo's shade, around a lit side above the swatch.
        assertThat(ProductMask.mapLightness(90, 90, 5)).isEqualTo(20);
        assertThat(ProductMask.mapLightness(70, 90, 5)).isCloseTo(20 - 0.55 * 20, within(1e-9));
        assertThat(ProductMask.mapLightness(100, 90, 5)).isCloseTo(20 + 0.55 * 10, within(1e-9));
    }

    @Test
    void labRoundTripsAndUnionTakesTheBrighter() {
        for (int rgb : new int[]{0x000000, 0xffffff, 0x1d2a44, 0xc8102e, 0x7fbf3f}) {
            assertThat(ProductMask.rgb(ProductMask.lab(rgb))).isEqualTo(rgb);
        }
        BufferedImage a = new BufferedImage(4, 1, BufferedImage.TYPE_BYTE_GRAY);
        BufferedImage b = new BufferedImage(4, 1, BufferedImage.TYPE_BYTE_GRAY);
        a.getRaster().setSample(0, 0, 0, 255);
        b.getRaster().setSample(3, 0, 0, 128);
        BufferedImage u = ProductMask.union(a, b);
        assertThat(at(u, 0, 0)).isEqualTo(255);
        assertThat(at(u, 3, 0)).isEqualTo(128);
        assertThat(at(u, 1, 0)).isZero();
    }

    @Test
    void anUploadedMaskReadsAlphaWhenItHasTransparency() {
        BufferedImage in = new BufferedImage(10, 10, BufferedImage.TYPE_INT_ARGB);
        in.setRGB(2, 2, 0xffffffff);
        in.setRGB(3, 3, 0x00ffffff);
        BufferedImage m = ProductMask.normalise(in, 10, 10);
        assertThat(at(m, 2, 2)).isEqualTo(255);
        assertThat(at(m, 3, 3)).isZero();
    }
}
