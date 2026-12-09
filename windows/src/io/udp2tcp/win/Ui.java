package io.udp2tcp.win;

import io.udp2tcp.core.LogLevel;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextPane;
import javax.swing.KeyStroke;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.basic.BasicScrollBarUI;
import javax.swing.text.AbstractDocument;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.DocumentFilter;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.Locale;

final class Ui {
    private Ui() {
    }

    static JLabel label(String text, Font font, Color color) {
        JLabel label = new JLabel(text);
        label.setFont(font);
        label.setForeground(color);
        return label;
    }

    static JPanel transparent(LayoutManager layout) {
        JPanel panel = new JPanel(layout);
        panel.setOpaque(false);
        return panel;
    }

    static Component gap(int width, int height) {
        return Box.createRigidArea(new Dimension(width, height));
    }

    static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double value = bytes / 1024.0;
        if (value < 1024) {
            return String.format(Locale.US, value < 10 ? "%.1f KB" : "%.0f KB", value);
        }
        value /= 1024.0;
        if (value < 1024) {
            return String.format(Locale.US, value < 10 ? "%.1f MB" : "%.0f MB", value);
        }
        value /= 1024.0;
        return String.format(Locale.US, "%.1f GB", value);
    }

    static String formatRate(double bytesPerSecond) {
        if (bytesPerSecond < 1) {
            return "0 B/s";
        }
        return formatBytes(Math.round(bytesPerSecond)) + "/s";
    }

    static String formatUptime(long millis) {
        long totalSeconds = Math.max(0, millis / 1000);
        long days = totalSeconds / 86400;
        long hours = (totalSeconds % 86400) / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        if (days > 0) {
            return String.format(Locale.US, "%dd %02d:%02d", days, hours, minutes);
        }
        return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
    }

    static String localIpv4() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            for (NetworkInterface network : Collections.list(interfaces)) {
                if (!network.isUp() || network.isLoopback() || network.isVirtual()) {
                    continue;
                }
                for (InetAddress address : Collections.list(network.getInetAddresses())) {
                    if (address instanceof Inet4Address && !address.isLoopbackAddress()
                            && !address.isLinkLocalAddress()) {
                        return address.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
            // fall through
        }
        return "127.0.0.1";
    }

    static void copyToClipboard(String text) {
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(text), null);
        } catch (Exception ignored) {
            // best effort
        }
    }

    static Color stateColor(io.udp2tcp.core.TunnelState state) {
        switch (state) {
            case CONNECTED: return Theme.SUCCESS;
            case WAITING: return Theme.WARN;
            case STARTING:
            case STOPPING: return Theme.ACCENT;
            case ERROR: return Theme.DANGER;
            default: return Theme.FAINT;
        }
    }
}

class RoundedPanel extends JPanel {
    private Color fill;
    private Color border;
    private int radius;

    RoundedPanel(LayoutManager layout, Color fill, Color border, int radius) {
        super(layout);
        this.fill = fill;
        this.border = border;
        this.radius = radius;
        setOpaque(false);
    }

    void setFill(Color fill) {
        this.fill = fill;
        repaint();
    }

    void setBorderColor(Color border) {
        this.border = border;
        repaint();
    }

    void setRadius(int radius) {
        this.radius = radius;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        int width = getWidth();
        int height = getHeight();
        if (width <= 1 || height <= 1) {
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        if (fill != null) {
            g2.setColor(fill);
            g2.fillRoundRect(0, 0, width - 1, height - 1, radius, radius);
        }
        if (border != null) {
            g2.setColor(border);
            g2.drawRoundRect(0, 0, width - 1, height - 1, radius, radius);
        }
        g2.dispose();
    }
}

class GradientButton extends JComponent {
    private String text = "";
    private Color colorA = Theme.ACCENT;
    private Color colorB = Theme.ACCENT_DARK;
    private boolean hover;
    private int radius = 12;
    private final Runnable action;
    private boolean busy;

    GradientButton(String text, Runnable action) {
        this.text = text;
        this.action = action;
        setFont(Theme.font(Font.BOLD, 14));
        setForeground(Color.WHITE);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setFocusable(true);
        setPreferredSize(new Dimension(200, 50));
        setMinimumSize(new Dimension(100, 50));
        setMaximumSize(new Dimension(Integer.MAX_VALUE, 50));
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                hover = true;
                repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hover = false;
                repaint();
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (isEnabled() && SwingUtilities.isLeftMouseButton(e)) {
                    GradientButton.this.action.run();
                }
            }
        });
        addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if ((e.getKeyCode() == KeyEvent.VK_SPACE || e.getKeyCode() == KeyEvent.VK_ENTER)
                        && isEnabled()) {
                    GradientButton.this.action.run();
                }
            }
        });
    }

    void setText(String text) {
        this.text = text;
        repaint();
    }

    void setColors(Color a, Color b) {
        this.colorA = a;
        this.colorB = b;
        repaint();
    }

    void setBusy(boolean busy) {
        this.busy = busy;
        setEnabled(!busy);
        repaint();
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setCursor(enabled ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int width = getWidth();
        int height = getHeight();
        Color a = colorA;
        Color b = colorB;
        if (!isEnabled()) {
            a = Theme.mix(a, Theme.SURFACE_ALT, 0.66);
            b = Theme.mix(b, Theme.SURFACE_ALT, 0.66);
        } else if (hover) {
            a = Theme.mix(a, Color.WHITE, 0.10);
            b = Theme.mix(b, Color.WHITE, 0.07);
        }
        g2.setColor(new Color(0, 0, 0, 60));
        g2.fillRoundRect(0, 3, width - 1, height - 2, radius, radius);
        g2.setPaint(new GradientPaint(0, 0, a, width, height, b));
        g2.fillRoundRect(0, 0, width - 1, height - 3, radius, radius);
        g2.setColor(new Color(255, 255, 255, 34));
        g2.drawLine(radius / 2, 1, width - radius / 2, 1);

        if (isFocusOwner()) {
            g2.setColor(new Color(120, 175, 255, 120));
            g2.setStroke(new BasicStroke(2f));
            g2.drawRoundRect(1, 1, width - 3, height - 5, radius, radius);
        }

        g2.setFont(getFont());
        FontMetrics metrics = g2.getFontMetrics();
        int textWidth = metrics.stringWidth(text);
        int x = (width - textWidth) / 2;
        int y = (height - 3 - metrics.getHeight()) / 2 + metrics.getAscent();
        g2.setColor(isEnabled() ? Color.WHITE : new Color(255, 255, 255, 125));
        g2.drawString(text, x, y);
        g2.dispose();
    }
}

class ModeSwitch extends JComponent {
    interface Listener {
        void onModeChanged(int index);
    }

    private int selected;
    private Listener listener;
    private boolean hover;
    private final String[] labels;

    ModeSwitch(int selected) {
        this(selected, "服务端", "客户端");
    }

    ModeSwitch(int selected, String left, String right) {
        this.selected = selected;
        this.labels = new String[]{left, right};
        setPreferredSize(new Dimension(360, 46));
        setMinimumSize(new Dimension(200, 46));
        setMaximumSize(new Dimension(Integer.MAX_VALUE, 46));
        setFocusable(true);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (!isEnabled()) {
                    return;
                }
                select(e.getX() < getWidth() / 2 ? 0 : 1, true);
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                hover = true;
                repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hover = false;
                repaint();
            }
        });
        addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (!isEnabled()) {
                    return;
                }
                if (e.getKeyCode() == KeyEvent.VK_LEFT) {
                    select(0, true);
                } else if (e.getKeyCode() == KeyEvent.VK_RIGHT) {
                    select(1, true);
                } else if (e.getKeyCode() == KeyEvent.VK_SPACE || e.getKeyCode() == KeyEvent.VK_ENTER) {
                    select(1 - selected, true);
                }
            }
        });
    }

    void setListener(Listener listener) {
        this.listener = listener;
    }

    int selected() {
        return selected;
    }

    void select(int index, boolean notify) {
        int next = index == 0 ? 0 : 1;
        if (next == selected) {
            return;
        }
        selected = next;
        repaint();
        if (notify && listener != null) {
            listener.onModeChanged(selected);
        }
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setCursor(enabled ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int width = getWidth();
        int height = getHeight();
        g2.setColor(Theme.FIELD);
        g2.fillRoundRect(0, 0, width - 1, height - 1, 13, 13);
        g2.setColor(Theme.BORDER_SOFT);
        g2.drawRoundRect(0, 0, width - 1, height - 1, 13, 13);

        int half = width / 2;
        int x = selected == 0 ? 4 : half + 1;
        int pillWidth = half - 5;
        Color a = isEnabled() ? Theme.ACCENT : Theme.ACCENT_DARK;
        Color b = isEnabled() ? Theme.ACCENT_DARK : Theme.mix(Theme.ACCENT_DARK, Theme.SURFACE_ALT, 0.6);
        g2.setPaint(new GradientPaint(x, 0, a, x + pillWidth, height, b));
        g2.fillRoundRect(x, 4, pillWidth, height - 9, 10, 10);

        g2.setFont(Theme.font(Font.BOLD, 13));
        FontMetrics metrics = g2.getFontMetrics();
        for (int i = 0; i < 2; i++) {
            String text = labels[i];
            int textX = i * half + (half - metrics.stringWidth(text)) / 2;
            int textY = (height - metrics.getHeight()) / 2 + metrics.getAscent();
            g2.setColor(i == selected ? Color.WHITE
                    : (isEnabled() ? (hover ? Theme.TEXT : Theme.MUTED) : Theme.FAINT));
            g2.drawString(text, textX, textY);
        }
        if (isFocusOwner()) {
            g2.setColor(new Color(120, 175, 255, 110));
            g2.drawRoundRect(1, 1, width - 3, height - 3, 12, 12);
        }
        g2.dispose();
    }
}

class HintTextField extends javax.swing.JTextField {
    private String hint = "";
    private boolean focused;

    HintTextField(String hint) {
        this.hint = hint == null ? "" : hint;
        setOpaque(false);
        setBorder(new EmptyBorder(10, 12, 10, 12));
        setBackground(Theme.FIELD);
        setForeground(Theme.TEXT);
        setCaretColor(Theme.TEAL);
        setSelectionColor(new Color(77, 137, 255, 95));
        setSelectedTextColor(Theme.TEXT);
        setDisabledTextColor(Theme.FAINT);
        setFont(Theme.font(Font.PLAIN, 14));
        addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                focused = true;
                repaint();
            }

            @Override
            public void focusLost(FocusEvent e) {
                focused = false;
                repaint();
            }
        });
    }

    void setHint(String hint) {
        this.hint = hint == null ? "" : hint;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        paintFieldBackground(g, this, focused, isEnabled());
        super.paintComponent(g);
        if (getText().isEmpty() && !focused && !hint.isEmpty()) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                    RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setFont(getFont());
            g2.setColor(Theme.FAINT);
            Insets insets = getInsets();
            FontMetrics metrics = g2.getFontMetrics();
            int y = (getHeight() - metrics.getHeight()) / 2 + metrics.getAscent();
            g2.drawString(hint, insets.left, y);
            g2.dispose();
        }
    }

    static void paintFieldBackground(Graphics g, JComponent field, boolean focused, boolean enabled) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int width = field.getWidth();
        int height = field.getHeight();
        g2.setColor(enabled ? Theme.FIELD : Theme.mix(Theme.FIELD, Theme.BG_TOP, 0.35));
        g2.fillRoundRect(0, 0, width - 1, height - 1, 11, 11);
        g2.setColor(focused ? new Color(77, 137, 255, 190) : Theme.BORDER);
        g2.drawRoundRect(0, 0, width - 1, height - 1, 11, 11);
        g2.dispose();
    }

    static void paintHint(Graphics g, JComponent field, String text, boolean focused, boolean empty) {
        if (!empty || focused || text == null || text.isEmpty()) {
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setFont(field.getFont());
        g2.setColor(Theme.FAINT);
        Insets insets = field.getInsets();
        FontMetrics metrics = g2.getFontMetrics();
        int y = (field.getHeight() - metrics.getHeight()) / 2 + metrics.getAscent();
        g2.drawString(text, insets.left, y);
        g2.dispose();
    }
}

class HintPasswordField extends javax.swing.JPasswordField {
    private String hint = "";
    private boolean focused;

    HintPasswordField(String hint) {
        this.hint = hint == null ? "" : hint;
        setOpaque(false);
        setBorder(new EmptyBorder(10, 12, 10, 12));
        setBackground(Theme.FIELD);
        setForeground(Theme.TEXT);
        setCaretColor(Theme.TEAL);
        setSelectionColor(new Color(77, 137, 255, 95));
        setSelectedTextColor(Theme.TEXT);
        setDisabledTextColor(Theme.FAINT);
        setEchoChar('\u25CF');
        setFont(Theme.font(Font.PLAIN, 14));
        addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                focused = true;
                repaint();
            }

            @Override
            public void focusLost(FocusEvent e) {
                focused = false;
                repaint();
            }
        });
    }

    @Override
    protected void paintComponent(Graphics g) {
        HintTextField.paintFieldBackground(g, this, focused, isEnabled());
        super.paintComponent(g);
        boolean empty = getPassword() == null || getPassword().length == 0;
        HintTextField.paintHint(g, this, hint, focused, empty);
    }
}

class PortField extends HintTextField {
    PortField(String hint, String value) {
        super(hint);
        setText(value);
        ((AbstractDocument) getDocument()).setDocumentFilter(new DocumentFilter() {
            @Override
            public void insertString(FilterBypass fb, int offset, String string, AttributeSet attr)
                    throws BadLocationException {
                replace(fb, offset, 0, string, attr);
            }

            @Override
            public void replace(FilterBypass fb, int offset, int length, String text, AttributeSet attrs)
                    throws BadLocationException {
                String current = fb.getDocument().getText(0, fb.getDocument().getLength());
                String insert = text == null ? "" : text;
                String next = current.substring(0, offset) + insert + current.substring(offset + length);
                if (next.matches("\\d{0,5}")) {
                    super.replace(fb, offset, length, insert, attrs);
                }
            }
        });
    }
}

class StatusPill extends JComponent {
    private String text = "未启动";
    private Color color = Theme.FAINT;

    StatusPill() {
        setFont(Theme.font(Font.BOLD, 12));
        setPreferredSize(new Dimension(104, 32));
    }

    void setState(String text, Color color) {
        this.text = text;
        this.color = color;
        revalidate();
        repaint();
    }

    @Override
    public Dimension getPreferredSize() {
        FontMetrics metrics = getFontMetrics(getFont());
        return new Dimension(Math.max(94, metrics.stringWidth(text) + 40), 32);
    }

    @Override
    public Dimension getMaximumSize() {
        return getPreferredSize();
    }

    @Override
    public Dimension getMinimumSize() {
        return getPreferredSize();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int width = getWidth();
        int height = getHeight();
        g2.setColor(Theme.alpha(color, 26));
        g2.fillRoundRect(0, 0, width - 1, height - 1, height, height);
        g2.setColor(Theme.alpha(color, 80));
        g2.drawRoundRect(0, 0, width - 1, height - 1, height, height);
        g2.setColor(color);
        g2.fillOval(13, height / 2 - 4, 8, 8);
        g2.setColor(Theme.alpha(color, 60));
        g2.fillOval(10, height / 2 - 7, 14, 14);
        g2.setColor(color);
        g2.fillOval(13, height / 2 - 4, 8, 8);
        g2.setFont(getFont());
        FontMetrics metrics = g2.getFontMetrics();
        g2.setColor(Theme.mix(color, Color.WHITE, 0.35));
        g2.drawString(text, 29, (height - metrics.getHeight()) / 2 + metrics.getAscent());
        g2.dispose();
    }
}

class Chip extends JComponent {
    private String text;
    private Color accent;

    Chip(String text, Color accent) {
        this.text = text;
        this.accent = accent;
        setFont(Theme.font(Font.PLAIN, 11));
        setPreferredSize(new Dimension(160, 26));
    }

    void setText(String text) {
        this.text = text;
        revalidate();
        repaint();
    }

    void setAccent(Color accent) {
        this.accent = accent;
        repaint();
    }

    @Override
    public Dimension getPreferredSize() {
        FontMetrics metrics = getFontMetrics(getFont());
        return new Dimension(metrics.stringWidth(text) + 30, 26);
    }

    @Override
    public Dimension getMaximumSize() {
        return getPreferredSize();
    }

    @Override
    public Dimension getMinimumSize() {
        return getPreferredSize();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int width = getWidth();
        int height = getHeight();
        g2.setColor(Theme.SURFACE_ALT);
        g2.fillRoundRect(0, 0, width - 1, height - 1, 8, 8);
        g2.setColor(Theme.BORDER_SOFT);
        g2.drawRoundRect(0, 0, width - 1, height - 1, 8, 8);
        g2.setColor(accent);
        g2.fillOval(10, height / 2 - 3, 6, 6);
        g2.setFont(getFont());
        FontMetrics metrics = g2.getFontMetrics();
        g2.setColor(Theme.MUTED);
        g2.drawString(text, 22, (height - metrics.getHeight()) / 2 + metrics.getAscent());
        g2.dispose();
    }
}

class SectionLabel extends JLabel {
    SectionLabel(String text) {
        super(text);
        setFont(Theme.font(Font.BOLD, 13));
        setForeground(Theme.TEXT);
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 3, 0, 0, Theme.ACCENT),
                new EmptyBorder(0, 9, 0, 0)));
    }
}

class StatCard extends RoundedPanel {
    private final JLabel valueLabel;
    private final JLabel subLabel;
    private final Dot dot;
    private Color accent;

    StatCard(String title, Color accent) {
        super(null, Theme.SURFACE_ALT, Theme.BORDER_SOFT, 12);
        this.accent = accent;
        setLayout(new BorderLayout());
        setBorder(new EmptyBorder(13, 14, 12, 14));

        JPanel body = Ui.transparent(null);
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        add(body, BorderLayout.CENTER);

        JPanel head = Ui.transparent(null);
        head.setLayout(new BoxLayout(head, BoxLayout.X_AXIS));
        dot = new Dot(7, accent);
        head.add(dot);
        head.add(Ui.gap(7, 0));
        head.add(Ui.label(title, Theme.font(Font.PLAIN, 11), Theme.MUTED));
        head.add(Box.createHorizontalGlue());
        head.setMaximumSize(new Dimension(Integer.MAX_VALUE, 16));
        head.setAlignmentX(Component.LEFT_ALIGNMENT);
        body.add(head);
        body.add(Ui.gap(0, 9));

        valueLabel = Ui.label("0 B/s", Theme.font(Font.BOLD, 18), Theme.TEXT);
        valueLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        valueLabel.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
        valueLabel.setMinimumSize(new Dimension(100, 26));
        body.add(valueLabel);
        body.add(Ui.gap(0, 2));

        subLabel = Ui.label("累计 0 B", Theme.font(Font.PLAIN, 10), Theme.FAINT);
        subLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        subLabel.setMaximumSize(new Dimension(Integer.MAX_VALUE, 16));
        subLabel.setMinimumSize(new Dimension(100, 16));
        body.add(subLabel);
    }

    void setValue(String value, String sub) {
        valueLabel.setText(value);
        subLabel.setText(sub);
    }

    void setValueFont(Font font) {
        valueLabel.setFont(font);
    }

    void setAccent(Color accent) {
        this.accent = accent;
        dot.setColor(accent);
    }
}

class Dot extends JComponent {
    private Color color;
    private final int size;

    Dot(int size, Color color) {
        this.size = size;
        this.color = color;
        setPreferredSize(new Dimension(size, size));
        setMinimumSize(new Dimension(size, size));
        setMaximumSize(new Dimension(size, size));
    }

    void setColor(Color color) {
        this.color = color;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int x = (getWidth() - size) / 2;
        int y = (getHeight() - size) / 2;
        g2.setColor(Theme.alpha(color, 45));
        g2.fillOval(x - 3, y - 3, size + 6, size + 6);
        g2.setColor(color);
        g2.fillOval(x, y, size, size);
        g2.dispose();
    }
}

class TunnelGraphic extends JComponent {
    private boolean active;
    private boolean encrypted;
    private double phase;

    TunnelGraphic() {
        setPreferredSize(new Dimension(210, 112));
        setMinimumSize(new Dimension(170, 100));
    }

    void setState(boolean active, boolean encrypted) {
        this.active = active;
        this.encrypted = encrypted;
        repaint();
    }

    void tick() {
        if (active) {
            phase += 0.012;
            if (phase > 1) {
                phase -= 1;
            }
            repaint();
        }
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        int leftX = 18;
        int rightX = Math.max(126, getWidth() - 78);
        int top = 25;
        int tile = 58;
        Color tileFill = Theme.mix(Theme.SURFACE_ALT, Theme.BG_TOP, active ? 0.05 : 0.35);
        Color tileBorder = active ? Theme.alpha(Theme.ACCENT, 95) : Theme.BORDER_SOFT;

        drawTile(g2, leftX, top, tile, tileFill, tileBorder, "UDP", "本地");
        drawTile(g2, rightX, top, tile, tileFill, tileBorder, "TCP", "隧道");

        int startX = leftX + tile + 8;
        int endX = rightX - 8;
        int midY = top + tile / 2;
        BasicStroke dash = new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND,
                10, new float[]{4, 5}, (float) (phase * 18));
        g2.setStroke(dash);
        g2.setColor(active ? Theme.alpha(Theme.ACCENT, 130) : Theme.BORDER);
        g2.drawLine(startX, midY, endX, midY);
        g2.setStroke(new BasicStroke(1.5f));
        g2.setColor(active ? Theme.alpha(Theme.TEAL, 120) : Theme.BORDER_SOFT);
        g2.drawLine(startX, midY + 8, endX, midY + 8);

        g2.setColor(active ? Theme.alpha(Theme.ACCENT, 150) : Theme.BORDER);
        g2.fillPolygon(new int[]{endX - 2, endX - 7, endX - 7}, new int[]{midY, midY - 4, midY + 4}, 3);
        g2.setColor(active ? Theme.alpha(Theme.TEAL, 150) : Theme.BORDER_SOFT);
        g2.fillPolygon(new int[]{startX + 2, startX + 7, startX + 7},
                new int[]{midY + 8, midY + 4, midY + 12}, 3);

        if (active) {
            for (int i = 0; i < 3; i++) {
                double position = (phase + i / 3.0) % 1.0;
                int x = (int) Math.round(startX + (endX - startX) * position);
                g2.setColor(i == 0 ? Theme.TEAL : Theme.ACCENT);
                g2.fillOval(x - 3, midY - 3, 6, 6);
                g2.setColor(Theme.alpha(i == 0 ? Theme.TEAL : Theme.ACCENT, 45));
                g2.fillOval(x - 6, midY - 6, 12, 12);
            }
        }

        g2.setFont(Theme.font(Font.BOLD, 10));
        FontMetrics metrics = g2.getFontMetrics();
        String caption = active ? "双向转发中" : "等待启动";
        g2.setColor(active ? Theme.TEAL : Theme.FAINT);
        g2.drawString(caption, (getWidth() - metrics.stringWidth(caption)) / 2, top + tile + 22);

        if (encrypted) {
            String lock = "AES-256";
            int width = metrics.stringWidth(lock) + 14;
            int x = (getWidth() - width) / 2;
            g2.setColor(Theme.alpha(Theme.TEAL, 20));
            g2.fillRoundRect(x, top + tile + 30, width, 17, 8, 8);
            g2.setColor(Theme.alpha(Theme.TEAL, 110));
            g2.drawRoundRect(x, top + tile + 30, width, 17, 8, 8);
            g2.setColor(Theme.TEAL);
            g2.drawString(lock, x + 7, top + tile + 42);
        }
        g2.dispose();
    }

    private void drawTile(Graphics2D g2, int x, int y, int size, Color fill, Color border,
                          String title, String subtitle) {
        g2.setColor(fill);
        g2.fillRoundRect(x, y, size, size, 15, 15);
        g2.setColor(border);
        g2.drawRoundRect(x, y, size, size, 15, 15);
        g2.setFont(Theme.font(Font.BOLD, 13));
        FontMetrics metrics = g2.getFontMetrics();
        g2.setColor(Theme.TEXT);
        g2.drawString(title, x + (size - metrics.stringWidth(title)) / 2, y + 27);
        g2.setFont(Theme.font(Font.PLAIN, 9));
        metrics = g2.getFontMetrics();
        g2.setColor(Theme.FAINT);
        g2.drawString(subtitle, x + (size - metrics.stringWidth(subtitle)) / 2, y + 42);
    }
}

class FlatButton extends JComponent {
    private String text;
    private final Runnable action;
    private boolean hover;
    private boolean toggled;
    private int height = 30;

    FlatButton(String text, Runnable action) {
        this.text = text;
        this.action = action;
        setFont(Theme.font(Font.PLAIN, 11));
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setFocusable(true);
        setPreferredSize(new Dimension(58, 30));
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                hover = true;
                repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hover = false;
                repaint();
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (isEnabled() && SwingUtilities.isLeftMouseButton(e)) {
                    FlatButton.this.action.run();
                }
            }
        });
    }

    void setText(String text) {
        this.text = text;
        revalidate();
        repaint();
    }

    void setToggled(boolean toggled) {
        this.toggled = toggled;
        repaint();
    }

    boolean isToggled() {
        return toggled;
    }

    void setHeight(int height) {
        this.height = height;
        setPreferredSize(new Dimension(getPreferredSize().width, height));
    }

    @Override
    public Dimension getPreferredSize() {
        FontMetrics metrics = getFontMetrics(getFont());
        return new Dimension(Math.max(46, metrics.stringWidth(text) + 22), height);
    }

    @Override
    public Dimension getMaximumSize() {
        return getPreferredSize();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int width = getWidth();
        int h = getHeight();
        Color fill = toggled ? Theme.alpha(Theme.ACCENT, 55)
                : (hover ? Theme.SURFACE_ALT : Theme.mix(Theme.SURFACE_ALT, Theme.BG_TOP, 0.22));
        g2.setColor(fill);
        g2.fillRoundRect(0, 0, width - 1, h - 1, 9, 9);
        g2.setColor(hover ? Theme.alpha(Theme.ACCENT, 100) : Theme.BORDER_SOFT);
        g2.drawRoundRect(0, 0, width - 1, h - 1, 9, 9);
        g2.setFont(getFont());
        FontMetrics metrics = g2.getFontMetrics();
        g2.setColor(isEnabled() ? (toggled ? Theme.TEXT : Theme.MUTED) : Theme.FAINT);
        g2.drawString(text, (width - metrics.stringWidth(text)) / 2,
                (h - metrics.getHeight()) / 2 + metrics.getAscent());
        g2.dispose();
    }
}

class LogView extends JPanel {
    private static final int MAX_LINES = 400;
    private final JTextPane textPane = new JTextPane();
    private final StyledDocument document;
    private final SimpleAttributeSet timeStyle;
    private final SimpleAttributeSet infoStyle;
    private final SimpleAttributeSet successStyle;
    private final SimpleAttributeSet warnStyle;
    private final SimpleAttributeSet errorStyle;
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private final JScrollPane scrollPane;

    LogView() {
        super(new BorderLayout());
        setOpaque(false);
        textPane.setEditable(false);
        textPane.setFocusable(false);
        textPane.setOpaque(false);
        textPane.setBorder(new EmptyBorder(10, 12, 10, 12));
        textPane.setFont(Theme.mono(Font.PLAIN, 12));
        textPane.setForeground(Theme.TEXT);
        textPane.setCaretColor(Theme.TEAL);

        document = textPane.getStyledDocument();
        timeStyle = style(new Color(104, 122, 150), false);
        infoStyle = style(new Color(194, 207, 226), false);
        successStyle = style(Theme.SUCCESS, false);
        warnStyle = style(Theme.WARN, false);
        errorStyle = style(Theme.DANGER, false);

        scrollPane = new JScrollPane(textPane);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        scrollPane.setOpaque(false);
        scrollPane.getViewport().setOpaque(false);
        scrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scrollPane.getVerticalScrollBar().setUnitIncrement(18);
        scrollPane.getVerticalScrollBar().setPreferredSize(new Dimension(8, 0));
        scrollPane.getVerticalScrollBar().setUI(new ModernScrollBarUI());
        add(scrollPane, BorderLayout.CENTER);
    }

    private SimpleAttributeSet style(Color color, boolean bold) {
        SimpleAttributeSet style = new SimpleAttributeSet();
        StyleConstants.setForeground(style, color);
        StyleConstants.setFontFamily(style, Theme.MONO_FAMILY);
        StyleConstants.setFontSize(style, 12);
        StyleConstants.setBold(style, bold);
        return style;
    }

    void append(final LogLevel level, final String message) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(new Runnable() {
                @Override
                public void run() {
                    append(level, message);
                }
            });
            return;
        }
        try {
            document.insertString(document.getLength(), timeFormat.format(new Date()) + "  ", timeStyle);
            String tag;
            SimpleAttributeSet messageStyle;
            switch (level) {
                case SUCCESS:
                    tag = "OK   ";
                    messageStyle = successStyle;
                    break;
                case WARN:
                    tag = "WARN ";
                    messageStyle = warnStyle;
                    break;
                case ERROR:
                    tag = "ERR  ";
                    messageStyle = errorStyle;
                    break;
                default:
                    tag = "INFO ";
                    messageStyle = infoStyle;
                    break;
            }
            document.insertString(document.getLength(), tag, messageStyle);
            document.insertString(document.getLength(), message + "\n", messageStyle);
            while (countLines() > MAX_LINES) {
                int newline = document.getText(0, document.getLength()).indexOf('\n');
                if (newline < 0) {
                    break;
                }
                document.remove(0, newline + 1);
            }
            SwingUtilities.invokeLater(new Runnable() {
                @Override
                public void run() {
                    JScrollBar bar = scrollPane.getVerticalScrollBar();
                    bar.setValue(bar.getMaximum());
                }
            });
        } catch (BadLocationException ignored) {
            // ignore log rendering errors
        }
    }

    private int countLines() throws BadLocationException {
        String text = document.getText(0, document.getLength());
        int lines = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                lines++;
            }
        }
        return lines;
    }

    void clear() {
        textPane.setText("");
    }

    String getText() {
        return textPane.getText();
    }
}

class ModernScrollBarUI extends BasicScrollBarUI {
    @Override
    protected javax.swing.JButton createDecreaseButton(int orientation) {
        return zeroButton();
    }

    @Override
    protected javax.swing.JButton createIncreaseButton(int orientation) {
        return zeroButton();
    }

    private javax.swing.JButton zeroButton() {
        javax.swing.JButton button = new javax.swing.JButton();
        Dimension zero = new Dimension(0, 0);
        button.setPreferredSize(zero);
        button.setMinimumSize(zero);
        button.setMaximumSize(zero);
        button.setBorder(BorderFactory.createEmptyBorder());
        return button;
    }

    @Override
    protected void paintTrack(Graphics g, javax.swing.JComponent c, java.awt.Rectangle trackBounds) {
        // transparent track
    }

    @Override
    protected void paintThumb(Graphics g, javax.swing.JComponent c, java.awt.Rectangle thumbBounds) {
        if (thumbBounds.isEmpty() || !scrollbar.isEnabled()) {
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setColor(new Color(63, 82, 114, 180));
        g2.fillRoundRect(thumbBounds.x + 2, thumbBounds.y + 2,
                thumbBounds.width - 4, thumbBounds.height - 4, 8, 8);
        g2.dispose();
    }
}
