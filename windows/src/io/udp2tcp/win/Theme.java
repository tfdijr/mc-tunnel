package io.udp2tcp.win;

import java.awt.Color;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.util.HashSet;
import java.util.Set;

final class Theme {
    static final Color BG_TOP = new Color(8, 13, 24);
    static final Color BG_BOTTOM = new Color(12, 20, 35);
    static final Color SURFACE = new Color(16, 25, 43);
    static final Color SURFACE_ALT = new Color(20, 31, 52);
    static final Color FIELD = new Color(11, 19, 34);
    static final Color BORDER = new Color(38, 53, 80);
    static final Color BORDER_SOFT = new Color(29, 41, 62);
    static final Color TEXT = new Color(232, 239, 250);
    static final Color MUTED = new Color(139, 157, 186);
    static final Color FAINT = new Color(93, 109, 136);
    static final Color ACCENT = new Color(77, 137, 255);
    static final Color ACCENT_DARK = new Color(45, 92, 210);
    static final Color TEAL = new Color(38, 211, 168);
    static final Color DANGER = new Color(255, 91, 119);
    static final Color WARN = new Color(255, 184, 77);
    static final Color SUCCESS = new Color(61, 220, 151);

    static final String UI_FAMILY = pick("Microsoft YaHei UI", "Microsoft YaHei", "Segoe UI", "SansSerif");
    static final String MONO_FAMILY = pick("Cascadia Mono", "Consolas", "JetBrains Mono", "Monospaced");

    private Theme() {
    }

    static Font font(int style, float size) {
        return new Font(UI_FAMILY, style, Math.round(size));
    }

    static Font mono(int style, float size) {
        return new Font(MONO_FAMILY, style, Math.round(size));
    }

    static Color mix(Color a, Color b, double amount) {
        double p = Math.max(0, Math.min(1, amount));
        return new Color(
                (int) Math.round(a.getRed() * (1 - p) + b.getRed() * p),
                (int) Math.round(a.getGreen() * (1 - p) + b.getGreen() * p),
                (int) Math.round(a.getBlue() * (1 - p) + b.getBlue() * p));
    }

    static Color alpha(Color color, int alpha) {
        return new Color(color.getRed(), color.getGreen(), color.getBlue(), Math.max(0, Math.min(255, alpha)));
    }

    private static String pick(String... families) {
        Set<String> available = new HashSet<String>();
        for (String name : GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()) {
            available.add(name.toLowerCase());
        }
        for (String family : families) {
            if (available.contains(family.toLowerCase())) {
                return family;
            }
        }
        return "SansSerif";
    }
}
