package ai.genesisbrands.platform.print;

/**
 * The size of a book's wraparound cover file for one interior page count, in millimetres. The
 * file is laid out left to right as back panel, spine, front panel; {@code wrapMm} is the margin
 * on every outer edge that folds round the boards (hardcover) or is trimmed off (softcover).
 *
 * @param widthMm  the whole cover file's width: both panels, the spine and the wrap on each side
 * @param heightMm the whole cover file's height, the wrap included
 * @param spineMm  the spine's width at the centre of the file
 * @param wrapMm   the wrap (or bleed) on each outer edge
 */
public record CoverDimensions(double widthMm, double heightMm, double spineMm, double wrapMm) {
    public CoverDimensions {
        if (!(widthMm > 0) || !(heightMm > 0)) throw new IllegalArgumentException("Cover size must be positive");
        if (spineMm < 0 || wrapMm < 0) throw new IllegalArgumentException("Spine and wrap cannot be negative");
        if (spineMm + 2 * wrapMm >= widthMm) throw new IllegalArgumentException("Cover leaves no room for its panels");
    }

    /** The width of one panel (front or back), its outer wrap included. */
    public double panelWidthMm() {
        return (widthMm - spineMm) / 2;
    }
}
