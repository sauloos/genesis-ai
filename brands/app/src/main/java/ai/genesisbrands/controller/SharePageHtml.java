package ai.genesisbrands.controller;

import ai.genesisbrands.service.ClientBrand;
import ai.genesisbrands.service.ThemeVariantBuilder;

import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Renders the public brand-direction share page HTML.
 * Has Open Graph meta tags so the link unfurls on LinkedIn, Twitter/X, etc.
 * Has social share buttons and a CTA linking to the brand journey.
 */
final class SharePageHtml {

    private SharePageHtml() {}

    static final String DEFAULT_PRODUCT_NAME = "Genesis Brands";
    private static final Pattern HEX = Pattern.compile("^#[0-9a-fA-F]{6}$");
    private static final double AA = ThemeVariantBuilder.AA_TEXT;

    /** Neutral page with the default product name. */
    static String render(String engagementId, String directionKey,
                         String brandName, String tagline, String directionLabel,
                         String thumbnailUrl, String absoluteThumbnailUrl) {
        return render(engagementId, directionKey, brandName, tagline, directionLabel,
            thumbnailUrl, absoluteThumbnailUrl, null, null);
    }

    /**
     * @param brand       the engagement owner's brand (derived server-side), or null for the neutral page
     * @param productName the public product name; blank falls back to the default
     */
    static String render(String engagementId, String directionKey,
                         String brandName, String tagline, String directionLabel,
                         String thumbnailUrl, String absoluteThumbnailUrl,
                         ClientBrand brand, String productName) {
        String product = escape(productName == null || productName.isBlank()
            ? DEFAULT_PRODUCT_NAME : productName.trim());
        String safeName   = escape(brandName);
        String safeTag    = escape(tagline);
        String safeDir    = escape(directionLabel);
        String safeThumb  = escape(thumbnailUrl);
        String safeAbsThumb = escape(absoluteThumbnailUrl);
        String safeEngId  = escape(engagementId);
        String safeDirKey = escape(directionKey);

        String ogTitle = safeName + " — " + safeDir + " brand direction";
        String ogDesc  = safeTag.isEmpty()
            ? safeName + "'s brand identity created with " + product + "."
            : safeTag + " — " + safeName + "'s brand identity created with " + product + ".";

        // LinkedIn share: use their universal share URL.
        // Twitter/X share: use the web intent URL.
        // Both are populated via JS so the page URL is correct at runtime.

        String template = """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width, initial-scale=1">
              <title>%s</title>
              <!-- Open Graph -->
              <meta property="og:type"        content="website">
              <meta property="og:title"       content="%s">
              <meta property="og:description" content="%s">
              <meta property="og:image"       content="%s">
              <!-- Twitter Card -->
              <meta name="twitter:card"        content="summary_large_image">
              <meta name="twitter:title"       content="%s">
              <meta name="twitter:description" content="%s">
              <meta name="twitter:image"       content="%s">
              <style>
                @@FONT_IMPORT@@
                :root {
                  --sp-font-body: system-ui, -apple-system, sans-serif;
                  --sp-font-heading: var(--sp-font-body);
                  --sp-on-accent: #0f0f0f;
                  --sp-bg:   #0a0a0a;
                  --sp-fg:   #f5f5f5;
                  --sp-muted: rgba(245,245,245,0.6);
                  --sp-card: #141414;
                  --sp-border: rgba(255,255,255,0.08);
                  --sp-accent: #c8a97e;
                  --sp-radius: 16px;
                  --sp-gap: 24px;
                }
                @media (prefers-color-scheme: light) {
                  :root {
                    --sp-bg:    #f8f7f5;
                    --sp-fg:    #0f0f0f;
                    --sp-muted: rgba(0,0,0,0.5);
                    --sp-card:  #ffffff;
                    --sp-border: rgba(0,0,0,0.08);
                  }
                }
                @@BRAND_CSS@@
                * { margin: 0; padding: 0; box-sizing: border-box; }
                html { font-size: 16px; }
                body {
                  font-family: var(--sp-font-body);
                  background: var(--sp-bg);
                  color: var(--sp-fg);
                  min-height: 100dvh;
                  display: flex;
                  flex-direction: column;
                  align-items: center;
                  padding: 48px 16px 64px;
                  gap: var(--sp-gap);
                }
                .sp-card {
                  width: 100%%;
                  max-width: 640px;
                  background: var(--sp-card);
                  border: 1px solid var(--sp-border);
                  border-radius: var(--sp-radius);
                  overflow: hidden;
                }
                .sp-preview {
                  width: 100%%;
                  aspect-ratio: 1200/630;
                  object-fit: cover;
                  display: block;
                  background: #1a1a2e;
                }
                .sp-preview-placeholder {
                  width: 100%%;
                  aspect-ratio: 1200/630;
                  display: flex;
                  align-items: center;
                  justify-content: center;
                  background: #1a1a2e;
                  color: rgba(255,255,255,0.3);
                  font-size: 14px;
                }
                .sp-info {
                  padding: 24px;
                }
                .sp-badge {
                  display: inline-flex;
                  align-items: center;
                  font-size: 11px;
                  font-weight: 600;
                  letter-spacing: 0.08em;
                  text-transform: uppercase;
                  color: var(--sp-accent);
                  margin-bottom: 8px;
                }
                .sp-name {
                  font-family: var(--sp-font-heading);
                  font-size: 28px;
                  font-weight: 700;
                  line-height: 1.1;
                  letter-spacing: -0.02em;
                  margin-bottom: 10px;
                }
                .sp-tagline {
                  font-size: 16px;
                  line-height: 1.5;
                  color: var(--sp-muted);
                  font-style: italic;
                }
                .sp-share-row {
                  width: 100%%;
                  max-width: 640px;
                  display: flex;
                  gap: 10px;
                  flex-wrap: wrap;
                }
                .sp-btn {
                  display: inline-flex;
                  align-items: center;
                  gap: 8px;
                  padding: 10px 18px;
                  border-radius: 999px;
                  font-size: 14px;
                  font-weight: 600;
                  cursor: pointer;
                  border: 1px solid var(--sp-border);
                  background: var(--sp-card);
                  color: var(--sp-fg);
                  text-decoration: none;
                  transition: opacity 0.15s;
                  white-space: nowrap;
                }
                .sp-btn:hover { opacity: 0.75; }
                .sp-btn-primary {
                  background: var(--sp-accent);
                  border-color: transparent;
                  color: var(--sp-on-accent);
                }
                .sp-copy-btn { position: relative; }
                .sp-cta {
                  width: 100%%;
                  max-width: 640px;
                  background: var(--sp-card);
                  border: 1px solid var(--sp-border);
                  border-radius: var(--sp-radius);
                  padding: 28px 24px;
                  text-align: center;
                }
                .sp-cta-heading {
                  font-family: var(--sp-font-heading);
                  font-size: 18px;
                  font-weight: 600;
                  margin-bottom: 8px;
                }
                .sp-cta-sub {
                  font-size: 14px;
                  color: var(--sp-muted);
                  margin-bottom: 20px;
                  line-height: 1.5;
                }
                .sp-cta-link {
                  display: inline-flex;
                  align-items: center;
                  gap: 6px;
                  padding: 12px 24px;
                  background: var(--sp-accent);
                  color: var(--sp-on-accent);
                  border-radius: 999px;
                  font-size: 15px;
                  font-weight: 700;
                  text-decoration: none;
                  transition: opacity 0.15s;
                }
                .sp-cta-link:hover { opacity: 0.85; }
                .sp-watermark {
                  font-size: 12px;
                  color: var(--sp-muted);
                  margin-top: 8px;
                }
                .sp-toast {
                  position: fixed;
                  bottom: 24px;
                  left: 50%%;
                  transform: translateX(-50%%) translateY(80px);
                  background: var(--sp-fg);
                  color: var(--sp-bg);
                  padding: 10px 20px;
                  border-radius: 999px;
                  font-size: 14px;
                  font-weight: 600;
                  opacity: 0;
                  transition: opacity 0.25s, transform 0.25s;
                  pointer-events: none;
                  z-index: 1000;
                }
                .sp-toast.sp-toast-visible {
                  opacity: 1;
                  transform: translateX(-50%%) translateY(0);
                }
              </style>
            </head>
            <body>
              <div class="sp-card">
                <img id="sp-preview-img" class="sp-preview" alt="%s brand preview"
                     src="%s"
                     onerror="this.style.display='none'; document.getElementById('sp-preview-fallback').style.display='flex';">
                <div id="sp-preview-fallback" class="sp-preview-placeholder" style="display:none;">
                  Preview generating…
                </div>
                <div class="sp-info">
                  <div class="sp-badge">%s direction</div>
                  <div class="sp-name">%s</div>
                  %s
                </div>
              </div>

              <div class="sp-share-row">
                <a id="sp-linkedin-btn" class="sp-btn" href="#" target="_blank" rel="noopener noreferrer">
                  <svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
                    <path d="M20.447 20.452h-3.554v-5.569c0-1.328-.027-3.037-1.852-3.037-1.853 0-2.136 1.445-2.136 2.939v5.667H9.351V9h3.414v1.561h.046c.477-.9 1.637-1.85 3.37-1.85 3.601 0 4.267 2.37 4.267 5.455v6.286zM5.337 7.433a2.062 2.062 0 01-2.063-2.065 2.064 2.064 0 112.063 2.065zm1.782 13.019H3.555V9h3.564v11.452zM22.225 0H1.771C.792 0 0 .774 0 1.729v20.542C0 23.227.792 24 1.771 24h20.451C23.2 24 24 23.227 24 22.271V1.729C24 .774 23.2 0 22.222 0h.003z"/>
                  </svg>
                  Share on LinkedIn
                </a>
                <a id="sp-twitter-btn" class="sp-btn" href="#" target="_blank" rel="noopener noreferrer">
                  <svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
                    <path d="M18.244 2.25h3.308l-7.227 8.26 8.502 11.24H16.17l-4.714-6.231-5.401 6.231H2.741l7.73-8.835L1.254 2.25H8.08l4.253 5.622 5.892-5.622zm-1.161 17.52h1.833L7.084 4.126H5.117z"/>
                  </svg>
                  Share on X
                </a>
                <button id="sp-copy-btn" class="sp-btn sp-copy-btn" type="button">
                  <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                    <rect width="14" height="14" x="8" y="8" rx="2" ry="2"/>
                    <path d="M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2"/>
                  </svg>
                  Copy link
                </button>
              </div>

              <div class="sp-cta">
                <div class="sp-cta-heading">Create your own brand identity</div>
                <div class="sp-cta-sub">
                  @@PRODUCT@@ acts as your creative director — conducting discovery,<br>
                  generating three tailored brand directions, and assembling your brand book.
                </div>
                <a class="sp-cta-link" href="/live/get-started">
                  Get started
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                    <path d="M5 12h14M12 5l7 7-7 7"/>
                  </svg>
                </a>
              </div>
              <div class="sp-watermark">Created with @@PRODUCT@@</div>

              <div id="sp-toast" class="sp-toast" role="status" aria-live="polite"></div>

              <script>
                (function () {
                  var pageUrl = window.location.href;
                  var engId   = %s;
                  var dirKey  = %s;
                  var brandNm = %s;
                  var tagline = %s;
                  var dirLbl  = %s;

                  // LinkedIn share
                  var liBtn = document.getElementById('sp-linkedin-btn');
                  if (liBtn) {
                    liBtn.href = 'https://www.linkedin.com/sharing/share-offsite/?url=' + encodeURIComponent(pageUrl);
                  }

                  // Twitter/X share
                  var tweetText = (tagline ? '\\u201c' + tagline + '\\u201d \\u2014 ' : '')
                    + brandNm + '\\u2019s ' + dirLbl + ' brand direction';
                  var xBtn = document.getElementById('sp-twitter-btn');
                  if (xBtn) {
                    xBtn.href = 'https://twitter.com/intent/tweet?text=' + encodeURIComponent(tweetText)
                      + '&url=' + encodeURIComponent(pageUrl);
                  }

                  // Copy link
                  var copyBtn = document.getElementById('sp-copy-btn');
                  if (copyBtn) {
                    copyBtn.onclick = function () {
                      var toast = document.getElementById('sp-toast');
                      function showToast(msg) {
                        toast.textContent = msg;
                        toast.classList.add('sp-toast-visible');
                        setTimeout(function () {
                          toast.classList.remove('sp-toast-visible');
                        }, 2200);
                      }
                      if (navigator.clipboard) {
                        navigator.clipboard.writeText(pageUrl).then(
                          function () { showToast('Link copied!'); },
                          function () { fallback(); showToast('Link copied!'); }
                        );
                      } else {
                        fallback();
                        showToast('Link copied!');
                      }
                    };
                  }

                  function fallback() {
                    var ta = document.createElement('textarea');
                    ta.value = pageUrl;
                    ta.style.position = 'fixed';
                    ta.style.opacity = '0';
                    document.body.appendChild(ta);
                    ta.focus(); ta.select();
                    try { document.execCommand('copy'); } catch (_) {}
                    ta.remove();
                  }
                })();
              </script>
            </body>
            </html>
            """
            .replace("@@FONT_IMPORT@@", fontImport(brand))
            .replace("@@BRAND_CSS@@", brandCss(brand))
            .replace("@@PRODUCT@@", product.replace("%", "%%"));
        return template.formatted(
            ogTitle,                                 // <title>
            ogTitle,                                 // og:title
            ogDesc,                                  // og:description
            safeAbsThumb,                            // og:image (absolute)
            ogTitle,                                 // twitter:title
            ogDesc,                                  // twitter:description
            safeAbsThumb,                            // twitter:image (absolute)
            safeName,                                // img alt
            safeThumb,                               // img src
            safeDir,                                 // badge text
            safeName,                                // brand name
            safeTag.isEmpty() ? "" : "<div class=\"sp-tagline\">&ldquo;" + safeTag + "&rdquo;</div>",
            jsStr(engagementId),                     // JS engId
            jsStr(directionKey),                     // JS dirKey
            jsStr(brandName),                        // JS brandNm
            jsStr(tagline),                          // JS tagline
            jsStr(directionLabel)                    // JS dirLbl
        );
    }

    /** Google Fonts import for the brand's fonts, only for families on the allowlist. */
    static String fontImport(ClientBrand brand) {
        if (brand == null) return "";
        Set<String> families = new TreeSet<>();
        String h = ThemeVariantBuilder.knownFont(brand.headingFont());
        String b = ThemeVariantBuilder.knownFont(brand.bodyFont());
        if (h != null) families.add(h);
        if (b != null) families.add(b);
        if (families.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("@import url('https://fonts.googleapis.com/css2?");
        families.forEach(f -> sb.append("family=").append(f.replace(' ', '+')).append("&"));
        return sb.append("display=swap');").toString();
    }

    /**
     * A {@code :root} override block placing the brand on the page's custom properties. Colours apply
     * only as a set that passes WCAG AA (4.5:1); otherwise the neutral defaults stay.
     */
    static String brandCss(ClientBrand brand) {
        if (brand == null) return "";
        StringBuilder css = new StringBuilder();
        String h = ThemeVariantBuilder.knownFont(brand.headingFont());
        String b = ThemeVariantBuilder.knownFont(brand.bodyFont());
        if (b != null) css.append("  --sp-font-body: '").append(b).append("', system-ui, sans-serif;\n");
        if (h != null) css.append("  --sp-font-heading: '").append(h).append("', system-ui, sans-serif;\n");

        String bg = pick(brand, "neutral");
        String fg = pick(brand, "primary", "secondary");
        if (bg != null && fg != null && ThemeVariantBuilder.contrast(fg, bg) >= AA) {
            css.append("  --sp-bg: ").append(bg).append(";\n");
            css.append("  --sp-card: ").append(bg).append(";\n");
            css.append("  --sp-fg: ").append(fg).append(";\n");
            String muted = mix(fg, bg, 0.75);
            css.append("  --sp-muted: ").append(ThemeVariantBuilder.contrast(muted, bg) >= AA ? muted : fg).append(";\n");
            css.append("  --sp-border: ").append(mix(fg, bg, 0.18)).append(";\n");
            String accent = pick(brand, "accent", "secondary", "primary");
            if (accent == null || ThemeVariantBuilder.contrast(accent, bg) < AA) accent = fg;
            css.append("  --sp-accent: ").append(accent).append(";\n");
            String dark = "#0f0f0f";
            String light = "#ffffff";
            css.append("  --sp-on-accent: ").append(ThemeVariantBuilder.contrast(dark, accent)
                >= ThemeVariantBuilder.contrast(light, accent) ? dark : light).append(";\n");
        }
        return css.length() == 0 ? "" : ":root {\n" + css + "}";
    }

    private static String pick(ClientBrand brand, String... roles) {
        for (String role : roles) {
            for (ClientBrand.Swatch sw : brand.palette()) {
                if (sw != null && sw.hex() != null && HEX.matcher(sw.hex()).matches()
                    && role.equalsIgnoreCase(sw.role())) {
                    return sw.hex().toLowerCase(Locale.ROOT);
                }
            }
        }
        return null;
    }

    /** {@code a} weighted {@code w}, {@code b} the rest, as #rrggbb. */
    private static String mix(String a, String b, double w) {
        int ca = Integer.parseInt(a.substring(1), 16);
        int cb = Integer.parseInt(b.substring(1), 16);
        int out = 0;
        for (int shift = 16; shift >= 0; shift -= 8) {
            int x = (ca >> shift) & 255;
            int y = (cb >> shift) & 255;
            out |= ((int) Math.round(x * w + y * (1 - w)) & 255) << shift;
        }
        return String.format("#%06x", out);
    }

    private static String escape(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    /** Produce a safe JS string literal (single-quoted) from a Java string. */
    private static String jsStr(String s) {
        if (s == null) return "''";
        return "'" + s.replace("\\", "\\\\")
                       .replace("'", "\\'")
                       .replace("\n", "\\n")
                       .replace("\r", "\\r")
                       .replace("</", "<\\/") + "'";
    }
}
