package io.udp2tcp.android;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.method.PasswordTransformationMethod;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import io.udp2tcp.core.LogLevel;
import io.udp2tcp.core.TunnelState;
import io.udp2tcp.core.TunnelStats;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public final class MainActivity extends Activity {
    private static final int COLOR_BG0 = 0xFF08101E;
    private static final int COLOR_BG1 = 0xFF0C1626;
    private static final int COLOR_SURFACE = 0xFF101A2B;
    private static final int COLOR_SURFACE2 = 0xFF17223A;
    private static final int COLOR_FIELD = 0xFF0B1322;
    private static final int COLOR_BORDER = 0xFF263550;
    private static final int COLOR_BORDER_SOFT = 0xFF1D293E;
    private static final int COLOR_TEXT = 0xFFE8EFFA;
    private static final int COLOR_MUTED = 0xFF8B9DBA;
    private static final int COLOR_FAINT = 0xFF5D6D88;
    private static final int COLOR_ACCENT = 0xFF4D89FF;
    private static final int COLOR_ACCENT_DARK = 0xFF2D5CD2;
    private static final int COLOR_TEAL = 0xFF26D3A8;
    private static final int COLOR_DANGER = 0xFFFF5B77;
    private static final int COLOR_WARN = 0xFFFFB84D;
    private static final int COLOR_SUCCESS = 0xFF3DDC97;

    private static final String PREFS = "mc_tunnel_settings";

    private ModeSwitchView modeSwitch;
    private ModeSwitchView transportSwitch;
    private LinearLayout serverForm;
    private LinearLayout clientForm;
    private TextView modeDescription;
    private TextView mcHint;

    private EditText serverBindHost;
    private EditText serverPort;
    private EditText targetHost;
    private EditText targetPort;
    private EditText clientBindHost;
    private EditText clientPort;
    private EditText peerHost;
    private EditText peerPort;
    private EditText secretField;
    private TextView secretToggle;
    private Switch p2pUdpSwitch;
    private Switch p2pTcpSwitch;

    private LinearLayout statusPill;
    private DotView statusDot;
    private TextView statusPillText;
    private DotView heroDot;
    private TextView statusTitle;
    private TextView statusMessage;
    private TextView encryptionBadge;
    private TextView localChip;
    private TextView peerChip;
    private TextView actionButton;
    private TextView errorText;

    private StatViews upStat;
    private StatViews downStat;
    private StatViews sessionStat;
    private StatViews uptimeStat;

    private ScrollView logScroll;
    private TextView logText;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private boolean polling;
    private long lastLogVersion = -1;
    private TunnelState lastState = TunnelState.IDLE;
    private TunnelState lastActionState = null;
    private TunnelStats lastStats = TunnelStats.EMPTY;
    private long lastStatsAt;
    private double upRate;
    private double downRate;

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!polling) {
                return;
            }
            TunnelBus.Snapshot snapshot = TunnelBus.snapshot();
            applySnapshot(snapshot);
            if (snapshot.logVersion != lastLogVersion) {
                renderLogs(snapshot.logs);
            }
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureWindow();
        setContentView(buildUi());
        loadSettings();
        applyMode(false);
        TunnelBus.Snapshot snapshot = TunnelBus.snapshot();
        applySnapshot(snapshot);
        renderLogs(snapshot.logs);
    }

    private void configureWindow() {
        Window window = getWindow();
        window.setStatusBarColor(COLOR_BG0);
        window.setNavigationBarColor(COLOR_BG0);
        if (Build.VERSION.SDK_INT >= 23) {
            window.getDecorView().setSystemUiVisibility(0);
        }
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{COLOR_BG0, COLOR_BG1}));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), dp(14), dp(18), dp(30));
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        content.addView(buildHeader());
        content.addView(space(16));
        content.addView(buildConfigCard());
        content.addView(space(12));
        content.addView(buildP2PCard());
        content.addView(space(12));
        content.addView(buildStatusCard());
        content.addView(space(12));
        content.addView(buildStats());
        content.addView(space(12));
        content.addView(buildLogCard());
        content.addView(space(14));
        content.addView(buildFooter());
        return scroll;
    }

    private View buildHeader() {
        LinearLayout header = row();
        header.setGravity(Gravity.CENTER_VERTICAL);

        LogoView logo = new LogoView(this);
        header.addView(logo, new LinearLayout.LayoutParams(dp(46), dp(46)));

        LinearLayout titles = column();
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.leftMargin = dp(12);
        header.addView(titles, titleParams);

        TextView title = text("MC 隧道", 23, COLOR_TEXT, true);
        titles.addView(title);
        TextView subtitle = text("基岩版联机 · UDP over TCP / WSS", 10, COLOR_MUTED, false);
        subtitle.setPadding(0, dp(2), 0, 0);
        titles.addView(subtitle);

        statusPill = row();
        statusPill.setGravity(Gravity.CENTER_VERTICAL);
        statusPill.setPadding(dp(9), dp(5), dp(11), dp(5));
        statusDot = new DotView(this, 7, COLOR_FAINT);
        statusPill.addView(statusDot, new LinearLayout.LayoutParams(dp(14), dp(14)));
        statusPillText = text("未启动", 11, COLOR_FAINT, true);
        LinearLayout.LayoutParams pillTextParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pillTextParams.leftMargin = dp(5);
        statusPill.addView(statusPillText, pillTextParams);
        header.addView(statusPill, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return header;
    }

    private View buildConfigCard() {
        LinearLayout card = card();
        card.addView(label("连接配置", 10, COLOR_MUTED, true));
        card.addView(space(8));
        card.addView(label("运行模式", 9, COLOR_FAINT, false));
        card.addView(space(5));

        modeSwitch = new ModeSwitchView(this);
        modeSwitch.setListener(new ModeSwitchView.Listener() {
            @Override
            public void onModeChanged(int index) {
                applyMode(true);
            }
        });
        card.addView(modeSwitch, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        modeDescription = text("", 9, COLOR_FAINT, false);
        modeDescription.setPadding(0, dp(6), 0, 0);
        card.addView(modeDescription);
        card.addView(space(12));

        serverForm = buildServerForm();
        clientForm = buildClientForm();
        card.addView(serverForm);
        card.addView(clientForm);

        card.addView(space(12));
        card.addView(buildSecretBlock());
        card.addView(space(4));

        errorText = text("", 10, COLOR_DANGER, false);
        errorText.setVisibility(View.GONE);
        errorText.setPadding(0, dp(4), 0, dp(4));
        card.addView(errorText);

        actionButton = text("启动隧道", 15, Color.WHITE, true);
        actionButton.setGravity(Gravity.CENTER);
        actionButton.setClickable(true);
        actionButton.setFocusable(true);
        actionButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onAction();
            }
        });
        styleAction("启动隧道", true, COLOR_ACCENT, COLOR_ACCENT_DARK);
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54));
        actionParams.topMargin = dp(10);
        card.addView(actionButton, actionParams);

        TextView batteryButton = text("后台保活设置（防止切到 Minecraft 后断线）", 9, COLOR_TEAL, true);
        batteryButton.setGravity(Gravity.CENTER);
        batteryButton.setPadding(dp(10), 0, dp(10), 0);
        batteryButton.setBackground(rounded(COLOR_SURFACE2, dp(9), dp(1), withAlpha(COLOR_TEAL, 90)));
        batteryButton.setClickable(true);
        batteryButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestBatteryExemption();
            }
        });
        LinearLayout.LayoutParams batteryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
        batteryParams.topMargin = dp(8);
        card.addView(batteryButton, batteryParams);

        TextView note = text("共享密钥不会保存；服务端需放行 TCP 9000。", 9, COLOR_FAINT, false);
        note.setGravity(Gravity.CENTER);
        note.setPadding(0, dp(9), 0, 0);
        card.addView(note);
        return card;
    }

    private LinearLayout buildServerForm() {
        LinearLayout form = column();
        form.addView(section("隧道入口"));
        form.addView(fieldGroup("TCP 监听地址", serverBindHost = editText("0.0.0.0", "0.0.0.0", false),
                serverPort = editText("9000", "9000", true)));
        form.addView(section("目标服务器"));
        form.addView(fieldGroup("目标 TCP / UDP 地址", targetHost = editText("127.0.0.1", "127.0.0.1", false),
                targetPort = editText("19132", "19132", true)));
        form.addView(note("基岩版 1.26+ 先用 TCP 19132 做 NetherNet 信令，再用 UDP 19132 传输；两者都会被转发。"));
        return form;
    }

    private LinearLayout buildClientForm() {
        LinearLayout form = column();
        form.addView(section("本地入口"));
        form.addView(fieldGroup("本地 TCP / UDP 监听地址", clientBindHost = editText("127.0.0.1", "127.0.0.1", false),
                clientPort = editText("19132", "19132", true)));
        form.addView(section("隧道服务端"));
        form.addView(fieldGroup("远程 TCP / WSS 地址", peerHost = editText("服务器公网 IP 或域名", "127.0.0.1", false),
                peerPort = editText("9000", "9000", true)));
        form.addView(label("连接方式", 9, COLOR_FAINT, false));

        transportSwitch = new ModeSwitchView(this);
        transportSwitch.select(0, false);
        transportSwitch.setListener(new ModeSwitchView.Listener() {
            @Override
            public void onModeChanged(int index) {
                if (index == 1 && "9000".equals(peerPort.getText().toString().trim())) {
                    peerPort.setText("443");
                } else if (index == 0 && "443".equals(peerPort.getText().toString().trim())) {
                    peerPort.setText("9000");
                }
                updatePreview();
            }
        });
        LinearLayout.LayoutParams switchParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        switchParams.topMargin = dp(5);
        switchParams.bottomMargin = dp(7);
        form.addView(transportSwitch, switchParams);
        form.addView(note("Cloudflare 路由类型必须是 HTTP，服务填 http://127.0.0.1:9000；这里填 wss 域名 + 443。Minecraft 里地址填 127.0.0.1，端口 19132，分开填。"));
        return form;
    }

    private LinearLayout buildSecretBlock() {
        LinearLayout block = column();
        block.addView(label("共享密钥（可选）", 9, COLOR_FAINT, false));
        LinearLayout row = row();
        row.setGravity(Gravity.CENTER_VERTICAL);

        secretField = editText("留空则不加密", "", false);
        secretField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        secretField.setTransformationMethod(PasswordTransformationMethod.getInstance());
        secretField.setSingleLine(true);
        secretField.setImeOptions(EditorInfo.IME_ACTION_DONE);
        row.addView(secretField, new LinearLayout.LayoutParams(0, dp(46), 1f));

        secretToggle = text("显示", 10, COLOR_MUTED, false);
        secretToggle.setGravity(Gravity.CENTER);
        secretToggle.setBackground(rounded(COLOR_SURFACE2, dp(10), dp(1), COLOR_BORDER_SOFT));
        secretToggle.setClickable(true);
        secretToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean hidden = secretField.getTransformationMethod() instanceof PasswordTransformationMethod;
                secretField.setTransformationMethod(hidden ? null : PasswordTransformationMethod.getInstance());
                secretToggle.setText(hidden ? "隐藏" : "显示");
            }
        });
        LinearLayout.LayoutParams toggleParams = new LinearLayout.LayoutParams(dp(56), dp(46));
        toggleParams.leftMargin = dp(8);
        row.addView(secretToggle, toggleParams);
        block.addView(row);

        TextView hint = text("两端一致时启用认证与 AES-256-GCM 加密", 9, COLOR_FAINT, false);
        hint.setPadding(0, dp(4), 0, 0);
        block.addView(hint);
        return block;
    }

    private View buildP2PCard() {
        LinearLayout card = card();
        LinearLayout titleRow = row();
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(label("P2P 直连加速", 15, COLOR_TEXT, true));
        TextView badge = text("实用功能", 9, COLOR_TEAL, true);
        badge.setPadding(dp(7), dp(3), dp(7), dp(3));
        badge.setBackground(rounded(withAlpha(COLOR_TEAL, 28), dp(8), dp(1), withAlpha(COLOR_TEAL, 80)));
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeParams.leftMargin = dp(8);
        titleRow.addView(badge, badgeParams);
        titleRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        card.addView(titleRow);

        LinearLayout switches = row();
        switches.setGravity(Gravity.CENTER_VERTICAL);
        p2pUdpSwitch = new Switch(this);
        p2pUdpSwitch.setText("UDP 直连");
        p2pUdpSwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        p2pUdpSwitch.setTextColor(COLOR_TEXT);
        p2pUdpSwitch.setPadding(0, 0, dp(8), 0);
        p2pUdpSwitch.setChecked(false);
        switches.addView(p2pUdpSwitch, new LinearLayout.LayoutParams(0, dp(40), 1f));

        p2pTcpSwitch = new Switch(this);
        p2pTcpSwitch.setText("TCP 直连");
        p2pTcpSwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        p2pTcpSwitch.setTextColor(COLOR_TEXT);
        p2pTcpSwitch.setChecked(false);
        switches.addView(p2pTcpSwitch, new LinearLayout.LayoutParams(0, dp(40), 1f));
        card.addView(switches);

        TextView hint = text("建议使用 Wi-Fi；移动数据下打洞成功率低且更耗流量，失败自动回退中继",
                9, COLOR_FAINT, false);
        hint.setPadding(0, dp(2), 0, 0);
        card.addView(hint);
        return card;
    }

    private View buildStatusCard() {
        LinearLayout card = card();
        LinearLayout titleRow = row();
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        heroDot = new DotView(this, 11, COLOR_FAINT);
        titleRow.addView(heroDot, new LinearLayout.LayoutParams(dp(18), dp(18)));

        statusTitle = text("未启动", 21, COLOR_TEXT, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.leftMargin = dp(6);
        titleRow.addView(statusTitle, titleParams);

        encryptionBadge = text("未加密", 9, COLOR_FAINT, true);
        encryptionBadge.setGravity(Gravity.CENTER);
        encryptionBadge.setPadding(dp(9), dp(4), dp(9), dp(4));
        encryptionBadge.setBackground(pillBackground(COLOR_FAINT, 24));
        titleRow.addView(encryptionBadge);
        card.addView(titleRow);

        statusMessage = text("选择模式并填写端口，然后启动隧道。", 10, COLOR_MUTED, false);
        statusMessage.setPadding(0, dp(6), 0, dp(8));
        card.addView(statusMessage);

        localChip = chip("TCP 监听 0.0.0.0:9000");
        card.addView(localChip, chipParams());
        peerChip = chip("目标 127.0.0.1:19132");
        card.addView(peerChip, chipParams());

        mcHint = text("Minecraft 里分开填：地址 127.0.0.1，端口 19132", 9, COLOR_TEAL, false);
        mcHint.setPadding(0, dp(7), 0, 0);
        card.addView(mcHint);
        return card;
    }

    private View buildStats() {
        LinearLayout column = column();
        LinearLayout first = row();
        upStat = stat("上行速率", COLOR_ACCENT);
        downStat = stat("下行速率", COLOR_TEAL);
        addStat(first, upStat.root);
        addStat(first, downStat.root);
        column.addView(first);

        LinearLayout second = row();
        second.setPadding(0, dp(8), 0, 0);
        sessionStat = stat("活动会话", COLOR_WARN);
        uptimeStat = stat("运行时间", COLOR_SUCCESS);
        addStat(second, sessionStat.root);
        addStat(second, uptimeStat.root);
        column.addView(second);
        return column;
    }

    private View buildLogCard() {
        LinearLayout card = card();
        LinearLayout header = row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(section("运行日志"));

        DotView live = new DotView(this, 5, COLOR_SUCCESS);
        LinearLayout.LayoutParams liveParams = new LinearLayout.LayoutParams(dp(12), dp(12));
        liveParams.leftMargin = dp(6);
        header.addView(live, liveParams);
        TextView liveText = text("实时", 9, COLOR_FAINT, false);
        liveText.setPadding(dp(4), 0, 0, 0);
        header.addView(liveText);
        header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        TextView copy = smallButton("复制");
        copy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyLogs();
            }
        });
        header.addView(copy);
        TextView clear = smallButton("清空");
        LinearLayout.LayoutParams clearParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
        clearParams.leftMargin = dp(6);
        clear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                TunnelBus.clearLogs();
                renderLogs(TunnelBus.snapshot().logs);
            }
        });
        header.addView(clear, clearParams);
        card.addView(header);

        logScroll = new ScrollView(this);
        logScroll.setBackground(rounded(COLOR_FIELD, dp(10), dp(1), COLOR_BORDER_SOFT));
        logScroll.setVerticalScrollBarEnabled(false);
        logScroll.setPadding(dp(2), dp(2), dp(2), dp(2));
        logText = new TextView(this);
        logText.setTextColor(0xFFC2CFE2);
        logText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        logText.setTypeface(Typeface.MONOSPACE);
        logText.setLineSpacing(dp(2), 1f);
        logText.setPadding(dp(10), dp(9), dp(10), dp(9));
        logText.setTextIsSelectable(true);
        logScroll.addView(logText, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams logParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(200));
        logParams.topMargin = dp(9);
        card.addView(logScroll, logParams);
        return card;
    }

    private View buildFooter() {
        TextView footer = text("前台服务运行 · 退出界面不中断 · 仅需放行 TCP 9000", 9, COLOR_FAINT, false);
        footer.setGravity(Gravity.CENTER);
        return footer;
    }

    private void addStat(LinearLayout row, View stat) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(86), 1f);
        params.rightMargin = dp(4);
        if (row.getChildCount() > 0) {
            params.leftMargin = dp(4);
        }
        row.addView(stat, params);
    }

    private StatViews stat(String title, int accent) {
        StatViews views = new StatViews();
        LinearLayout card = column();
        card.setPadding(dp(12), dp(11), dp(12), dp(10));
        card.setBackground(rounded(COLOR_SURFACE2, dp(12), dp(1), COLOR_BORDER_SOFT));

        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(new DotView(this, 6, accent), new LinearLayout.LayoutParams(dp(12), dp(12)));
        TextView label = text(title, 9, COLOR_MUTED, false);
        label.setPadding(dp(5), 0, 0, 0);
        head.addView(label);
        card.addView(head);

        views.value = text("0 B/s", 17, COLOR_TEXT, true);
        views.value.setPadding(0, dp(6), 0, 0);
        views.value.setMaxLines(1);
        card.addView(views.value);

        views.sub = text("累计 0 B", 9, COLOR_FAINT, false);
        views.sub.setMaxLines(1);
        card.addView(views.sub);
        views.root = card;
        return views;
    }

    private void applyMode(boolean announce) {
        boolean server = modeSwitch == null || modeSwitch.selected() == 0;
        if (serverForm != null) {
            serverForm.setVisibility(server ? View.VISIBLE : View.GONE);
            clientForm.setVisibility(server ? View.GONE : View.VISIBLE);
        }
        if (modeDescription != null) {
            modeDescription.setText(server
                    ? "Windows 开 MC 服务器 · 同一端口兼容 TCP 与 Cloudflare WSS"
                    : "安卓玩 MC · 本地 TCP/UDP 19132 接入 Cloudflare / TCP");
        }
        if (mcHint != null) {
            mcHint.setVisibility(server ? View.GONE : View.VISIBLE);
        }
        updatePreview();
    }

    private void updatePreview() {
        if (localChip == null) {
            return;
        }
        boolean server = modeSwitch.selected() == 0;
        String localHost = server ? serverBindHost.getText().toString() : clientBindHost.getText().toString();
        String localPort = server ? serverPort.getText().toString() : clientPort.getText().toString();
        String peerH = server ? targetHost.getText().toString() : peerHost.getText().toString();
        String peerP = server ? targetPort.getText().toString() : peerPort.getText().toString();
        boolean wss = !server && transportSwitch != null && transportSwitch.selected() == 1;
        localChip.setText((server ? "TCP 监听  " : "本地 TCP/UDP  ")
                + blank(localHost, "—") + ":" + blank(localPort, "—"));
        peerChip.setText((server ? "目标  " : (wss ? "WSS  " : "远程 TCP  "))
                + blank(peerH, "—") + ":" + blank(peerP, "—"));
        boolean encrypted = secretField != null && secretField.getText().length() > 0;
        updateEncryptionBadge(encrypted);
        if (mcHint != null) {
            mcHint.setText(server
                    ? "基岩版 1.26+：TCP 19132 信令 + UDP 19132 数据"
                    : "Minecraft 里分开填：地址 127.0.0.1，端口 " + blank(localPort, "19132"));
        }
    }

    private void updateEncryptionBadge(boolean encrypted) {
        if (encryptionBadge == null) {
            return;
        }
        encryptionBadge.setText(encrypted ? "AES-256" : "未加密");
        encryptionBadge.setTextColor(encrypted ? COLOR_TEAL : COLOR_FAINT);
        encryptionBadge.setBackground(pillBackground(encrypted ? COLOR_TEAL : COLOR_FAINT, 24));
    }

    private void applySnapshot(TunnelBus.Snapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        TunnelState state = snapshot.state;
        int color = stateColor(state);
        if (statusDot != null) {
            statusDot.setColor(color);
            heroDot.setColor(color);
        }
        if (statusPillText != null) {
            statusPillText.setText(shortState(state));
            statusPillText.setTextColor(color);
            statusPill.setBackground(pillBackground(color, 26));
        }
        statusTitle.setText(state.label());
        statusTitle.setTextColor(state == TunnelState.ERROR ? COLOR_DANGER
                : (state == TunnelState.CONNECTED ? COLOR_SUCCESS : COLOR_TEXT));
        statusMessage.setText(snapshot.message == null ? "" : snapshot.message);

        boolean running = state == TunnelState.STARTING || state == TunnelState.WAITING
                || state == TunnelState.CONNECTED || state == TunnelState.STOPPING;
        if (state != lastState) {
            setControlsEnabled(!running);
            updateAction(state);
            updateEncryptionBadge(secretField != null && secretField.getText().length() > 0);
            updatePreview();
            if (state == TunnelState.IDLE) {
                resetStats();
            }
            lastState = state;
        }

        if (state == TunnelState.ERROR) {
            errorText.setText(snapshot.message == null ? "启动失败" : snapshot.message);
            errorText.setVisibility(View.VISIBLE);
        } else {
            errorText.setVisibility(View.GONE);
        }
        updateStats(snapshot.stats, state);
    }

    private void updateAction(TunnelState state) {
        if (state == lastActionState) {
            return;
        }
        lastActionState = state;
        switch (state) {
            case STARTING:
                styleAction("正在启动…", false, COLOR_SURFACE2, COLOR_SURFACE2);
                break;
            case STOPPING:
                styleAction("正在停止…", false, COLOR_SURFACE2, COLOR_SURFACE2);
                break;
            case WAITING:
            case CONNECTED:
                styleAction("停止隧道", true, COLOR_DANGER, 0xFFC23A55);
                break;
            case ERROR:
                styleAction("重新启动", true, COLOR_ACCENT, COLOR_ACCENT_DARK);
                break;
            default:
                styleAction("启动隧道", true, COLOR_ACCENT, COLOR_ACCENT_DARK);
                break;
        }
    }

    private void styleAction(String text, boolean enabled, int colorA, int colorB) {
        if (actionButton == null) {
            return;
        }
        actionButton.setText(text);
        actionButton.setEnabled(enabled);
        actionButton.setAlpha(enabled ? 1f : 0.62f);
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{colorA, colorB});
        shape.setCornerRadius(dp(12));
        ShapeRipple ripple = new ShapeRipple(shape, 0x40FFFFFF);
        actionButton.setBackground(ripple.drawable);
        actionButton.setTextColor(enabled ? Color.WHITE : 0xB3FFFFFF);
    }

    private void setControlsEnabled(boolean enabled) {
        if (modeSwitch != null) {
            modeSwitch.setEnabled(enabled);
        }
        if (transportSwitch != null) {
            transportSwitch.setEnabled(enabled);
        }
        EditText[] fields = {serverBindHost, serverPort, targetHost, targetPort,
                clientBindHost, clientPort, peerHost, peerPort, secretField};
        for (EditText field : fields) {
            if (field != null) {
                field.setEnabled(enabled);
                field.setAlpha(enabled ? 1f : 0.55f);
            }
        }
        if (secretToggle != null) {
            secretToggle.setEnabled(enabled);
            secretToggle.setAlpha(enabled ? 1f : 0.55f);
        }
        if (p2pUdpSwitch != null) {
            p2pUdpSwitch.setEnabled(enabled);
            p2pUdpSwitch.setAlpha(enabled ? 1f : 0.55f);
        }
        if (p2pTcpSwitch != null) {
            p2pTcpSwitch.setEnabled(enabled);
            p2pTcpSwitch.setAlpha(enabled ? 1f : 0.55f);
        }
    }

    private void updateStats(TunnelStats stats, TunnelState state) {
        if (stats == null) {
            stats = TunnelStats.EMPTY;
        }
        if (state == TunnelState.IDLE) {
            resetStats();
            return;
        }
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

        upStat.value.setText(formatRate(upRate));
        upStat.sub.setText("累计 " + formatBytes(stats.bytesUp));
        downStat.value.setText(formatRate(downRate));
        downStat.sub.setText("累计 " + formatBytes(stats.bytesDown));
        sessionStat.value.setText(String.valueOf(stats.sessions));
        sessionStat.sub.setText("UDP " + stats.udpSessions + " · TCP " + stats.tcpSessions);
        uptimeStat.value.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        uptimeStat.value.setText(formatUptime(stats.uptimeMs));
        uptimeStat.sub.setText(secretField != null && secretField.getText().length() > 0
                ? "AES-256-GCM" : "未启用加密");
        lastStats = stats;
        lastStatsAt = now;
    }

    private void resetStats() {
        upRate = 0;
        downRate = 0;
        lastStats = TunnelStats.EMPTY;
        lastStatsAt = 0;
        if (upStat != null) {
            upStat.value.setText("0 B/s");
            upStat.sub.setText("累计 0 B");
            downStat.value.setText("0 B/s");
            downStat.sub.setText("累计 0 B");
            sessionStat.value.setText("0");
            sessionStat.sub.setText("UDP 0 · TCP 0");
            uptimeStat.value.setText("00:00:00");
            uptimeStat.sub.setText("未启动");
        }
    }

    private void renderLogs(List<TunnelBus.LogEntry> logs) {
        if (logText == null) {
            return;
        }
        TunnelBus.Snapshot snapshot = TunnelBus.snapshot();
        lastLogVersion = snapshot.logVersion;
        SpannableStringBuilder builder = new SpannableStringBuilder();
        for (TunnelBus.LogEntry entry : logs) {
            appendColored(builder, timeFormat.format(new Date(entry.time)) + "  ", 0xFF687A96);
            String tag;
            int color;
            switch (entry.level) {
                case SUCCESS:
                    tag = "OK   ";
                    color = COLOR_SUCCESS;
                    break;
                case WARN:
                    tag = "WARN ";
                    color = COLOR_WARN;
                    break;
                case ERROR:
                    tag = "ERR  ";
                    color = COLOR_DANGER;
                    break;
                default:
                    tag = "INFO ";
                    color = 0xFFA9B9D1;
                    break;
            }
            appendColored(builder, tag, color);
            appendColored(builder, entry.message + "\n", 0xFFC2CFE2);
        }
        if (builder.length() == 0) {
            builder.append("等待启动 · 日志会显示在这里");
        }
        logText.setText(builder);
        logScroll.post(new Runnable() {
            @Override
            public void run() {
                logScroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private void appendColored(SpannableStringBuilder builder, String text, int color) {
        int start = builder.length();
        builder.append(text);
        builder.setSpan(new ForegroundColorSpan(color), start, builder.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private void onAction() {
        TunnelState state = lastState;
        if (state == TunnelState.STARTING || state == TunnelState.STOPPING) {
            return;
        }
        if (state == TunnelState.WAITING || state == TunnelState.CONNECTED) {
            stopTunnel();
        } else {
            startTunnel();
        }
    }

    private void startTunnel() {
        String secret = secretField.getText().toString();
        int mode = modeSwitch.selected();
        String bindHost;
        int bindPort;
        String peerH = "";
        int peerPortValue = 0;
        String targetH = "";
        int targetPortValue = 0;
        try {
            if (mode == 0) {
                bindHost = serverBindHost.getText().toString().trim();
                bindPort = parsePort(serverPort, "TCP 监听端口");
                targetH = targetHost.getText().toString().trim();
                targetPortValue = parsePort(targetPort, "目标 UDP 端口");
                if (targetH.isEmpty()) {
                    throw new IllegalArgumentException("目标 UDP 地址不能为空");
                }
            } else {
                bindHost = clientBindHost.getText().toString().trim();
                bindPort = parsePort(clientPort, "本地 TCP/UDP 端口");
                peerH = peerHost.getText().toString().trim();
                peerPortValue = parsePort(peerPort, "远程 TCP / WSS 端口");
                if (peerH.isEmpty()) {
                    throw new IllegalArgumentException("服务器地址不能为空");
                }
            }
        } catch (IllegalArgumentException e) {
            showError(e.getMessage());
            return;
        }

        saveSettings();
        errorText.setVisibility(View.GONE);
        styleAction("正在启动…", false, COLOR_SURFACE2, COLOR_SURFACE2);
        setControlsEnabled(false);
        statusTitle.setText("启动中");
        statusMessage.setText("正在请求前台服务…");

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 19132);
        }
        NotificationManager notifications = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (notifications != null && !notifications.areNotificationsEnabled()) {
            Toast.makeText(this, "通知权限未开启，部分系统会在后台清理隧道；请允许通知",
                    Toast.LENGTH_LONG).show();
        }

        Intent intent = new Intent(this, TunnelService.class);
        intent.setAction(TunnelService.ACTION_START);
        intent.putExtra(TunnelService.EXTRA_MODE, String.valueOf(mode));
        intent.putExtra(TunnelService.EXTRA_BIND_HOST, bindHost);
        intent.putExtra(TunnelService.EXTRA_BIND_PORT, String.valueOf(bindPort));
        intent.putExtra(TunnelService.EXTRA_PEER_HOST, peerH);
        intent.putExtra(TunnelService.EXTRA_PEER_PORT, String.valueOf(peerPortValue));
        intent.putExtra(TunnelService.EXTRA_TARGET_HOST, targetH);
        intent.putExtra(TunnelService.EXTRA_TARGET_PORT, String.valueOf(targetPortValue));
        intent.putExtra(TunnelService.EXTRA_SECRET, secret);
        intent.putExtra(TunnelService.EXTRA_TRANSPORT,
                String.valueOf(transportSwitch.selected()));
        intent.putExtra(TunnelService.EXTRA_P2P_UDP, p2pUdpSwitch.isChecked());
        intent.putExtra(TunnelService.EXTRA_P2P_TCP, p2pTcpSwitch.isChecked());
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }
        } catch (Exception e) {
            showError("无法启动前台服务：" + e.getMessage());
            setControlsEnabled(true);
            styleAction("启动隧道", true, COLOR_ACCENT, COLOR_ACCENT_DARK);
        }
    }

    private void stopTunnel() {
        styleAction("正在停止…", false, COLOR_SURFACE2, COLOR_SURFACE2);
        setControlsEnabled(false);
        boolean stopped = stopService(new Intent(this, TunnelService.class));
        if (!stopped) {
            TunnelBus.setState(TunnelState.IDLE, "已停止");
            applySnapshot(TunnelBus.snapshot());
        }
    }

    private int parsePort(EditText field, String label) {
        String text = field.getText().toString().trim();
        if (text.isEmpty()) {
            field.requestFocus();
            throw new IllegalArgumentException(label + "不能为空");
        }
        try {
            int port = Integer.parseInt(text);
            if (port < 1 || port > 65535) {
                field.requestFocus();
                throw new IllegalArgumentException(label + "必须在 1 - 65535 之间");
            }
            return port;
        } catch (NumberFormatException e) {
            field.requestFocus();
            throw new IllegalArgumentException(label + "必须是数字");
        }
    }

    private void requestBatteryExemption() {
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        if (power != null && power.isIgnoringBatteryOptimizations(getPackageName())) {
            Toast.makeText(this, "已允许后台运行；如果仍被清理，请在系统设置中允许自启动",
                    Toast.LENGTH_LONG).show();
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) {
                Toast.makeText(this, "请到系统设置 → 应用 → MC 隧道 → 电池，选择“不限制”",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void showError(String message) {
        String text = message == null || message.trim().isEmpty() ? "启动失败" : message.trim();
        errorText.setText(text);
        errorText.setVisibility(View.VISIBLE);
        statusMessage.setText(text);
        TunnelBus.appendLog(LogLevel.ERROR, text);
    }

    private void copyLogs() {
        ClipboardManager manager = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager != null) {
            manager.setPrimaryClip(ClipData.newPlainText("MC Tunnel Logs", logText.getText().toString()));
            Toast.makeText(this, "日志已复制", Toast.LENGTH_SHORT).show();
        }
    }

    private void loadSettings() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        serverBindHost.setText(prefs.getString("serverBindHost", "0.0.0.0"));
        serverPort.setText(prefs.getString("serverPort", "9000"));
        targetHost.setText(prefs.getString("targetHost", "127.0.0.1"));
        targetPort.setText(prefs.getString("targetPort", "19132"));
        clientBindHost.setText(prefs.getString("clientBindHost", "127.0.0.1"));
        clientPort.setText(prefs.getString("clientPort", "19132"));
        peerHost.setText(prefs.getString("peerHost", "127.0.0.1"));
        peerPort.setText(prefs.getString("peerPort", "9000"));
        modeSwitch.select(prefs.getInt("mode", 1), false);
        transportSwitch.select(prefs.getInt("transport", 0), false);
        p2pUdpSwitch.setChecked(prefs.getBoolean("p2pUdp", false));
        p2pTcpSwitch.setChecked(prefs.getBoolean("p2pTcp", false));
    }

    private void saveSettings() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        prefs.edit()
                .putInt("mode", modeSwitch.selected())
                .putString("serverBindHost", serverBindHost.getText().toString().trim())
                .putString("serverPort", serverPort.getText().toString().trim())
                .putString("targetHost", targetHost.getText().toString().trim())
                .putString("targetPort", targetPort.getText().toString().trim())
                .putString("clientBindHost", clientBindHost.getText().toString().trim())
                .putString("clientPort", clientPort.getText().toString().trim())
                .putString("peerHost", peerHost.getText().toString().trim())
                .putString("peerPort", peerPort.getText().toString().trim())
                .putInt("transport", transportSwitch.selected())
                .putBoolean("p2pUdp", p2pUdpSwitch.isChecked())
                .putBoolean("p2pTcp", p2pTcpSwitch.isChecked())
                .putBoolean("requiresSecret", secretField.getText().length() > 0)
                .apply();
    }

    @Override
    protected void onResume() {
        super.onResume();
        polling = true;
        handler.removeCallbacks(pollRunnable);
        handler.post(pollRunnable);
    }

    @Override
    protected void onPause() {
        polling = false;
        handler.removeCallbacks(pollRunnable);
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (TunnelBus.isRunning()) {
            Toast.makeText(this, "隧道会继续在前台服务中运行", Toast.LENGTH_SHORT).show();
        }
        super.onBackPressed();
    }

    private EditText editText(String hint, String value, boolean numeric) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setText(value);
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        field.setTextColor(COLOR_TEXT);
        field.setHintTextColor(COLOR_FAINT);
        field.setSingleLine(true);
        field.setSelectAllOnFocus(false);
        field.setPadding(dp(11), 0, dp(11), 0);
        field.setIncludeFontPadding(false);
        field.setGravity(Gravity.CENTER_VERTICAL);
        final GradientDrawable shape = rounded(COLOR_FIELD, dp(10), dp(1), COLOR_BORDER);
        field.setBackground(shape);
        field.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                shape.setStroke(dp(1), hasFocus ? COLOR_ACCENT : COLOR_BORDER);
            }
        });
        if (numeric) {
            field.setInputType(InputType.TYPE_CLASS_NUMBER);
            field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(5)});
            field.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        } else {
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            field.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        }
        field.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                updatePreview();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        return field;
    }

    private LinearLayout fieldGroup(String labelText, EditText host, EditText port) {
        LinearLayout group = column();
        group.setPadding(0, dp(8), 0, 0);
        group.addView(label(labelText, 9, COLOR_MUTED, false));
        LinearLayout row = row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hostParams = new LinearLayout.LayoutParams(0, dp(45), 1f);
        hostParams.topMargin = dp(5);
        row.addView(host, hostParams);

        TextView colon = text(":", 13, COLOR_FAINT, true);
        colon.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams colonParams = new LinearLayout.LayoutParams(dp(14), dp(45));
        colonParams.topMargin = dp(5);
        row.addView(colon, colonParams);

        LinearLayout.LayoutParams portParams = new LinearLayout.LayoutParams(dp(76), dp(45));
        portParams.topMargin = dp(5);
        row.addView(port, portParams);
        group.addView(row);
        return group;
    }

    private LinearLayout section(String labelText) {
        LinearLayout row = row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(4));
        View bar = new View(this);
        bar.setBackground(rounded(COLOR_ACCENT, dp(2), 0, COLOR_ACCENT));
        row.addView(bar, new LinearLayout.LayoutParams(dp(3), dp(14)));
        TextView text = text(labelText, 12, COLOR_TEXT, true);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        textParams.leftMargin = dp(7);
        row.addView(text, textParams);
        return row;
    }

    private TextView label(String text, float size, int color, boolean bold) {
        TextView view = text(text, size, color, bold);
        view.setPadding(0, dp(2), 0, 0);
        return view;
    }

    private TextView note(String text) {
        TextView view = text(text, 9.5f, COLOR_FAINT, false);
        view.setLineSpacing(dp(2), 1.05f);
        view.setPadding(0, dp(7), 0, dp(2));
        return view;
    }

    private TextView text(String text, float size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setTextColor(color);
        if (bold) {
            view.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        }
        return view;
    }

    private TextView chip(String text) {
        TextView view = text(text, 9.5f, COLOR_MUTED, false);
        view.setSingleLine(true);
        view.setEllipsize(android.text.TextUtils.TruncateAt.END);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setPadding(dp(10), dp(6), dp(10), dp(6));
        view.setBackground(rounded(COLOR_SURFACE2, dp(9), dp(1), COLOR_BORDER_SOFT));
        return view;
    }

    private LinearLayout.LayoutParams chipParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(30));
        params.topMargin = dp(6);
        return params;
    }

    private TextView smallButton(String text) {
        TextView view = text(text, 9, COLOR_MUTED, false);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(10), 0, dp(10), 0);
        view.setBackground(rounded(COLOR_SURFACE2, dp(8), dp(1), COLOR_BORDER_SOFT));
        view.setClickable(true);
        return view;
    }

    private LinearLayout card() {
        LinearLayout card = column();
        card.setPadding(dp(16), dp(15), dp(16), dp(14));
        card.setBackground(rounded(COLOR_SURFACE, dp(17), dp(1), COLOR_BORDER));
        card.setElevation(dp(1));
        return card;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private View space(int size) {
        View view = new View(this);
        view.setLayoutParams(new LinearLayout.LayoutParams(1, dp(size)));
        return view;
    }

    private GradientDrawable rounded(int fill, int radius, int strokeWidth, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(fill);
        drawable.setCornerRadius(radius);
        if (strokeWidth > 0) {
            drawable.setStroke(strokeWidth, strokeColor);
        }
        return drawable;
    }

    private GradientDrawable pillBackground(int color, int alpha) {
        GradientDrawable drawable = rounded(withAlpha(color, alpha), dp(20), dp(1), withAlpha(color, 90));
        return drawable;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private static int stateColor(TunnelState state) {
        switch (state) {
            case CONNECTED:
                return COLOR_SUCCESS;
            case WAITING:
                return COLOR_WARN;
            case STARTING:
            case STOPPING:
                return COLOR_ACCENT;
            case ERROR:
                return COLOR_DANGER;
            default:
                return COLOR_FAINT;
        }
    }

    private static String shortState(TunnelState state) {
        switch (state) {
            case STARTING:
                return "启动中";
            case WAITING:
                return "等待连接";
            case CONNECTED:
                return "已连接";
            case STOPPING:
                return "停止中";
            case ERROR:
                return "错误";
            default:
                return "未启动";
        }
    }

    private static String blank(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }

    private static String formatBytes(long bytes) {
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
        return String.format(Locale.US, "%.1f GB", value / 1024.0);
    }

    private static String formatRate(double bytesPerSecond) {
        if (bytesPerSecond < 1) {
            return "0 B/s";
        }
        return formatBytes(Math.round(bytesPerSecond)) + "/s";
    }

    private static String formatUptime(long millis) {
        long totalSeconds = Math.max(0, millis / 1000);
        long days = totalSeconds / 86400;
        long hours = (totalSeconds % 86400) / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        if (days > 0) {
            return String.format(Locale.US, "%dd %02d:%02d", days, hours, minutes);
        }
        return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static final class StatViews {
        LinearLayout root;
        TextView value;
        TextView sub;
    }

    /**
     * A tiny wrapper that produces a ripple drawable without pulling in AndroidX.
     * The field keeps the drawable typed as Drawable through the public API.
     */
    private static final class ShapeRipple {
        final RippleDrawable drawable;

        ShapeRipple(GradientDrawable shape, int rippleColor) {
            drawable = new RippleDrawable(ColorStateList.valueOf(rippleColor), shape, null);
        }
    }
}
