package ai.genesisbrands.fulfilment;

import java.util.Map;

/**
 * Lays a client's brand out on a {@link PrintTemplate} and renders it (stream L builds the
 * implementation over the runtime's HTML-to-PDF/PNG rendering).
 * <p>
 * Core never reads tenant models: the caller passes brand context as a generic
 * {@code brandTokens} map (colours, fonts, logo storage keys, copy lines), which the tenant
 * resolves server-side from its own data.
 */
public interface LayoutRenderer {

    /** The rendered output format. */
    enum Format { HTML, PDF, PNG }

    /**
     * A render request.
     *
     * @param template    the template whose {@code printSpecJson} sets trim, bleed and print areas
     * @param brandTokens generic brand values keyed by token name
     * @param options     the client's option choices (size, stock, colour)
     * @param format      the output wanted
     * @param proof       true for a proof (trim and bleed marks, watermark); false for print-ready
     */
    record RenderRequest(PrintTemplate template, Map<String, Object> brandTokens,
                         Map<String, Object> options, Format format, boolean proof) {}

    /**
     * A rendered file.
     *
     * @param mime  the media type, e.g. {@code application/pdf}
     * @param bytes the file contents
     */
    record Rendered(String mime, byte[] bytes) {}

    /**
     * Renders one layout.
     *
     * @param request what to render
     * @return the rendered file
     * @throws IllegalArgumentException when the template has no print spec or a required token is missing
     */
    Rendered render(RenderRequest request);
}
