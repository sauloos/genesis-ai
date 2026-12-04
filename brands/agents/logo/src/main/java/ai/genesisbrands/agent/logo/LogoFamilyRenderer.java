package ai.genesisbrands.agent.logo;

import ai.genesisbrands.fulfilment.render.BrandTokens;
import ai.genesisbrands.fulfilment.render.HtmlPageRasterizer;
import ai.genesisbrands.fulfilment.render.SvgSanitizer;
import ai.genesisbrands.service.BlobStorageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Makes the logo family from what a direction already has: the symbol, the image model's lockup,
 * the brand name set in the headline font, and the palette. Nothing here calls a model.
 *
 * <p>The full-colour horizontal, stacked and wordmark versions are composed as HTML and rasterized
 * by the fulfilment layout engine's headless browser (so the headline font comes from Google Fonts
 * exactly as everywhere else); the symbol and the lockup are the stored images, cleaned by
 * {@link LogoKnockout} and {@link LogoTrim}. Every version's one-colour and reversed ways are its
 * full-colour pixels recoloured, which is what a one-colour print or a white knockout does anyway.
 * The app icon is the reversed symbol on the brand colour, at 512 and 32 px.
 */
@Service
public class LogoFamilyRenderer {

    private static final Logger log = LoggerFactory.getLogger(LogoFamilyRenderer.class);
    private static final String ASSET_URL_PREFIX = "/api/assets/";
    private static final Pattern HEX = Pattern.compile("^#[0-9a-fA-F]{6}$");
    private static final List<String> ORDER = List.of(LogoFamily.LOCKUP, LogoFamily.HORIZONTAL,
        LogoFamily.STACKED, LogoFamily.DESCRIPTOR, LogoFamily.SYMBOL, LogoFamily.WORDMARK, LogoFamily.ICON);

    /** CSS pixels; rasterized at {@link #SCALE}. Symbol height ≈ twice the letters' cap height. */
    static final int H_SYMBOL = 170, H_TEXT = 120, H_GAP = 52;
    static final int S_SYMBOL = 220, S_TEXT = 100, S_GAP = 34;
    static final int W_TEXT = 130;
    /** The descriptor version: the primary logo at this height, the descriptor at most this share of it. */
    static final int D_LOGO = 220;
    static final double D_TEXT_SHARE = 0.2;
    static final double SCALE = 2;
    static final int MARGIN = 40;
    static final int ICON = 512, FAVICON = 32;
    /** The symbol's share of the icon's side. */
    static final double ICON_SYMBOL = 0.62, FAVICON_SYMBOL = 0.78;

    private final BlobStorageService blobStorageService;
    private final ObjectProvider<HtmlPageRasterizer> rasterizer;

    public LogoFamilyRenderer(BlobStorageService blobStorageService, ObjectProvider<HtmlPageRasterizer> rasterizer) {
        this.blobStorageService = blobStorageService;
        this.rasterizer = rasterizer;
    }

    /**
     * What a family is made from.
     *
     * @param brandName  the name the wordmark spells, or null
     * @param headlineFont a Google Fonts family name, or null for a plain serif
     * @param inkHex     the colour the name is set in and one-colour ways use; dark enough for white paper
     * @param iconHex    the app icon's ground
     * @param primary    the key of the version that is "the" logo
     * @param wordmark   the logo is the name set as a wordmark: no symbol + name versions are composed,
     *                   because they would repeat the name next to a crop of itself
     * @param descriptor what the business does ("Bakery"), set beneath the primary logo as its own
     *                   version; null for none
     */
    public record Input(String brandName, String headlineFont, String inkHex, String iconHex, String primary,
                        boolean wordmark, String descriptor) {
        public Input(String brandName, String headlineFont, String inkHex, String iconHex, String primary) {
            this(brandName, headlineFont, inkHex, iconHex, primary, false, null);
        }

        public Input(String brandName, String headlineFont, String inkHex, String iconHex, String primary,
                     boolean wordmark) {
            this(brandName, headlineFont, inkHex, iconHex, primary, wordmark, null);
        }
    }

    /** The files of one family, keyed like {@link LogoFamily.Version#files()} but as bytes. */
    record Made(String key, Map<String, byte[]> files) {}

    /**
     * Makes, stores and describes the family. Non-fatal: a version that cannot be made is left out,
     * and a family with no versions is null.
     */
    public LogoFamily render(String engagementId, String direction, String generationId, LogoOutput logo, Input in) {
        try {
            byte[] lockup = logo.isImage() && logo.imageUrl() != null ? download(logo.imageUrl())
                : logo.svgMarkup() != null ? svgLockup(logo.svgMarkup()) : null;
            byte[] symbol = logo.symbolImageUrl() != null ? download(logo.symbolImageUrl()) : null;
            List<Made> made = make(lockup, symbol, in);
            if (made.isEmpty()) return null;
            String folder = "assets/logos/%s/%s-%s-family/".formatted(engagementId, direction.toLowerCase(Locale.ROOT), generationId);
            List<LogoFamily.Version> versions = new ArrayList<>();
            for (Made m : made) {
                Map<String, String> files = new LinkedHashMap<>();
                for (Map.Entry<String, byte[]> f : m.files().entrySet()) {
                    String path = folder + m.key() + "-" + f.getKey() + ".png";
                    blobStorageService.upload(path, f.getValue());
                    files.put(f.getKey(), ASSET_URL_PREFIX + path);
                }
                versions.add(new LogoFamily.Version(m.key(), files));
            }
            String primary = versions.stream().anyMatch(v -> v.key().equals(in.primary())) ? in.primary() : versions.get(0).key();
            versions.sort((a, b) -> rank(a.key(), primary) - rank(b.key(), primary));
            return new LogoFamily(primary, versions);
        } catch (Exception e) {
            log.warn("Logo family failed for {} direction of engagement {} (non-fatal): {}",
                direction, engagementId, e.getMessage());
            return null;
        }
    }

    private static int rank(String key, String primary) {
        return key.equals(primary) ? -1 : ORDER.indexOf(key);
    }

    /** Every version that can be made from these sources, full colour first in each. */
    List<Made> make(byte[] lockupPng, byte[] symbolPng, Input in) {
        String ink = hex(in.inkHex(), "#1A1A1A");
        List<Made> out = new ArrayList<>();
        byte[] symbol = symbolPng == null ? null : clean(symbolPng);
        byte[] lockup = lockupPng == null ? null : clean(lockupPng);
        if (lockup != null) out.add(ways(LogoFamily.LOCKUP, lockup, ink));
        if (in.wordmark() && lockup != null) {
            // The lockup is the name already; the cut-out device only becomes the app icon.
            if (symbol != null) out.add(iconOf(symbol, in, ink));
            addDescriptor(out, in, ink);
            return out;
        }

        HtmlPageRasterizer r = rasterizer.getIfAvailable();
        String name = in.brandName() == null ? "" : in.brandName().strip();
        if (r != null && !name.isEmpty()) {
            if (symbol != null) {
                add(out, LogoFamily.HORIZONTAL, compose(r, horizontalHtml(name, in.headlineFont(), ink, symbol)), ink);
                add(out, LogoFamily.STACKED, compose(r, stackedHtml(name, in.headlineFont(), ink, symbol)), ink);
            }
            add(out, LogoFamily.WORDMARK, compose(r, wordmarkHtml(name, in.headlineFont(), ink)), ink);
        }
        if (symbol != null) {
            out.add(ways(LogoFamily.SYMBOL, symbol, ink));
            out.add(iconOf(symbol, in, ink));
        }
        addDescriptor(out, in, ink);
        return out;
    }

    /** The primary version (else the lockup, else the first name-bearing one) with the descriptor beneath. */
    private void addDescriptor(List<Made> out, Input in, String ink) {
        String descriptor = in.descriptor() == null ? "" : in.descriptor().strip();
        HtmlPageRasterizer r = rasterizer.getIfAvailable();
        if (descriptor.isEmpty() || r == null) return;
        byte[] base = null;
        for (String key : List.of(in.primary() == null ? "" : in.primary(), LogoFamily.LOCKUP,
                LogoFamily.HORIZONTAL, LogoFamily.WORDMARK)) {
            base = out.stream().filter(m -> m.key().equals(key)).findFirst()
                .map(m -> m.files().get(LogoFamily.FULL)).orElse(null);
            if (base != null) break;
        }
        if (base == null) return;
        add(out, LogoFamily.DESCRIPTOR, compose(r, descriptorHtml(descriptor, in.headlineFont(), ink, base)), ink);
    }

    private static Made iconOf(byte[] symbol, Input in, String ink) {
        String ground = hex(in.iconHex(), ink);
        Map<String, byte[]> icon = new LinkedHashMap<>();
        icon.put(LogoFamily.FULL, icon(symbol, ground, ICON, ICON_SYMBOL));
        icon.put(LogoFamily.FAVICON, icon(symbol, ground, FAVICON, FAVICON_SYMBOL));
        return new Made(LogoFamily.ICON, icon);
    }

    private static void add(List<Made> out, String key, byte[] full, String ink) {
        if (full != null) out.add(ways(key, full, ink));
    }

    private static Made ways(String key, byte[] full, String ink) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put(LogoFamily.FULL, full);
        // An opaque picture (a client's own logo on white) would recolour into a solid block.
        if (hasTransparency(full)) {
            files.put(LogoFamily.ONE_COLOUR, recolour(full, ink));
            files.put(LogoFamily.REVERSED, recolour(full, "#FFFFFF"));
        }
        return new Made(key, files);
    }

    /** True when any corner is see-through: the logo sits on nothing, not on a painted ground. */
    static boolean hasTransparency(byte[] png) {
        BufferedImage img = read(png);
        if (img == null || !img.getColorModel().hasAlpha()) return false;
        int w = img.getWidth() - 1, h = img.getHeight() - 1;
        for (int[] c : new int[][]{{0, 0}, {w, 0}, {0, h}, {w, h}}) {
            if ((img.getRGB(c[0], c[1]) >>> 24) <= 16) return true;
        }
        return false;
    }

    private static byte[] clean(byte[] png) {
        return LogoTrim.trim(LogoKnockout.apply(png));
    }

    private static byte[] compose(HtmlPageRasterizer r, Page page) {
        try {
            byte[] png = r.png(page.html(), page.width(), page.height(), SCALE, null, true);
            return LogoTrim.trim(png);
        } catch (RuntimeException e) {
            log.warn("Logo family: composing a version failed (skipped): {}", e.getMessage());
            return null;
        }
    }

    /** A vector logo as a transparent PNG, so it gets the same ways as an image one. */
    private byte[] svgLockup(String svg) {
        HtmlPageRasterizer r = rasterizer.getIfAvailable();
        if (r == null) return null;
        String src = "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(
            SvgSanitizer.sanitize(svg).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String html = "<!doctype html><html><head><meta charset=\"utf-8\"><style>html,body{margin:0;background:transparent}"
            + "img{position:absolute;left:" + MARGIN + "px;top:" + MARGIN + "px;width:800px;height:800px;object-fit:contain}"
            + "</style></head><body><img alt=\"\" src=\"" + src + "\"></body></html>";
        return compose(r, new Page(html, 800 + 2 * MARGIN, 800 + 2 * MARGIN));
    }

    // ── HTML ─────────────────────────────────────────────────────────────────────────────────

    record Page(String html, int width, int height) {}

    /** A page wide enough for the name at any reasonable face: a character is never wider than its size. */
    private static int textWidth(String name, int size) {
        return (int) Math.ceil(name.length() * size * 1.0);
    }

    static Page horizontalHtml(String name, String font, String ink, byte[] symbol) {
        int symbolW = widthAt(symbol, H_SYMBOL);
        int w = Math.min(8000, 2 * MARGIN + symbolW + H_GAP + textWidth(name, H_TEXT));
        int h = 2 * MARGIN + Math.max(H_SYMBOL, (int) (H_TEXT * 1.4));
        String body = "<div class=\"l\" style=\"gap:" + H_GAP + "px\">" + img(symbol, H_SYMBOL)
            + text(name, H_TEXT) + "</div>";
        return new Page(page(font, ink, body), w, h);
    }

    static Page stackedHtml(String name, String font, String ink, byte[] symbol) {
        int symbolW = widthAt(symbol, S_SYMBOL);
        int w = Math.min(8000, 2 * MARGIN + Math.max(symbolW, textWidth(name, S_TEXT)));
        int h = 2 * MARGIN + S_SYMBOL + S_GAP + (int) (S_TEXT * 1.4);
        String body = "<div class=\"l st\" style=\"gap:" + S_GAP + "px\">" + img(symbol, S_SYMBOL)
            + text(name, S_TEXT) + "</div>";
        return new Page(page(font, ink, body), w, h);
    }

    static Page wordmarkHtml(String name, String font, String ink) {
        int w = Math.min(8000, 2 * MARGIN + textWidth(name, W_TEXT));
        int h = 2 * MARGIN + (int) (W_TEXT * 1.4);
        return new Page(page(font, ink, "<div class=\"l\">" + text(name, W_TEXT) + "</div>"), w, h);
    }

    /**
     * The logo with the descriptor beneath in spaced capitals, never wider than the logo: the size
     * is the smaller of a fifth of the logo's height and what fits its width.
     */
    static Page descriptorHtml(String descriptor, String font, String ink, byte[] logo) {
        int logoW = widthAt(logo, D_LOGO);
        int size = descriptorSize(descriptor, logoW);
        int gap = Math.max(12, (int) (size * 0.9));
        int w = Math.min(8000, 2 * MARGIN + logoW);
        int h = 2 * MARGIN + D_LOGO + gap + (int) (size * 1.4);
        String body = "<div class=\"l st\" style=\"gap:" + gap + "px;width:" + logoW + "px\">" + img(logo, D_LOGO)
            + "<span class=\"t d\" style=\"font-size:" + size + "px\">" + esc(descriptor) + "</span></div>";
        return new Page(page(font, ink, body), w, h);
    }

    /** At most a fifth of the logo's height, and small enough that the spaced capitals fit its width. */
    static int descriptorSize(String descriptor, int logoWidth) {
        int byHeight = (int) (D_LOGO * D_TEXT_SHARE);
        // A spaced capital is about 0.9 of its size wide.
        int byWidth = (int) (logoWidth / Math.max(1, descriptor.length() * 0.9));
        return Math.max(10, Math.min(byHeight, byWidth));
    }

    private static String page(String font, String ink, String body) {
        String family = BrandTokens.fontFamily(font);
        boolean web = family != null;
        StringBuilder s = new StringBuilder("<!doctype html><html><head><meta charset=\"utf-8\">");
        if (web) {
            String q = family.replace(' ', '+');
            // The weighted request fails as a whole for a family without those weights; the plain one still loads it.
            s.append("<link rel=\"stylesheet\" href=\"https://fonts.googleapis.com/css2?family=")
                .append(q).append(":wght@400;600;700&amp;display=block\">")
                .append("<link rel=\"stylesheet\" href=\"https://fonts.googleapis.com/css2?family=")
                .append(q).append("&amp;display=block\">");
        }
        s.append("<style>html,body{margin:0;background:transparent}")
            .append(".l{position:absolute;left:").append(MARGIN).append("px;top:").append(MARGIN)
            .append("px;display:flex;align-items:center;white-space:nowrap}")
            .append(".l.st{flex-direction:column}")
            .append(".t.d{font-weight:500;text-transform:uppercase;letter-spacing:.22em;text-align:center}")
            .append(".s{display:block;width:auto}")
            .append(".t{font-family:").append(web ? "'" + family + "'," : "").append("Georgia,'Times New Roman',serif;")
            .append("font-weight:600;line-height:1.15;letter-spacing:.01em;color:").append(ink).append("}")
            .append("</style></head><body>").append(body).append("</body></html>");
        return s.toString();
    }

    private static String img(byte[] png, int height) {
        return "<img class=\"s\" alt=\"\" style=\"height:" + height + "px\" src=\"data:image/png;base64,"
            + Base64.getEncoder().encodeToString(png) + "\">";
    }

    private static String text(String name, int size) {
        return "<span class=\"t\" style=\"font-size:" + size + "px\">" + esc(name) + "</span>";
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static int widthAt(byte[] png, int height) {
        BufferedImage img = read(png);
        if (img == null || img.getHeight() == 0) return height;
        return (int) Math.ceil(img.getWidth() * (double) height / img.getHeight());
    }

    // ── Pixels ───────────────────────────────────────────────────────────────────────────────

    /** Every visible pixel set to {@code hex}, its alpha kept. */
    static byte[] recolour(byte[] png, String hex) {
        BufferedImage src = read(png);
        if (src == null) return png;
        int rgb = Integer.parseInt(hex.substring(1), 16) & 0xffffff;
        int w = src.getWidth(), h = src.getHeight();
        int[] px = src.getRGB(0, 0, w, h, null, 0, w);
        for (int i = 0; i < px.length; i++) px[i] = (px[i] & 0xff000000) | rgb;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        out.setRGB(0, 0, w, h, px, 0, w);
        return write(out, png);
    }

    /** The symbol in white, centred on a square of {@code groundHex}. */
    static byte[] icon(byte[] symbolPng, String groundHex, int side, double share) {
        BufferedImage symbol = read(recolour(symbolPng, "#FFFFFF"));
        BufferedImage out = new BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(new java.awt.Color(Integer.parseInt(groundHex.substring(1), 16)));
            g.fillRect(0, 0, side, side);
            if (symbol != null) {
                double box = side * share;
                double k = Math.min(box / symbol.getWidth(), box / symbol.getHeight());
                int w = Math.max(1, (int) Math.round(symbol.getWidth() * k));
                int h = Math.max(1, (int) Math.round(symbol.getHeight() * k));
                g.drawImage(smooth(symbol, w, h), (side - w) / 2, (side - h) / 2, null);
            }
        } finally {
            g.dispose();
        }
        return write(out, symbolPng);
    }

    /** Halves the image until near the target, so a large symbol shrinks without jagged edges. */
    private static BufferedImage smooth(BufferedImage img, int w, int h) {
        BufferedImage cur = img;
        while (cur.getWidth() / 2 >= w && cur.getHeight() / 2 >= h) {
            cur = scale(cur, cur.getWidth() / 2, cur.getHeight() / 2);
        }
        return scale(cur, w, h);
    }

    private static BufferedImage scale(BufferedImage img, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(img.getScaledInstance(w, h, Image.SCALE_AREA_AVERAGING), 0, 0, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    private static BufferedImage read(byte[] png) {
        try {
            return ImageIO.read(new ByteArrayInputStream(png));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static byte[] write(BufferedImage img, byte[] fallback) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(img, "png", bytes);
            return bytes.toByteArray();
        } catch (IOException e) {
            return fallback;
        }
    }

    private static String hex(String value, String fallback) {
        return value != null && HEX.matcher(value.strip()).matches() ? value.strip().toUpperCase(Locale.ROOT) : fallback;
    }

    private byte[] download(String assetUrl) {
        String path = assetUrl.startsWith(ASSET_URL_PREFIX) ? assetUrl.substring(ASSET_URL_PREFIX.length()) : assetUrl;
        try {
            return blobStorageService.download(path);
        } catch (Exception e) {
            log.warn("Logo family: cannot read {} (skipped): {}", path, e.getMessage());
            return null;
        }
    }
}
