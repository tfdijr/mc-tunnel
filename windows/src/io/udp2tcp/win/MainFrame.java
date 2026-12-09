package io.udp2tcp.win;

import io.udp2tcp.core.LogLevel;
import io.udp2tcp.core.TunnelConfig;
import io.udp2tcp.core.TunnelEngine;
import io.udp2tcp.core.TunnelException;
import io.udp2tcp.core.TunnelListener;
import io.udp2tcp.core.TunnelMode;
import io.udp2tcp.core.TunnelState;
import io.udp2tcp.core.TunnelStats;
import io.udp2tcp.core.TunnelTransport;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;
import javax.swing.border.MatteBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.Point;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.Properties;

final class MainFrame extends JFrame {
    private static final String VERSION = "1.1.0";

    private final ModeSwitch modeSwitch = new ModeSwitch(0);
    private final ModeSwitch transportSwitch = new ModeSwitch(0, "普通 TCP", "Cloudflare WSS");
    private final CardLayout formCards = new CardLayout();
    private final JPanel formPanel = Ui.transparent(formCards);
    private final StatusPill statusPill = new StatusPill();
    private final Chip localChip = new Chip("TCP 监听 0.0.0.0:9000", Theme.ACCENT);
    private final Chip peerChip = new Chip("目标 127.0.0.1:19132", Theme.TEAL);
    private final Chip encryptionBadge = new Chip("未加密", Theme.FAINT);
    private final TunnelGraphic tunnelGraphic = new TunnelGraphic();
    private final StatCard upCard = new StatCard("上行速率", Theme.ACCENT);
    private final StatCard downCard = new StatCard("下行速率", Theme.TEAL);
    private final StatCard sessionCard = new StatCard("活动会话", Theme.WARN);
    private final StatCard uptimeCard = new StatCard("运行时间", Theme.SUCCESS);
    private final LogView logView = new LogView();
    private final Timer statsTimer;
    private final Timer animTimer;

    private HintTextField serverBindHost;
    private PortField serverPort;
    private HintTextField targetHost;
    private PortField targetPort;
    private HintTextField clientBindHost;
    private PortField clientPort;
    private HintTextField peerHost;
    private PortField peerPort;
    private HintPasswordField secretField;
    private FlatButton secretToggle;
    private FlatButton p2pUdpToggle;
    private FlatButton p2pTcpToggle;
    private GradientButton actionButton;
    private JLabel errorLabel;
    private JLabel modeDescription;
    private JLabel stateLabel;
    private JTextArea messageArea;
    private Dot heroDot;

    private volatile TunnelEngine engine;
    private TunnelState currentState = TunnelState.IDLE;
    private boolean busy;
    private TunnelStats lastStats = TunnelStats.EMPTY;
    private long lastStatsAt;
    private double upRate;
    private double downRate;

    MainFrame() {
        super("UDP ⇄ TCP 隧道");
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setMinimumSize(new Dimension(1040, 720));
        setSize(1160, 800);
        setLocationRelativeTo(null);
        setIconImages(AppIcon.createImages());

        initFields();
        setContentPane(buildRoot());
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                closeApplication();
            }
        });

        loadSettings();
        logView.append(LogLevel.INFO, "UDP2TCP " + VERSION + " · Windows 桌面版");
        logView.append(LogLevel.INFO, "本机 IPv4 " + Ui.localIpv4() + " · 配置仅保存在本机");
        logView.append(LogLevel.INFO, "选择「服务端」或「客户端」，填写端口后启动隧道");

        statsTimer = new Timer(500, new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                updateStats();
            }
        });
        statsTimer.start();
        animTimer = new Timer(60, new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                tunnelGraphic.tick();
            }
        });
        animTimer.start();
        uptimeCard.setValueFont(Theme.font(Font.BOLD, 15));
        resetStatsUi();
        if (Boolean.getBoolean("udp2tcp.autostart")) {
            Timer autostart = new Timer(900, new ActionListener() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    startTunnel();
                }
            });
            autostart.setRepeats(false);
            autostart.start();
        }
    }

    private void initFields() {
        serverBindHost = new HintTextField("0.0.0.0");
        serverBindHost.setText("0.0.0.0");
        serverPort = new PortField("9000", "9000");
        targetHost = new HintTextField("127.0.0.1");
        targetHost.setText("127.0.0.1");
        targetPort = new PortField("19132", "19132");

        clientBindHost = new HintTextField("127.0.0.1");
        clientBindHost.setText("127.0.0.1");
        clientPort = new PortField("19132", "19132");
        peerHost = new HintTextField("服务器 IP 或域名");
        peerPort = new PortField("9000", "9000");

        secretField = new HintPasswordField("留空则不加密");
        for (JTextField field : new JTextField[]{serverBindHost, serverPort, targetHost, targetPort,
                clientBindHost, clientPort, peerHost, peerPort}) {
            field.setToolTipText("端口范围 1 - 65535");
        }
        serverBindHost.getAccessibleContext().setAccessibleName("TCP 监听地址");
        serverPort.getAccessibleContext().setAccessibleName("TCP 监听端口");
        targetHost.getAccessibleContext().setAccessibleName("目标 UDP 地址");
        targetPort.getAccessibleContext().setAccessibleName("目标 UDP 端口");
        clientBindHost.getAccessibleContext().setAccessibleName("本地 TCP/UDP 监听地址");
        clientPort.getAccessibleContext().setAccessibleName("本地 TCP/UDP 监听端口");
        peerHost.getAccessibleContext().setAccessibleName("远程 TCP 服务器地址");
        peerPort.getAccessibleContext().setAccessibleName("远程 TCP 服务器端口");
        secretField.getAccessibleContext().setAccessibleName("共享密钥");

        DocumentListener preview = new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                updatePreview();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                updatePreview();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                updatePreview();
            }
        };
        for (JTextField field : new JTextField[]{serverBindHost, serverPort, targetHost, targetPort,
                clientBindHost, clientPort, peerHost, peerPort}) {
            field.getDocument().addDocumentListener(preview);
        }
        secretField.getDocument().addDocumentListener(preview);
    }

    private JPanel buildRoot() {
        JPanel root = new JPanel(new BorderLayout()) {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setPaint(new GradientPaint(0, 0, Theme.BG_TOP, getWidth(), getHeight(), Theme.BG_BOTTOM));
                g2.fillRect(0, 0, getWidth(), getHeight());
                g2.setPaint(new RadialGradientPaint(new Point(0, 0), Math.max(640, getWidth() / 2),
                        new float[]{0f, 1f},
                        new Color[]{new Color(43, 92, 190, 55), new Color(0, 0, 0, 0)}));
                g2.fillRect(0, 0, getWidth(), getHeight());
                g2.setPaint(new RadialGradientPaint(new Point(getWidth(), getHeight()),
                        Math.max(520, getWidth() / 3), new float[]{0f, 1f},
                        new Color[]{new Color(25, 180, 150, 30), new Color(0, 0, 0, 0)}));
                g2.fillRect(0, 0, getWidth(), getHeight());
                g2.dispose();
            }
        };
        root.setBorder(new EmptyBorder(20, 26, 14, 26));
        root.add(buildHeader(), BorderLayout.NORTH);

        JPanel content = Ui.transparent(new BorderLayout(18, 0));
        content.add(buildConfigCard(), BorderLayout.WEST);
        content.add(buildMonitor(), BorderLayout.CENTER);
        root.add(content, BorderLayout.CENTER);
        root.add(buildFooter(), BorderLayout.SOUTH);
        return root;
    }

    private JPanel buildHeader() {
        JPanel header = Ui.transparent(new BorderLayout());
        header.setBorder(BorderFactory.createCompoundBorder(
                new MatteBorder(0, 0, 1, 0, Theme.BORDER_SOFT),
                new EmptyBorder(0, 2, 16, 2)));

        JPanel left = Ui.transparent(null);
        left.setLayout(new BoxLayout(left, BoxLayout.X_AXIS));
        JLabel logo = new JLabel(new ImageIcon(AppIcon.create(96).getScaledInstance(48, 48,
                java.awt.Image.SCALE_SMOOTH)));
        logo.setVerticalAlignment(JLabel.CENTER);
        left.add(logo);
        left.add(Ui.gap(14, 0));

        JPanel titles = Ui.transparent(null);
        titles.setLayout(new BoxLayout(titles, BoxLayout.Y_AXIS));
        JLabel title = Ui.label("UDP ⇄ TCP 隧道", Theme.font(Font.BOLD, 25), Theme.TEXT);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel subtitle = Ui.label("Minecraft 基岩版联机 · 支持 Cloudflare WSS 与普通 TCP",
                Theme.font(Font.PLAIN, 11), Theme.MUTED);
        subtitle.setAlignmentX(Component.LEFT_ALIGNMENT);
        titles.add(title);
        titles.add(Ui.gap(0, 3));
        titles.add(subtitle);
        left.add(titles);
        header.add(left, BorderLayout.WEST);

        JPanel right = Ui.transparent(null);
        right.setLayout(new BoxLayout(right, BoxLayout.X_AXIS));
        right.add(new Chip("WINDOWS", Theme.ACCENT));
        right.add(Ui.gap(10, 0));
        right.add(statusPill);
        header.add(right, BorderLayout.EAST);
        return header;
    }

    private JPanel buildConfigCard() {
        RoundedPanel card = new RoundedPanel(null, Theme.SURFACE, Theme.BORDER, 18);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(20, 20, 18, 20));
        card.setPreferredSize(new Dimension(414, 0));

        JLabel modeLabel = Ui.label("运行模式", Theme.font(Font.BOLD, 11), Theme.MUTED);
        modeLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(modeLabel);
        card.add(Ui.gap(0, 8));

        modeSwitch.setAlignmentX(Component.LEFT_ALIGNMENT);
        modeSwitch.setListener(new ModeSwitch.Listener() {
            @Override
            public void onModeChanged(int index) {
                applyMode(index, true);
            }
        });
        card.add(modeSwitch);
        card.add(Ui.gap(0, 6));

        modeDescription = Ui.label("", Theme.font(Font.PLAIN, 10), Theme.FAINT);
        modeDescription.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(modeDescription);
        card.add(Ui.gap(0, 14));

        formPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
        formPanel.setMaximumSize(new Dimension(Integer.MAX_VALUE, 350));
        formPanel.add(buildServerForm(), "server");
        formPanel.add(buildClientForm(), "client");
        card.add(formPanel);
        card.add(Ui.gap(0, 12));

        card.add(buildSecretBlock());
        card.add(Ui.gap(0, 8));

        errorLabel = Ui.label(" ", Theme.font(Font.PLAIN, 11), Theme.DANGER);
        errorLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        errorLabel.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
        card.add(errorLabel);

        card.add(Box.createVerticalGlue());

        actionButton = new GradientButton("启动隧道", new Runnable() {
            @Override
            public void run() {
                onAction();
            }
        });
        actionButton.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(actionButton);
        card.add(Ui.gap(0, 9));

        JLabel footer = Ui.label("服务端首次监听时，请在 Windows 防火墙选择“允许访问”",
                Theme.font(Font.PLAIN, 10), Theme.FAINT);
        footer.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(footer);
        return card;
    }

    private JPanel buildServerForm() {
        JPanel form = Ui.transparent(null);
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
        form.setAlignmentX(Component.LEFT_ALIGNMENT);
        form.add(new SectionLabel("隧道入口"));
        form.add(Ui.gap(0, 8));
        form.add(fieldGroup("TCP 监听地址", serverBindHost, serverPort));
        form.add(Ui.gap(0, 12));
        form.add(new SectionLabel("目标服务器"));
        form.add(Ui.gap(0, 8));
        form.add(fieldGroup("目标 TCP / UDP 地址", targetHost, targetPort));
        form.add(Ui.gap(0, 9));
        form.add(note("基岩版 1.26+ 会先用 TCP 19132 做 NetherNet 信令，再用 UDP 19132 传输；两者都会被转发。"));
        return form;
    }

    private JPanel buildClientForm() {
        JPanel form = Ui.transparent(null);
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
        form.setAlignmentX(Component.LEFT_ALIGNMENT);
        form.add(new SectionLabel("本地入口"));
        form.add(Ui.gap(0, 8));
        form.add(fieldGroup("本地 TCP / UDP 监听地址", clientBindHost, clientPort));
        form.add(Ui.gap(0, 12));
        form.add(new SectionLabel("隧道服务端"));
        form.add(Ui.gap(0, 8));
        form.add(fieldGroup("远程 TCP / WSS 服务器地址", peerHost, peerPort));
        form.add(Ui.gap(0, 12));

        JLabel transportLabel = Ui.label("连接方式", Theme.font(Font.PLAIN, 10), Theme.MUTED);
        transportLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        form.add(transportLabel);
        form.add(Ui.gap(0, 5));
        transportSwitch.setAlignmentX(Component.LEFT_ALIGNMENT);
        transportSwitch.setListener(new ModeSwitch.Listener() {
            @Override
            public void onModeChanged(int index) {
                if (index == 1 && "9000".equals(peerPort.getText().trim())) {
                    peerPort.setText("443");
                } else if (index == 0 && "443".equals(peerPort.getText().trim())) {
                    peerPort.setText("9000");
                }
                updatePreview();
            }
        });
        form.add(transportSwitch);
        form.add(Ui.gap(0, 8));
        form.add(note("Cloudflare 路由必须是 HTTP（http://127.0.0.1:9000），不能 tcp://。这里填 wss 域名+443；Minecraft 地址/端口分开填 127.0.0.1、19132。", 3, 54));
        return form;
    }

    private JPanel fieldGroup(String title, JTextField host, JTextField port) {
        JPanel group = Ui.transparent(null);
        group.setLayout(new BoxLayout(group, BoxLayout.Y_AXIS));
        group.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel label = Ui.label(title, Theme.font(Font.PLAIN, 10), Theme.MUTED);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        group.add(label);
        group.add(Ui.gap(0, 5));

        JPanel row = Ui.transparent(null);
        row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        host.setMaximumSize(new Dimension(Integer.MAX_VALUE, 42));
        host.setPreferredSize(new Dimension(220, 42));
        host.setMinimumSize(new Dimension(100, 42));
        port.setPreferredSize(new Dimension(78, 42));
        port.setMaximumSize(new Dimension(78, 42));
        port.setMinimumSize(new Dimension(64, 42));
        row.add(host);
        row.add(Ui.gap(6, 0));
        JLabel colon = Ui.label(":", Theme.font(Font.BOLD, 15), Theme.FAINT);
        row.add(colon);
        row.add(Ui.gap(6, 0));
        row.add(port);
        group.add(row);
        group.setMaximumSize(new Dimension(Integer.MAX_VALUE, 68));
        return group;
    }

    private JPanel buildSecretBlock() {
        JPanel block = Ui.transparent(null);
        block.setLayout(new BoxLayout(block, BoxLayout.Y_AXIS));
        block.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel label = Ui.label("共享密钥（可选）", Theme.font(Font.PLAIN, 10), Theme.MUTED);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        block.add(label);
        block.add(Ui.gap(0, 5));

        JPanel row = Ui.transparent(null);
        row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        secretField.setMaximumSize(new Dimension(Integer.MAX_VALUE, 42));
        secretField.setPreferredSize(new Dimension(260, 42));
        secretField.setMinimumSize(new Dimension(100, 42));
        secretToggle = new FlatButton("显示", new Runnable() {
            @Override
            public void run() {
                boolean hidden = secretField.getEchoChar() != 0;
                secretField.setEchoChar(hidden ? (char) 0 : '\u25CF');
                secretToggle.setText(hidden ? "隐藏" : "显示");
                secretToggle.setToggled(hidden);
                secretField.repaint();
            }
        });
        secretToggle.setPreferredSize(new Dimension(56, 42));
        secretToggle.setHeight(42);
        row.add(secretField);
        row.add(Ui.gap(8, 0));
        row.add(secretToggle);
        block.add(row);
        block.add(Ui.gap(0, 4));
        JLabel hint = Ui.label("两端一致时启用认证与 AES-256-GCM 加密",
                Theme.font(Font.PLAIN, 9), Theme.FAINT);
        hint.setAlignmentX(Component.LEFT_ALIGNMENT);
        block.add(hint);
        block.setMaximumSize(new Dimension(Integer.MAX_VALUE, 78));
        return block;
    }

    private JPanel buildP2PCard() {
        RoundedPanel card = new RoundedPanel(new BorderLayout(12, 0),
                Theme.SURFACE, Theme.BORDER, 16);
        card.setBorder(new EmptyBorder(10, 16, 10, 16));
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, 84));
        card.setPreferredSize(new Dimension(0, 84));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel left = Ui.transparent(null);
        left.setLayout(new BoxLayout(left, BoxLayout.Y_AXIS));
        JPanel titleRow = Ui.transparent(null);
        titleRow.setLayout(new BoxLayout(titleRow, BoxLayout.X_AXIS));
        titleRow.add(new SectionLabel("P2P 直连加速"));
        titleRow.add(Ui.gap(8, 0));
        titleRow.add(new Chip("实用功能", Theme.TEAL));
        titleRow.add(Box.createHorizontalGlue());
        left.add(titleRow);
        left.add(Ui.gap(0, 5));
        JLabel hint = Ui.label("建议 Wi-Fi；移动数据下 P2P 成功率低",
                Theme.font(Font.PLAIN, 9), Theme.MUTED);
        hint.setToolTipText("移动数据通常是 CGNAT/对称 NAT，打洞成功率低且更耗流量；失败会自动回退中继");
        left.add(hint);
        card.add(left, BorderLayout.CENTER);

        JPanel buttons = Ui.transparent(null);
        buttons.setLayout(new BoxLayout(buttons, BoxLayout.X_AXIS));
        p2pUdpToggle = new FlatButton("UDP 关", new Runnable() {
            @Override
            public void run() {
                boolean next = !p2pUdpToggle.isToggled();
                p2pUdpToggle.setToggled(next);
                p2pUdpToggle.setText(next ? "UDP 开" : "UDP 关");
            }
        });
        p2pTcpToggle = new FlatButton("TCP 关", new Runnable() {
            @Override
            public void run() {
                boolean next = !p2pTcpToggle.isToggled();
                p2pTcpToggle.setToggled(next);
                p2pTcpToggle.setText(next ? "TCP 开" : "TCP 关");
            }
        });
        p2pUdpToggle.setPreferredSize(new Dimension(72, 30));
        p2pTcpToggle.setPreferredSize(new Dimension(72, 30));
        p2pUdpToggle.setToolTipText("UDP 游戏数据尝试直连");
        p2pTcpToggle.setToolTipText("TCP 信令尝试直连（通过可靠 UDP 通道）");
        buttons.add(p2pUdpToggle);
        buttons.add(Ui.gap(8, 0));
        buttons.add(p2pTcpToggle);
        card.add(buttons, BorderLayout.EAST);
        return card;
    }

    private JTextArea note(String text) {
        return note(text, 2, 34);
    }

    private JTextArea note(String text, int rows, int height) {
        JTextArea note = new JTextArea(text);
        note.setEditable(false);
        note.setLineWrap(true);
        note.setWrapStyleWord(true);
        note.setOpaque(false);
        note.setForeground(Theme.FAINT);
        note.setFont(Theme.font(Font.PLAIN, 10));
        note.setBorder(null);
        note.setFocusable(false);
        note.setRows(rows);
        note.setAlignmentX(Component.LEFT_ALIGNMENT);
        note.setMaximumSize(new Dimension(Integer.MAX_VALUE, height));
        note.setPreferredSize(new Dimension(360, height - 2));
        return note;
    }

    private JPanel buildMonitor() {
        JPanel monitor = Ui.transparent(new BorderLayout(0, 14));

        JPanel top = Ui.transparent(null);
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.add(buildHero());
        top.add(Ui.gap(0, 14));

        JPanel stats = new JPanel(new GridLayout(1, 4, 12, 0));
        stats.setOpaque(false);
        stats.add(upCard);
        stats.add(downCard);
        stats.add(sessionCard);
        stats.add(uptimeCard);
        stats.setMaximumSize(new Dimension(Integer.MAX_VALUE, 104));
        stats.setPreferredSize(new Dimension(0, 104));
        stats.setAlignmentX(Component.LEFT_ALIGNMENT);
        top.add(stats);
        top.add(Ui.gap(0, 12));
        top.add(buildP2PCard());
        monitor.add(top, BorderLayout.NORTH);
        monitor.add(buildLogCard(), BorderLayout.CENTER);
        return monitor;
    }

    private JPanel buildHero() {
        RoundedPanel hero = new RoundedPanel(new BorderLayout(8, 0), Theme.SURFACE, Theme.BORDER, 18);
        hero.setBorder(new EmptyBorder(18, 22, 16, 12));
        hero.setMaximumSize(new Dimension(Integer.MAX_VALUE, 160));
        hero.setPreferredSize(new Dimension(0, 160));

        JPanel left = Ui.transparent(null);
        left.setLayout(new BoxLayout(left, BoxLayout.Y_AXIS));
        JPanel titleRow = Ui.transparent(null);
        titleRow.setLayout(new BoxLayout(titleRow, BoxLayout.X_AXIS));
        heroDot = new Dot(11, Theme.FAINT);
        titleRow.add(heroDot);
        titleRow.add(Ui.gap(9, 0));
        stateLabel = Ui.label("未启动", Theme.font(Font.BOLD, 25), Theme.TEXT);
        titleRow.add(stateLabel);
        titleRow.add(Ui.gap(12, 0));
        titleRow.add(encryptionBadge);
        titleRow.add(Box.createHorizontalGlue());
        left.add(titleRow);
        left.add(Ui.gap(0, 6));

        messageArea = new JTextArea("选择模式并填写端口，然后启动隧道。");
        messageArea.setEditable(false);
        messageArea.setLineWrap(true);
        messageArea.setWrapStyleWord(true);
        messageArea.setOpaque(false);
        messageArea.setForeground(Theme.MUTED);
        messageArea.setFont(Theme.font(Font.PLAIN, 11));
        messageArea.setBorder(null);
        messageArea.setFocusable(false);
        messageArea.setRows(2);
        messageArea.setMaximumSize(new Dimension(420, 34));
        left.add(messageArea);
        left.add(Box.createVerticalGlue());

        JPanel chips = Ui.transparent(null);
        chips.setLayout(new BoxLayout(chips, BoxLayout.X_AXIS));
        chips.add(localChip);
        chips.add(Ui.gap(8, 0));
        chips.add(peerChip);
        chips.add(Box.createHorizontalGlue());
        left.add(chips);

        hero.add(left, BorderLayout.CENTER);
        hero.add(tunnelGraphic, BorderLayout.EAST);
        return hero;
    }

    private JPanel buildLogCard() {
        RoundedPanel card = new RoundedPanel(new BorderLayout(), Theme.SURFACE, Theme.BORDER, 18);
        card.setBorder(new EmptyBorder(13, 16, 8, 10));

        JPanel header = Ui.transparent(new BorderLayout());
        header.setBorder(BorderFactory.createCompoundBorder(
                new MatteBorder(0, 0, 1, 0, Theme.BORDER_SOFT),
                new EmptyBorder(0, 0, 9, 0)));

        JPanel left = Ui.transparent(null);
        left.setLayout(new BoxLayout(left, BoxLayout.X_AXIS));
        left.add(new SectionLabel("运行日志"));
        left.add(Ui.gap(10, 0));
        Dot live = new Dot(6, Theme.SUCCESS);
        left.add(live);
        left.add(Ui.gap(5, 0));
        left.add(Ui.label("实时", Theme.font(Font.PLAIN, 10), Theme.FAINT));
        header.add(left, BorderLayout.WEST);

        JPanel right = Ui.transparent(null);
        right.setLayout(new BoxLayout(right, BoxLayout.X_AXIS));
        FlatButton copy = new FlatButton("复制", new Runnable() {
            @Override
            public void run() {
                Ui.copyToClipboard(logView.getText());
            }
        });
        copy.setToolTipText("复制全部日志到剪贴板");
        FlatButton clear = new FlatButton("清空", new Runnable() {
            @Override
            public void run() {
                logView.clear();
            }
        });
        right.add(copy);
        right.add(Ui.gap(7, 0));
        right.add(clear);
        header.add(right, BorderLayout.EAST);

        card.add(header, BorderLayout.NORTH);
        card.add(logView, BorderLayout.CENTER);
        return card;
    }

    private JPanel buildFooter() {
        JPanel footer = Ui.transparent(new BorderLayout());
        footer.setBorder(new EmptyBorder(12, 2, 0, 2));
        JLabel left = Ui.label("Minecraft 基岩版 1.26+：TCP 信令 + UDP 数据，均走 19132", Theme.font(Font.PLAIN, 10), Theme.FAINT);
        JLabel right = Ui.label("v" + VERSION + "  ·  配置仅保存在本机",
                Theme.font(Font.PLAIN, 10), Theme.FAINT);
        footer.add(left, BorderLayout.WEST);
        footer.add(right, BorderLayout.EAST);
        return footer;
    }

    private void applyMode(int index, boolean announce) {
        boolean server = index == 0;
        formCards.show(formPanel, server ? "server" : "client");
        modeDescription.setText(server
                ? "Windows 开 MC 服务器 · 同一端口兼容 TCP 与 Cloudflare WSS"
                : "安卓玩 MC · 本地 TCP/UDP 19132 接入 Cloudflare / TCP");
        if (announce && (currentState == TunnelState.IDLE || currentState == TunnelState.ERROR)) {
            logView.append(LogLevel.INFO, "已切换到" + (server ? "服务端" : "客户端") + "模式");
        }
        updatePreview();
        formPanel.revalidate();
        formPanel.repaint();
    }

    private void updatePreview() {
        if (currentState != TunnelState.IDLE && currentState != TunnelState.ERROR) {
            return;
        }
        boolean server = modeSwitch.selected() == 0;
        String localHost = server ? serverBindHost.getText() : clientBindHost.getText();
        String localPort = server ? serverPort.getText() : clientPort.getText();
        String peerH = server ? targetHost.getText() : peerHost.getText();
        String peerP = server ? targetPort.getText() : peerPort.getText();
        boolean wss = !server && transportSwitch.selected() == 1;
        localChip.setText((server ? "TCP 监听  " : "本地 TCP/UDP  ") + blank(localHost, "—")
                + ":" + blank(localPort, "—"));
        peerChip.setText((server ? "目标  " : (wss ? "WSS  " : "远程 TCP  "))
                + blank(peerH, "—") + ":" + blank(peerP, "—"));
        boolean crypto = secretField.getPassword().length > 0;
        encryptionBadge.setText(crypto ? "AES-256 加密" : "未加密");
        encryptionBadge.setAccent(crypto ? Theme.TEAL : Theme.FAINT);
        localChip.setAccent(server ? Theme.ACCENT : Theme.TEAL);
        peerChip.setAccent(server ? Theme.TEAL : Theme.ACCENT);
    }

    private static String blank(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }

    private void loadSettings() {
        Properties properties = SettingsStore.load();
        boolean had = !properties.isEmpty();
        serverBindHost.setText(SettingsStore.get(properties, "server.bindHost", "0.0.0.0"));
        serverPort.setText(SettingsStore.get(properties, "server.bindPort", "9000"));
        targetHost.setText(SettingsStore.get(properties, "server.targetHost", "127.0.0.1"));
        targetPort.setText(SettingsStore.get(properties, "server.targetPort", "19132"));
        clientBindHost.setText(SettingsStore.get(properties, "client.bindHost", "127.0.0.1"));
        clientPort.setText(SettingsStore.get(properties, "client.bindPort", "19132"));
        peerHost.setText(SettingsStore.get(properties, "client.peerHost", "127.0.0.1"));
        peerPort.setText(SettingsStore.get(properties, "client.peerPort", "9000"));
        transportSwitch.select(SettingsStore.getInt(properties, "client.transport", 0), false);
        p2pUdpToggle.setToggled(Boolean.parseBoolean(SettingsStore.get(properties, "p2p.udp", "false")));
        p2pTcpToggle.setToggled(Boolean.parseBoolean(SettingsStore.get(properties, "p2p.tcp", "false")));
        p2pUdpToggle.setText(p2pUdpToggle.isToggled() ? "UDP 开" : "UDP 关");
        p2pTcpToggle.setText(p2pTcpToggle.isToggled() ? "TCP 开" : "TCP 关");
        modeSwitch.select(SettingsStore.getInt(properties, "mode", 0), false);
        applyMode(modeSwitch.selected(), false);
        if (had) {
            logView.append(LogLevel.INFO, "已恢复上次保存的配置（共享密钥不会保存）");
        }
        updatePreview();
    }

    private void saveSettings() {
        Properties properties = new Properties();
        properties.setProperty("mode", String.valueOf(modeSwitch.selected()));
        properties.setProperty("server.bindHost", serverBindHost.getText().trim());
        properties.setProperty("server.bindPort", serverPort.getText().trim());
        properties.setProperty("server.targetHost", targetHost.getText().trim());
        properties.setProperty("server.targetPort", targetPort.getText().trim());
        properties.setProperty("client.bindHost", clientBindHost.getText().trim());
        properties.setProperty("client.bindPort", clientPort.getText().trim());
        properties.setProperty("client.peerHost", peerHost.getText().trim());
        properties.setProperty("client.peerPort", peerPort.getText().trim());
        properties.setProperty("client.transport", String.valueOf(transportSwitch.selected()));
        properties.setProperty("p2p.udp", String.valueOf(p2pUdpToggle.isToggled()));
        properties.setProperty("p2p.tcp", String.valueOf(p2pTcpToggle.isToggled()));
        SettingsStore.save(properties);
    }

    private void onAction() {
        if (busy) {
            return;
        }
        TunnelEngine current = engine;
        if (current != null && current.isRunning()) {
            stopTunnel();
        } else {
            startTunnel();
        }
    }

    private void startTunnel() {
        errorLabel.setText(" ");
        TunnelConfig config;
        try {
            config = readConfig();
        } catch (IllegalArgumentException e) {
            showError(e.getMessage());
            return;
        }
        saveSettings();
        busy = true;
        actionButton.setText("正在启动…");
        actionButton.setBusy(true);
        setControlsEnabled(false);
        upRate = 0;
        downRate = 0;
        lastStats = TunnelStats.EMPTY;
        lastStatsAt = 0;
        resetStatsUi();
        logView.append(LogLevel.INFO, "启动 " + config.mode().label() + " · "
                + (config.mode() == TunnelMode.SERVER
                ? "TCP " + config.localEndpoint() + " → UDP " + config.targetHost() + ":" + config.targetPort()
                : "本地 TCP/UDP " + config.localEndpoint() + " → "
                + (config.transport() == TunnelTransport.WSS ? "WSS " : "TCP ")
                + config.peerHost() + ":" + config.peerPort())
                + (config.encrypted() ? " · AES-256-GCM" : " · 未加密"));

        final TunnelEngine next = new TunnelEngine(config, new TunnelListener() {
            @Override
            public void onStateChanged(final TunnelState state, final String message) {
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        applyState(state, message);
                    }
                });
            }

            @Override
            public void onLog(final LogLevel level, final String message) {
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        logView.append(level, message);
                    }
                });
            }
        });
        engine = next;
        Thread starter = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    next.start();
                } catch (TunnelException e) {
                    final String message = e.getMessage();
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            busy = false;
                            showError(message);
                            applyState(TunnelState.ERROR, message);
                        }
                    });
                }
            }
        }, "udp2tcp-ui-start");
        starter.setDaemon(true);
        starter.start();
    }

    private void stopTunnel() {
        final TunnelEngine current = engine;
        if (current == null) {
            applyState(TunnelState.IDLE, "已停止");
            return;
        }
        busy = true;
        actionButton.setText("正在停止…");
        actionButton.setBusy(true);
        setControlsEnabled(false);
        Thread stopper = new Thread(new Runnable() {
            @Override
            public void run() {
                current.stop();
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        busy = false;
                        applyState(TunnelState.IDLE, "已停止");
                    }
                });
            }
        }, "udp2tcp-ui-stop");
        stopper.setDaemon(true);
        stopper.start();
    }

    private TunnelConfig readConfig() {
        boolean server = modeSwitch.selected() == 0;
        String secret = new String(secretField.getPassword());
        boolean p2pUdp = p2pUdpToggle.isToggled();
        boolean p2pTcp = p2pTcpToggle.isToggled();
        if (server) {
            return new TunnelConfig(TunnelMode.SERVER,
                    serverBindHost.getText(), parsePort(serverPort, "TCP 监听端口"),
                    "", 0,
                    targetHost.getText(), parsePort(targetPort, "目标 TCP/UDP 端口"),
                    secret,
                    TunnelConfig.DEFAULT_CONNECT_TIMEOUT_MS,
                    TunnelConfig.DEFAULT_SESSION_IDLE_MS,
                    TunnelConfig.DEFAULT_MAX_SESSIONS,
                    TunnelTransport.TCP, "/tunnel", p2pUdp, p2pTcp);
        }
        TunnelTransport transport = transportSwitch.selected() == 1
                ? TunnelTransport.WSS : TunnelTransport.TCP;
        return new TunnelConfig(TunnelMode.CLIENT,
                clientBindHost.getText(), parsePort(clientPort, "本地 TCP/UDP 端口"),
                peerHost.getText(), parsePort(peerPort, "远程 TCP / WSS 端口"),
                "", 0, secret,
                TunnelConfig.DEFAULT_CONNECT_TIMEOUT_MS,
                TunnelConfig.DEFAULT_SESSION_IDLE_MS,
                TunnelConfig.DEFAULT_MAX_SESSIONS,
                transport, "/tunnel", p2pUdp, p2pTcp);
    }

    private int parsePort(JTextField field, String label) {
        String text = field.getText() == null ? "" : field.getText().trim();
        if (text.isEmpty()) {
            field.requestFocusInWindow();
            throw new IllegalArgumentException(label + "不能为空");
        }
        try {
            int port = Integer.parseInt(text);
            if (port < 1 || port > 65535) {
                field.requestFocusInWindow();
                throw new IllegalArgumentException(label + "必须在 1 - 65535 之间");
            }
            return port;
        } catch (NumberFormatException e) {
            field.requestFocusInWindow();
            throw new IllegalArgumentException(label + "必须是数字");
        }
    }

    private void applyState(TunnelState state, String message) {
        currentState = state;
        Color color = Ui.stateColor(state);
        statusPill.setState(shortState(state), color);
        heroDot.setColor(color);
        stateLabel.setText(state.label());
        stateLabel.setForeground(state == TunnelState.ERROR ? Theme.DANGER
                : (state == TunnelState.CONNECTED ? Theme.SUCCESS : Theme.TEXT));
        messageArea.setText(message == null || message.isEmpty() ? state.label() : message);
        boolean running = state == TunnelState.STARTING || state == TunnelState.WAITING
                || state == TunnelState.CONNECTED || state == TunnelState.STOPPING;
        boolean active = state == TunnelState.CONNECTED;
        tunnelGraphic.setState(active, encryptionActive());
        updateEncryptionBadge();
        if (running) {
            localChip.setText(engine != null && engine.config().mode() == TunnelMode.SERVER
                    ? "TCP 监听  " + engine.config().localEndpoint()
                    : "本地 TCP/UDP  " + (engine == null ? "—" : engine.config().localEndpoint()));
            if (engine != null) {
                TunnelConfig cfg = engine.config();
                peerChip.setText(cfg.mode() == TunnelMode.SERVER
                        ? "目标  " + cfg.targetHost() + ":" + cfg.targetPort()
                        : (cfg.transport() == TunnelTransport.WSS ? "WSS  " : "远程 TCP  ")
                        + cfg.peerHost() + ":" + cfg.peerPort());
            }
        }

        if (state == TunnelState.STARTING) {
            busy = true;
            actionButton.setText("正在启动…");
            actionButton.setColors(Theme.ACCENT, Theme.ACCENT_DARK);
            actionButton.setBusy(true);
        } else if (state == TunnelState.WAITING || state == TunnelState.CONNECTED) {
            busy = false;
            actionButton.setText("停止隧道");
            actionButton.setColors(Theme.DANGER, Theme.mix(Theme.DANGER, Theme.BG_TOP, 0.35));
            actionButton.setBusy(false);
            actionButton.setEnabled(true);
        } else if (state == TunnelState.STOPPING) {
            busy = true;
            actionButton.setText("正在停止…");
            actionButton.setColors(Theme.DANGER, Theme.mix(Theme.DANGER, Theme.BG_TOP, 0.35));
            actionButton.setBusy(true);
        } else if (state == TunnelState.ERROR) {
            busy = false;
            actionButton.setText("重新启动");
            actionButton.setColors(Theme.ACCENT, Theme.ACCENT_DARK);
            actionButton.setBusy(false);
            actionButton.setEnabled(true);
        } else {
            busy = false;
            actionButton.setText("启动隧道");
            actionButton.setColors(Theme.ACCENT, Theme.ACCENT_DARK);
            actionButton.setBusy(false);
            actionButton.setEnabled(true);
            resetStatsUi();
            engine = null;
            updatePreview();
        }
        setControlsEnabled(state == TunnelState.IDLE || state == TunnelState.ERROR);
    }

    private String shortState(TunnelState state) {
        switch (state) {
            case STARTING: return "启动中";
            case WAITING: return modeSwitch.selected() == 0 ? "监听中" : "连接中";
            case CONNECTED: return "已连接";
            case STOPPING: return "停止中";
            case ERROR: return "错误";
            default: return "未启动";
        }
    }

    private boolean encryptionActive() {
        TunnelEngine current = engine;
        if (current != null && current.isRunning()) {
            return current.config().encrypted();
        }
        return secretField.getPassword().length > 0;
    }

    private void updateEncryptionBadge() {
        boolean crypto = encryptionActive();
        encryptionBadge.setText(crypto ? "AES-256 加密" : "未加密");
        encryptionBadge.setAccent(crypto ? Theme.TEAL : Theme.FAINT);
    }

    private void setControlsEnabled(boolean enabled) {
        modeSwitch.setEnabled(enabled);
        for (JTextField field : new JTextField[]{serverBindHost, serverPort, targetHost, targetPort,
                clientBindHost, clientPort, peerHost, peerPort}) {
            field.setEnabled(enabled);
        }
        secretField.setEnabled(enabled);
        secretToggle.setEnabled(enabled);
        transportSwitch.setEnabled(enabled);
        p2pUdpToggle.setEnabled(enabled);
        p2pTcpToggle.setEnabled(enabled);
    }

    private void updateStats() {
        TunnelEngine current = engine;
        if (current == null || !current.isRunning()) {
            return;
        }
        TunnelStats stats = current.snapshot();
        long now = System.nanoTime();
        double seconds = lastStatsAt == 0 ? 0.5 : (now - lastStatsAt) / 1_000_000_000.0;
        if (seconds <= 0) {
            seconds = 0.5;
        }
        long upDelta = Math.max(0, stats.bytesUp - lastStats.bytesUp);
        long downDelta = Math.max(0, stats.bytesDown - lastStats.bytesDown);
        double instantUp = upDelta / seconds;
        double instantDown = downDelta / seconds;
        upRate = upRate == 0 ? instantUp : upRate * 0.62 + instantUp * 0.38;
        downRate = downRate == 0 ? instantDown : downRate * 0.62 + instantDown * 0.38;

        upCard.setValue(Ui.formatRate(upRate), "累计 " + Ui.formatBytes(stats.bytesUp));
        downCard.setValue(Ui.formatRate(downRate), "累计 " + Ui.formatBytes(stats.bytesDown));
        sessionCard.setValue(String.valueOf(stats.sessions),
                "UDP " + stats.udpSessions + " · TCP " + stats.tcpSessions);
        uptimeCard.setValue(Ui.formatUptime(stats.uptimeMs),
                encryptionActive() ? "AES-256-GCM" : "未启用加密");

        lastStats = stats;
        lastStatsAt = now;
    }

    private void resetStatsUi() {
        upRate = 0;
        downRate = 0;
        upCard.setValue("0 B/s", "累计 0 B");
        downCard.setValue("0 B/s", "累计 0 B");
        sessionCard.setValue("0", "UDP 0 · TCP 0");
        uptimeCard.setValue("00:00:00", encryptionActive() ? "AES-256-GCM" : "未启用加密");
    }

    private void showError(String message) {
        String text = message == null || message.trim().isEmpty() ? "启动失败" : message.trim();
        errorLabel.setText("<html><body style='width:330px'>" + escapeHtml(text) + "</body></html>");
        errorLabel.setToolTipText(text);
        logView.append(LogLevel.ERROR, text);
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private void closeApplication() {
        if (busy) {
            return;
        }
        TunnelEngine current = engine;
        if (current != null && current.isRunning()) {
            int choice = JOptionPane.showConfirmDialog(this,
                    "隧道正在运行，确定要停止并退出吗？", "退出 UDP2TCP",
                    JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
            if (choice != JOptionPane.YES_OPTION) {
                return;
            }
            current.stop();
        }
        saveSettings();
        dispose();
        System.exit(0);
    }
}
