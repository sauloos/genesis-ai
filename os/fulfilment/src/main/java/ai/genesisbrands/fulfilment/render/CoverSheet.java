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
 */
public record CoverSheet(BufferedImage image, double pxPerMm, CoverDimensions dims) {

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
