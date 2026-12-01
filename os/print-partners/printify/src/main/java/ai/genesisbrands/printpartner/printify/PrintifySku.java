package ai.genesisbrands.printpartner.printify;

/**
 * A Printify SKU as our templates store it. Printify has no product codes of its own: a product
 * is a blueprint (the exact blank, e.g. 1446 = Yupoong 6606 Snapback Trucker Cap) made by one
 * print provider, a variant is one colour/size of it, and a position (e.g. {@code front}) is the
 * print area, which also fixes the decoration method (embroidery or print).
 * <ul>
 *   <li>Template SKU, typed by the admin: {@code <blueprint>/<provider>/<position>}, e.g. {@code 1446/99/front}.</li>
 *   <li>Variant SKU, written by "Colours from partners": {@code <blueprint>/<provider>/<variant>/<position>}.</li>
 * </ul>
 * {@code variant} is null on a template SKU; {@code provider} and {@code position} may be null
 * while the admin is still choosing them (the variants lookup then lists the choices).
 */
record PrintifySku(long blueprint, Long provider, Long variant, String position) {

    static PrintifySku parse(String sku) {
        if (sku == null || sku.isBlank()) return null;
        String[] p = sku.trim().split("/");
        try {
            long bp = Long.parseLong(p[0].trim());
            Long pp = p.length > 1 && !p[1].isBlank() ? Long.parseLong(p[1].trim()) : null;
            if (p.length == 4) return new PrintifySku(bp, pp, Long.parseLong(p[2].trim()), blank(p[3]));
            if (p.length > 4) return null;
            return new PrintifySku(bp, pp, null, p.length > 2 ? blank(p[2]) : null);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** True when an order can be placed with it: every part known. */
    boolean orderable() {
        return provider != null && variant != null && position != null;
    }

    String variantSku(long variantId) {
        return blueprint + "/" + provider + "/" + variantId + "/" + position;
    }

    /** Key for a product's cost: blueprint/provider/variant. */
    String costKey() {
        return blueprint + "/" + provider + "/" + variant;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
