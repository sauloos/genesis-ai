package ai.genesisbrands.fulfilment.render;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Joins PNG images left to right, top-aligned, keeping transparency: a folded side from its panels. */
public final class ImageStrip {

    private ImageStrip() {}

    public static byte[] join(List<byte[]> pngs) {
        if (pngs.size() == 1) return pngs.get(0);
        try {
            List<BufferedImage> images = new ArrayList<>();
            int w = 0, h = 0;
            for (byte[] png : pngs) {
                BufferedImage im = ImageIO.read(new ByteArrayInputStream(png));
                if (im == null) throw new IllegalStateException("A panel image could not be read");
                images.add(im);
                w += im.getWidth();
                h = Math.max(h, im.getHeight());
            }
            BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = out.createGraphics();
            int x = 0;
            for (BufferedImage im : images) {
                g.drawImage(im, x, 0, null);
                x += im.getWidth();
            }
            g.dispose();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(w * h);
            ImageIO.write(out, "png", bytes);
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not join the panel images: " + e.getMessage(), e);
        }
    }
}
