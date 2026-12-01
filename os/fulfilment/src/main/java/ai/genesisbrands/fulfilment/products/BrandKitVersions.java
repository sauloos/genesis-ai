package ai.genesisbrands.fulfilment.products;

import ai.genesisbrands.service.ClientBrand;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The version of each Brand kit item a product can depend on, as a fingerprint of its content in
 * the generic {@link ClientBrand}. Content, not time: re-saving an engagement leaves every version
 * as it was, while a new logo changes only {@code logo}, so "your logo changed" names the right item.
 * An item the brand does not have yet is left out.
 */
public final class BrandKitVersions {

    public static final String LOGO = "logo";
    public static final String COLOURS = "colours";
    public static final String TYPOGRAPHY = "typography";
    public static final String WORDS = "words";
    public static final List<String> ITEMS = List.of(LOGO, COLOURS, TYPOGRAPHY, WORDS);

    private BrandKitVersions() {}

    public static Map<String, String> of(ClientBrand b) {
        Map<String, String> out = new LinkedHashMap<>();
        if (b == null) return out;
        put(out, LOGO, b.logoUrl(), b.logoSvg());
        StringBuilder colours = new StringBuilder();
        for (ClientBrand.Swatch s : b.palette()) {
            if (s == null || s.hex() == null) continue;
            colours.append(s.hex().toLowerCase(Locale.ROOT)).append('/').append(s.role() == null ? "" : s.role()).append(';');
        }
        put(out, COLOURS, colours.toString());
        put(out, TYPOGRAPHY, b.headingFont(), b.bodyFont());
        put(out, WORDS, b.name(), b.tagline());
        return out;
    }

    private static void put(Map<String, String> out, String item, String... parts) {
        StringBuilder s = new StringBuilder();
        boolean any = false;
        for (String p : parts) {
            if (p != null && !p.isBlank()) any = true;
            s.append(p == null ? "" : p.trim()).append('\u0000');
        }
        if (any) out.put(item, fingerprint(s.toString()));
    }

    static String fingerprint(String text) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
