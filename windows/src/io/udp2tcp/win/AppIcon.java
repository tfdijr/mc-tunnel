package io.udp2tcp.win;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

final class AppIcon {
    private AppIcon() {
    }

    static List<Image> createImages() {
        List<Image> images = new ArrayList<Image>();
        int[] sizes = {16, 20, 24, 32, 40, 48, 64, 128, 256};
        for (int size : sizes) {
            images.add(create(size));
        }
        return images;
    }

    static BufferedImage create(int size) {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        int pad = Math.max(1, size / 16);
        int arc = Math.max(6, size / 4);
        g.setPaint(new GradientPaint(0, 0, new Color(79, 141, 255), size, size, new Color(24, 188, 158)));
        g.fillRoundRect(pad, pad, size - pad * 2, size - pad * 2, arc, arc);
        g.setColor(new Color(255, 255, 255, 36));
        g.drawRoundRect(pad, pad, size - pad * 2, size - pad * 2, arc, arc);

        float stroke = Math.max(1.5f, size * 0.075f);
        g.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(Color.WHITE);

        float left = size * 0.24f;
        float right = size * 0.76f;
        float top = size * 0.38f;
        float bottom = size * 0.62f;

        Path2D upper = new Path2D.Float();
        upper.moveTo(left, top);
        upper.lineTo(right, top);
        upper.moveTo(right - size * 0.10f, top - size * 0.10f);
        upper.lineTo(right, top);
        upper.lineTo(right - size * 0.10f, top + size * 0.10f);
        g.draw(upper);

        Path2D lower = new Path2D.Float();
        lower.moveTo(right, bottom);
        lower.lineTo(left, bottom);
        lower.moveTo(left + size * 0.10f, bottom - size * 0.10f);
        lower.lineTo(left, bottom);
        lower.lineTo(left + size * 0.10f, bottom + size * 0.10f);
        g.draw(lower);

        g.dispose();
        return image;
    }
}
