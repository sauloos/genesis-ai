package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.platform.print.CoverDimensions;

import java.awt.image.BufferedImage;

/**
 * A book's wraparound cover file drawn for the screen, with the sizes it was made at, so the
 * pictures of the book show exactly what prints: each face, and the spine with the hinge beside it.
 *
 * @param image    the whole cover file, left to right back, spine, front
 * @param pxPerMm  how many image pixels make a millimetre
 * @param dims     the cover's sizes
 * @param designed true when the spine is the one designed for the brand, false when it was derived
 *                 from the file while the design is still being made (a picture of it is not kept)
 */
public record CoverSheet(BufferedImage image, double pxPerMm, CoverDimensions dims, boolean designed) {

    public CoverSheet(BufferedImage image, double pxPerMm, CoverDimensions dims) {
        this(image, pxPerMm, dims, false);
    }

    /** The front cover as it shows on the closed book. */
    public BufferedImage frontFace() {
        return crop(dims.frontFaceXMm(), dims.faceWidthMm());
    }

    /** The back cover as it shows on the closed book. */
    public BufferedImage backFace() {
        return crop(dims.backFaceXMm(), dims.faceWidthMm());
    }

    /** The spine and the hinge next to the front cover, as seen with the front: spine on the left. */
    public BufferedImage frontSpine() {
        return crop(dims.spineXMm(), dims.spineMm() + dims.hingeMm());
    }

    /** The hinge next to the back cover and the spine, as seen with the back: spine on the right. */
    public BufferedImage backSpine() {
        return crop(dims.spineXMm() - dims.hingeMm(), dims.spineMm() + dims.hingeMm());
    }

    /**
     * The strip beside the front face as a front view of the closed book shows it: the hinge on a
     * hardcover (its spine faces away from the camera), the spine on a cover without one.
     */
    public BufferedImage frontEdge() {
        return dims.hingeMm() > 0 ? crop(dims.spineXMm() + dims.spineMm(), dims.hingeMm()) : frontSpine();
    }

    /** As above beside the back face: the back hinge on a hardcover, the spine otherwise. */
    public BufferedImage backEdge() {
        return dims.hingeMm() > 0 ? crop(dims.spineXMm() - dims.hingeMm(), dims.hingeMm()) : backSpine();
    }

    private BufferedImage crop(double xMm, double wMm) {
        int x = clamp((int) Math.round(xMm * pxPerMm), image.getWidth() - 1);
        int y = clamp((int) Math.round(dims.faceInsetMm() * pxPerMm), image.getHeight() - 1);
        int w = Math.max(1, Math.min((int) Math.round(wMm * pxPerMm), image.getWidth() - x));
        int h = Math.max(1, Math.min((int) Math.round(dims.faceHeightMm() * pxPerMm), image.getHeight() - y));
        return image.getSubimage(x, y, w, h);
    }

    private static int clamp(int v, int max) {
        return Math.max(0, Math.min(v, max));
    }
}
