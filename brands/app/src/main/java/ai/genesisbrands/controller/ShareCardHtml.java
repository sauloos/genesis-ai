package ai.genesisbrands.controller;

/**
 * Renders the 1200×630 OG share card HTML for a brand direction.
 * Kept as a pure static helper so the controller stays readable.
 */
final class ShareCardHtml {

    private ShareCardHtml() {}

    static String render(String brandName, String tagline, String directionLabel,
                         String bgColor, String accentColor, String headlineFont) {
        // Sanitise user data before embedding in HTML.
        String safeName   = escape(brandName);
        String safeTag    = escape(tagline);
        String safeDir    = escape(directionLabel);
        String safeBg     = safeColor(bgColor);
        String safeAcc    = safeColor(accentColor);
        // Font names are validated by the widget before being stored, but escape anyway.
        String safeFont   = escape(headlineFont).replaceAll("[^A-Za-z0-9 ]", "");

        // Determine whether the bg is dark or light so text colour adapts.
        boolean isDark = isDarkColor(safeBg);
        String textColor  = isDark ? "#ffffff" : "#0f0f0f";
        String subColor   = isDark ? "rgba(255,255,255,0.72)" : "rgba(0,0,0,0.60)";
        String badgeBg    = isDark ? "rgba(255,255,255,0.12)" : "rgba(0,0,0,0.08)";
        String badgeFg    = isDark ? "#ffffff" : "#0f0f0f";

        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=1200">
              <title>%s — %s direction</title>
              <style>
                * { margin: 0; padding: 0; box-sizing: border-box; }
                @import url('https://fonts.googleapis.com/css2?family=%s:wght@400;700&display=swap');
                html, body {
                  width: 1200px;
                  height: 630px;
                  overflow: hidden;
                  font-family: system-ui, sans-serif;
                  background: %s;
                  color: %s;
                }
                .card {
                  width: 1200px;
                  height: 630px;
                  display: flex;
                  flex-direction: column;
                  justify-content: space-between;
                  padding: 72px 80px;
                  position: relative;
                  background: linear-gradient(135deg, %s 0%%, %s 100%%);
                }
                .card::before {
                  content: '';
                  position: absolute;
                  inset: 0;
                  background: linear-gradient(to bottom right,
                    rgba(0,0,0,0.0) 40%%, rgba(0,0,0,0.25) 100%%);
                  pointer-events: none;
                }
                .top {
                  display: flex;
                  align-items: flex-start;
                  justify-content: space-between;
                  gap: 24px;
                  position: relative;
                  z-index: 1;
                }
                .badge {
                  display: inline-flex;
                  align-items: center;
                  gap: 6px;
                  font-size: 13px;
                  font-weight: 600;
                  letter-spacing: 0.08em;
                  text-transform: uppercase;
                  color: %s;
                  background: %s;
                  padding: 6px 14px;
                  border-radius: 999px;
                  border: 1px solid rgba(255,255,255,0.15);
                  white-space: nowrap;
                }
                .watermark {
                  font-size: 13px;
                  font-weight: 500;
                  letter-spacing: 0.04em;
                  opacity: 0.55;
                  color: %s;
                  white-space: nowrap;
                }
                .body {
                  position: relative;
                  z-index: 1;
                  flex: 1;
                  display: flex;
                  flex-direction: column;
                  justify-content: flex-end;
                  padding-bottom: 8px;
                }
                .brand-name {
                  font-family: '%s', Georgia, serif;
                  font-size: 72px;
                  font-weight: 700;
                  line-height: 1.0;
                  letter-spacing: -0.02em;
                  color: %s;
                  word-break: break-word;
                  max-width: 900px;
                }
                .tagline {
                  margin-top: 20px;
                  font-size: 24px;
                  font-weight: 400;
                  line-height: 1.4;
                  color: %s;
                  max-width: 800px;
                  font-style: italic;
                }
              </style>
            </head>
            <body>
              <div class="card">
                <div class="top">
                  <span class="badge">%s direction</span>
                  <span class="watermark">Genesis Brands</span>
                </div>
                <div class="body">
                  <div class="brand-name">%s</div>
                  %s
                </div>
              </div>
            </body>
            </html>
            """.formatted(
            safeName, safeDir,                       // <title>
            safeFont.replace(" ", "+"),              // @import font
            safeBg,                                  // body background
            textColor,                               // body color
            safeBg, safeAcc,                         // gradient stops
            safeBg, safeAcc,                         // ::before is decorative
            badgeFg, badgeBg,                        // badge fg + bg
            textColor,                               // watermark
            safeFont,                                // brand-name font-family
            textColor,                               // brand-name color
            subColor,                                // tagline color
            safeDir,                                 // badge text
            safeName,                                // brand name
            safeTag.isEmpty() ? "" : "<div class=\"tagline\">&ldquo;" + safeTag + "&rdquo;</div>"
        );
    }

    private static String escape(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    /** Accept only valid #RRGGBB hex colours to prevent CSS injection. */
    private static String safeColor(String hex) {
        if (hex != null && hex.matches("#[0-9a-fA-F]{6}")) return hex;
        return "#1a1a2e";
    }

    /**
     * Rough luminance check: treat the hex colour as dark when perceived
     * luminance is below 0.5 (W3C formula, simplified).
     */
    private static boolean isDarkColor(String hex) {
        try {
            int r = Integer.parseInt(hex.substring(1, 3), 16);
            int g = Integer.parseInt(hex.substring(3, 5), 16);
            int b = Integer.parseInt(hex.substring(5, 7), 16);
            double luminance = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
            return luminance < 0.5;
        } catch (Exception e) {
            return true; // assume dark when in doubt
        }
    }
}
