package ai.genesisbrands.platform.print;

/**
 * The size of a book's wraparound cover file for one interior page count, in millimetres. The
 * file is laid out left to right as back face, back hinge, spine, front hinge, front face, with a
 * margin round the whole sheet that folds round the boards (hardcover) or is trimmed off
 * (softcover).
 *
 * @param widthMm     the whole cover file's width: both faces, the hinges, the spine and the margins
 * @param heightMm    the whole cover file's height, the margins included
 * @param spineMm     the spine's width at the centre of the file
 * @param wrapMm      the wrap (or bleed) on each outer edge, the part that folds over or is trimmed
 * @param hingeMm     the joint between the spine and each face (a hardcover's groove), 0 when none
 * @param faceInsetMm how far each visible face sits in from the sheet's outer edges: the wrap plus
 *                    the board's edge on a hardcover, the bleed on a softcover
 */
public record CoverDimensions(double widthMm, double heightMm, double spineMm, double wrapMm,
                              double hingeMm, double faceInsetMm) {
    public CoverDimensions {
        if (!(widthMm > 0) || !(heightMm > 0)) throw new IllegalArgumentException("Cover size must be positive");
        if (spineMm < 0 || wrapMm < 0 || hingeMm < 0 || faceInsetMm < 0)
            throw new IllegalArgumentException("Spine, wrap, hinge and inset cannot be negative");
        if (spineMm + 2 * hingeMm + 2 * faceInsetMm >= widthMm || 2 * faceInsetMm >= heightMm)
            throw new IllegalArgumentException("Cover leaves no room for its faces");
    }

    /** A cover with no hinge whose faces start right after the wrap. */
    public CoverDimensions(double widthMm, double heightMm, double spineMm, double wrapMm) {
        this(widthMm, heightMm, spineMm, wrapMm, 0, wrapMm);
    }

    /** The width of one panel (front or back), its outer wrap and hinge included. */
    public double panelWidthMm() {
        return (widthMm - spineMm) / 2;
    }

    /** The visible width of one face, as the reader sees it on the closed book. */
    public double faceWidthMm() {
        return (widthMm - spineMm - 2 * hingeMm - 2 * faceInsetMm) / 2;
    }

    /** The visible height of one face. */
    public double faceHeightMm() {
        return heightMm - 2 * faceInsetMm;
    }

    /** Where the back face starts, from the sheet's left edge. */
    public double backFaceXMm() {
        return faceInsetMm;
    }

    /** Where the spine starts, from the sheet's left edge. */
    public double spineXMm() {
        return panelWidthMm();
    }

    /** Where the front face starts, from the sheet's left edge. */
    public double frontFaceXMm() {
        return panelWidthMm() + spineMm + hingeMm;
    }
}
