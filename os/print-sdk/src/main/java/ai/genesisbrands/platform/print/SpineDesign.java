package ai.genesisbrands.platform.print;

/**
 * A book spine as a designer specified it: structured content, never markup. The module that draws
 * the cover file sets it at the partner's exact spine width, so one design serves every book
 * (a thin softcover shows only its colour; a thick hardcover gets the mark, the title and the foot).
 * The text reads top to bottom, the letters' tops towards the front cover.
 *
 * @param background  the spine's colour, {@code #rrggbb}
 * @param ink         the text colour, {@code #rrggbb}
 * @param accent      the colour of the rules, {@code #rrggbb}
 * @param title       the line down the middle (the brand's name, as given)
 * @param titleFamily the Google Fonts family to set the title in, or null for the cover's heading face
 * @param upper       set the title in capitals
 * @param tracking    extra letter spacing for the title, in ems (0 to 0.3)
 * @param mark        the logo for the head of the spine (PNG, in the colour way for the background), or null for none
 * @param foot        a short line at the foot ("Brand book", a year), or null
 * @param footFamily  the Google Fonts family for the foot, or null for the title's
 * @param rules       hairlines between the head, the title and the foot
 */
public record SpineDesign(String background, String ink, String accent, String title, String titleFamily,
                          boolean upper, double tracking, byte[] mark, String foot, String footFamily,
                          boolean rules) {
    public SpineDesign {
        tracking = Math.max(0, Math.min(0.3, tracking));
        if (title != null && title.isBlank()) title = null;
        if (foot != null && foot.isBlank()) foot = null;
    }
}
