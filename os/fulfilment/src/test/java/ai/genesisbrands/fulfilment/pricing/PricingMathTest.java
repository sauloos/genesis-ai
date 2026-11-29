package ai.genesisbrands.fulfilment.pricing;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PricingMathTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static PricingMath.Input in(String cost, int qty, String markup, String vol, String tier, String rush,
                                        String handling, String minMargin) {
        return new PricingMath.Input(d(cost), qty, d("5.20"), d(markup), vol == null ? null : d(vol),
            tier == null ? null : d(tier), rush == null ? null : d(rush), d(handling), d(minMargin), null);
    }

    @Test
    void cleanUpRoundsUpToHalves() {
        assertEquals(d("8.00"), PricingMath.cleanUp(d("7.60")));
        assertEquals(d("8.00"), PricingMath.cleanUp(d("8.00")));
        assertEquals(d("8.50"), PricingMath.cleanUp(d("8.01")));
        assertEquals(d("8.50"), PricingMath.cleanUp(d("8.50")));
        assertEquals(d("0.00"), PricingMath.cleanUp(d("0")));
    }

    @Test
    void markupThenTierDiscountOnProductOnly() {
        // 30 * 1.45 = 43.50; tier 10% = 39.15; floor 30 + 8 - 3 = 35 not hit; clean 39.50
        PricingMath.Result r = PricingMath.price(in("30", 1, "45", null, "10", null, "3", "8"));
        assertEquals(d("39.50"), r.lineTotal());
        assertFalse(r.floorApplied());
        // shipping 5.20 rounds up to 5.50, plus handling 3 (the tier discount never touches either)
        assertEquals(d("8.50"), r.shippingAndHandling());
    }

    @Test
    void volumeAndTierStack() {
        // 2 * 1.9 = 3.8 each; volume 10% = 3.42; tier 15% = 2.907; * 100 = 290.70; clean 291.00
        PricingMath.Result r = PricingMath.price(in("2", 100, "90", "10", "15", null, "3", "8"));
        assertEquals(d("291.00"), r.lineTotal());
        assertEquals(d("2.9100"), r.unitPrice());
    }

    @Test
    void rushAddsToProduct() {
        // 30 * 1.5 = 45 * 1.25 = 56.25 -> 56.50
        assertEquals(d("56.50"), PricingMath.price(in("30", 1, "50", null, null, "25", "3", "8")).lineTotal());
    }

    @Test
    void marginFloorBeatsDiscount() {
        // 4 * 1.9 = 7.60; floor 4 + 8 - 3 = 9.00
        PricingMath.Result r = PricingMath.price(in("4", 1, "90", null, null, null, "3", "8"));
        assertTrue(r.floorApplied());
        assertEquals(d("9.00"), r.lineTotal());
        // margin check: line 9 + handling 3 - cost 4 = 8
        assertTrue(r.lineTotal().add(d("3")).subtract(d("4")).compareTo(d("8")) >= 0);
    }

    @Test
    void floorCanUseAPercentageOfCost() {
        PricingMath.Result r = PricingMath.price(new PricingMath.Input(d("10"), 10, BigDecimal.ZERO, d("5"), null, null,
            null, BigDecimal.ZERO, d("1"), d("40")));
        // markup gives 105; floor = 100 + max(1, 40) = 140
        assertEquals(d("140.00"), r.lineTotal());
        assertTrue(r.floorApplied());
    }

    @Test
    void noRulesMeansCostPlusNothing() {
        PricingMath.Result r = PricingMath.price(new PricingMath.Input(d("2.20"), 1, null, null, null, null, null, null, null, null));
        assertEquals(d("2.50"), r.lineTotal());
        assertEquals(d("0.00"), r.shippingAndHandling());
    }

    @Test
    void rejectsZeroQuantity() {
        assertThrows(IllegalArgumentException.class, () -> PricingMath.price(in("1", 0, "0", null, null, null, "0", "0")));
    }
}
