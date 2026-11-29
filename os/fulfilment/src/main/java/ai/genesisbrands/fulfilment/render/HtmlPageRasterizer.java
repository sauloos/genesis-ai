package ai.genesisbrands.fulfilment.render;

/**
 * Turns a self-contained HTML page into a PDF or a PNG. The app's headless browser provides it
 * ({@link PlaywrightPageRasterizer} when Playwright is on the classpath); an app without one has
 * no bean, and the renderer then offers HTML only.
 */
public interface HtmlPageRasterizer {

    /** A PDF of the page at exactly {@code widthMm × heightMm}, backgrounds printed. */
    byte[] pdf(String html, double widthMm, double heightMm);

    /**
     * A PNG of a region of the page.
     *
     * @param viewportW   page width in CSS pixels
     * @param viewportH   page height in CSS pixels
     * @param scale       device scale factor (device pixels per CSS pixel)
     * @param clip        {@code {x, y, w, h}} in CSS pixels
     * @param transparent true to keep the page background transparent
     */
    byte[] png(String html, int viewportW, int viewportH, double scale, double[] clip, boolean transparent);
}
