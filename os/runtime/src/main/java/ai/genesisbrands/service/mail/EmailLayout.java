package ai.genesisbrands.service.mail;

import org.springframework.web.util.HtmlUtils;

import java.util.List;

/**
 * The one shared layout for transactional email: a header with the brand name, paragraphs, an optional
 * quoted line and one button, with a plain-text alternative built from the same parts. Tables and inline
 * CSS only, so it holds up in email clients. Colour literals are fine here: this is email, not widget CSS.
 */
public final class EmailLayout {

    private EmailLayout() {}

    /** A rendered message: subject, HTML body and the plain-text alternative. */
    public record Rendered(String subject, String html, String text) {}

    /** What goes into a message. {@code quote}, {@code quoteNote} and the button are optional. */
    public record Content(String brand, String subject, String preheader, String greeting,
                          List<String> paragraphs, String quote, String quoteNote,
                          String buttonLabel, String buttonUrl, String footer) {}

    private static final String INK = "#1f2937";
    private static final String MUTED = "#6b7280";
    private static final String ACCENT = "#111827";
    private static final String PAGE = "#f3f4f6";
    private static final String CARD = "#ffffff";
    private static final String RULE = "#e5e7eb";

    public static Rendered render(Content c) {
        StringBuilder h = new StringBuilder(2048);
        h.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">")
            .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
            .append("<title>").append(esc(c.subject())).append("</title></head>")
            .append("<body style=\"margin:0;padding:0;background:").append(PAGE).append(";\">");
        if (c.preheader() != null && !c.preheader().isBlank()) {
            h.append("<div style=\"display:none;max-height:0;overflow:hidden;opacity:0;\">")
                .append(esc(c.preheader())).append("</div>");
        }
        h.append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"background:")
            .append(PAGE).append(";\"><tr><td align=\"center\" style=\"padding:24px 12px;\">")
            .append("<table role=\"presentation\" width=\"560\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"width:100%;max-width:560px;background:")
            .append(CARD).append(";border:1px solid ").append(RULE).append(";border-radius:8px;\">")
            .append("<tr><td style=\"padding:20px 28px;border-bottom:1px solid ").append(RULE)
            .append(";font-family:Helvetica,Arial,sans-serif;font-size:18px;font-weight:bold;color:").append(ACCENT).append(";\">")
            .append(esc(c.brand())).append("</td></tr>")
            .append("<tr><td style=\"padding:24px 28px;font-family:Helvetica,Arial,sans-serif;font-size:16px;line-height:1.55;color:")
            .append(INK).append(";\">");
        h.append(p(c.greeting()));
        for (String para : c.paragraphs()) h.append(p(para));
        if (c.quote() != null && !c.quote().isBlank()) {
            h.append("<blockquote style=\"margin:0 0 16px;padding:4px 0 4px 14px;border-left:3px solid ").append(ACCENT)
                .append(";font-size:17px;font-style:italic;color:").append(INK).append(";\">&ldquo;")
                .append(esc(c.quote())).append("&rdquo;");
            if (c.quoteNote() != null && !c.quoteNote().isBlank()) {
                h.append(" <span style=\"font-style:normal;font-size:14px;color:").append(MUTED).append(";\">(")
                    .append(esc(c.quoteNote())).append(")</span>");
            }
            h.append("</blockquote>");
        }
        if (c.buttonUrl() != null && !c.buttonUrl().isBlank()) {
            h.append("<table role=\"presentation\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"margin:8px 0 20px;\"><tr>")
                .append("<td bgcolor=\"").append(ACCENT).append("\" style=\"border-radius:6px;\">")
                .append("<a href=\"").append(esc(c.buttonUrl())).append("\" style=\"display:inline-block;padding:12px 22px;font-family:Helvetica,Arial,sans-serif;font-size:16px;font-weight:bold;color:#ffffff;text-decoration:none;\">")
                .append(esc(c.buttonLabel())).append("</a></td></tr></table>")
                .append("<p style=\"margin:0 0 8px;font-size:13px;color:").append(MUTED).append(";\">If the button does not work, copy this link into your browser:<br>")
                .append("<a href=\"").append(esc(c.buttonUrl())).append("\" style=\"color:").append(MUTED).append(";word-break:break-all;\">")
                .append(esc(c.buttonUrl())).append("</a></p>");
        }
        h.append("</td></tr>");
        if (c.footer() != null && !c.footer().isBlank()) {
            h.append("<tr><td style=\"padding:16px 28px;border-top:1px solid ").append(RULE)
                .append(";font-family:Helvetica,Arial,sans-serif;font-size:13px;line-height:1.5;color:").append(MUTED).append(";\">")
                .append(esc(c.footer())).append("</td></tr>");
        }
        h.append("</table></td></tr></table></body></html>");

        StringBuilder t = new StringBuilder();
        t.append(c.greeting()).append("\n\n");
        for (String para : c.paragraphs()) t.append(para).append("\n\n");
        if (c.quote() != null && !c.quote().isBlank()) {
            t.append('"').append(c.quote()).append('"');
            if (c.quoteNote() != null && !c.quoteNote().isBlank()) t.append(" (").append(c.quoteNote()).append(')');
            t.append("\n\n");
        }
        if (c.buttonUrl() != null && !c.buttonUrl().isBlank()) {
            t.append(c.buttonLabel()).append(":\n").append(c.buttonUrl()).append("\n\n");
        }
        if (c.footer() != null && !c.footer().isBlank()) t.append("--\n").append(c.footer()).append('\n');
        return new Rendered(c.subject(), h.toString(), t.toString());
    }

    /** "Hello Maya," or "Hello,". */
    public static String greeting(String name) {
        return name != null && !name.isBlank() ? "Hello " + name.trim() + "," : "Hello,";
    }

    private static String p(String s) {
        return "<p style=\"margin:0 0 16px;\">" + esc(s) + "</p>";
    }

    private static String esc(String s) {
        return HtmlUtils.htmlEscape(s == null ? "" : s);
    }
}
