package ai.genesisbrands.fulfilment;

import java.util.Map;

/**
 * Lays a client's brand out on a {@link PrintTemplate} and renders it (implemented by
 * {@code render.DefaultLayoutRenderer} over the app's headless browser).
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
     * @param options     the client's option choices (size, stock, colour, decoration: see {@code render.Decorations})
     * @param format      the output wanted
     * @param proof       true for a proof (trim and bleed marks, watermark); false for print-ready
     * @param content     the layout's slot content (headline, body, contact, variant...) as an
     *                    asset agent returned it; empty lays out the brand alone
     */
    record RenderRequest(PrintTemplate template, Map<String, Object> brandTokens,
                         Map<String, Object> options, Format format, boolean proof,
                         Map<String, Object> content) {

        public RenderRequest {
            brandTokens = brandTokens == null ? Map.of() : brandTokens;
            options = options == null ? Map.of() : options;
            content = content == null ? Map.of() : content;
        }

        /** A request with no slot content (the original five-field shape). */
        public RenderRequest(PrintTemplate template, Map<String, Object> brandTokens,
                             Map<String, Object> options, Format format, boolean proof) {
            this(template, brandTokens, options, format, proof, Map.of());
        }
    }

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
