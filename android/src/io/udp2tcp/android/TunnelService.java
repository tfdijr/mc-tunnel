package io.udp2tcp.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import io.udp2tcp.core.LogLevel;
import io.udp2tcp.core.TunnelConfig;
import io.udp2tcp.core.TunnelEngine;
import io.udp2tcp.core.TunnelException;
import io.udp2tcp.core.TunnelListener;
import io.udp2tcp.core.TunnelMode;
import io.udp2tcp.core.TunnelState;
import io.udp2tcp.core.TunnelTransport;

public final class TunnelService extends Service implements TunnelListener {
    static final String ACTION_START = "io.udp2tcp.android.START";
    static final String ACTION_STOP = "io.udp2tcp.android.STOP";
    static final String EXTRA_MODE = "mode";
    static final String EXTRA_BIND_HOST = "bindHost";
    static final String EXTRA_BIND_PORT = "bindPort";
    static final String EXTRA_PEER_HOST = "peerHost";
    static final String EXTRA_PEER_PORT = "peerPort";
    static final String EXTRA_TARGET_HOST = "targetHost";
    static final String EXTRA_TARGET_PORT = "targetPort";
    static final String EXTRA_SECRET = "secret";
    static final String EXTRA_TRANSPORT = "transport";
    static final String EXTRA_P2P_UDP = "p2pUdp";
    static final String EXTRA_P2P_TCP = "p2pTcp";

    private static final String CHANNEL_ID = "mc_tunnel";
    private static final int NOTIFICATION_ID = 19132;
    private static final String PREFS = "mc_tunnel_settings";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile TunnelEngine engine;
    private volatile boolean destroyed;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private String endpointSummary = "MC 隧道";
    private TunnelState lastState = TunnelState.IDLE;
    private String lastMessage = "";

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        startForeground(NOTIFICATION_ID, buildNotification(TunnelState.STARTING, "正在准备隧道…"));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_START.equals(intent.getAction())) {
            startFromIntent(intent);
        } else {
            startFromPreferences();
        }
        return START_STICKY;
    }

    private void startFromIntent(Intent intent) {
        String mode = intent.getStringExtra(EXTRA_MODE);
        String bindHost = intent.getStringExtra(EXTRA_BIND_HOST);
        String bindPort = intent.getStringExtra(EXTRA_BIND_PORT);
        String peerHost = intent.getStringExtra(EXTRA_PEER_HOST);
        String peerPort = intent.getStringExtra(EXTRA_PEER_PORT);
        String targetHost = intent.getStringExtra(EXTRA_TARGET_HOST);
        String targetPort = intent.getStringExtra(EXTRA_TARGET_PORT);
        String secret = intent.getStringExtra(EXTRA_SECRET);
        String transport = intent.getStringExtra(EXTRA_TRANSPORT);
        boolean p2pUdp = intent.getBooleanExtra(EXTRA_P2P_UDP, false);
        boolean p2pTcp = intent.getBooleanExtra(EXTRA_P2P_TCP, false);
        startTunnel(mode, bindHost, bindPort, peerHost, peerPort, targetHost, targetPort,
                secret, transport, p2pUdp, p2pTcp);
    }

    private void startFromPreferences() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!prefs.contains("mode")) {
            TunnelBus.setState(TunnelState.ERROR, "没有可恢复的配置，请打开应用重新启动");
            updateNotification();
            return;
        }
        if (prefs.getBoolean("requiresSecret", false)) {
            TunnelBus.setState(TunnelState.ERROR, "应用被系统重启，请打开应用重新输入共享密钥");
            TunnelBus.appendLog(LogLevel.WARN, "后台被系统重建；为避免降级为明文，未自动重连。");
            updateNotification();
            return;
        }
        String mode = prefs.getString("mode", "1");
        boolean client = "1".equals(mode);
        startTunnel(mode,
                prefs.getString(client ? "clientBindHost" : "serverBindHost",
                        client ? "127.0.0.1" : "0.0.0.0"),
                prefs.getString(client ? "clientPort" : "serverPort",
                        client ? "19132" : "9000"),
                prefs.getString("peerHost", "127.0.0.1"),
                prefs.getString("peerPort", "9000"),
                prefs.getString("targetHost", "127.0.0.1"),
                prefs.getString("targetPort", "19132"),
                "", prefs.getString("transport", "0"),
                prefs.getBoolean("p2pUdp", false), prefs.getBoolean("p2pTcp", false));
    }

    private void startTunnel(String mode, String bindHost, String bindPort,
                             String peerHost, String peerPort,
                             String targetHost, String targetPort, String secret, String transport,
                             boolean p2pUdp, boolean p2pTcp) {
        stopEngine();
        TunnelBus.reset();
        TunnelBus.setState(TunnelState.STARTING, "正在启动…");
        updateNotification();
        final TunnelConfig config;
        try {
            boolean server = !"1".equals(mode);
            int localPort = parsePort(bindPort, "本地端口");
            if (server) {
                config = new TunnelConfig(TunnelMode.SERVER, bindHost, localPort,
                        "", 0, targetHost, parsePort(targetPort, "目标 TCP/UDP 端口"),
                        secret == null ? "" : secret,
                        TunnelConfig.DEFAULT_CONNECT_TIMEOUT_MS,
                        TunnelConfig.DEFAULT_SESSION_IDLE_MS,
                        TunnelConfig.DEFAULT_MAX_SESSIONS,
                        TunnelTransport.TCP, "/tunnel", p2pUdp, p2pTcp);
            } else {
                TunnelTransport modeTransport = "1".equals(transport)
                        ? TunnelTransport.WSS : TunnelTransport.TCP;
                config = new TunnelConfig(TunnelMode.CLIENT, bindHost, localPort,
                        peerHost, parsePort(peerPort, "远程 TCP/WSS 端口"),
                        "", 0, secret == null ? "" : secret,
                        TunnelConfig.DEFAULT_CONNECT_TIMEOUT_MS,
                        TunnelConfig.DEFAULT_SESSION_IDLE_MS,
                        TunnelConfig.DEFAULT_MAX_SESSIONS,
                        modeTransport, "/tunnel", p2pUdp, p2pTcp);
            }
        } catch (IllegalArgumentException e) {
            fail(e.getMessage());
            return;
        }
        endpointSummary = config.mode() == TunnelMode.SERVER
                ? "TCP " + config.localEndpoint() + " → UDP " + config.targetHost() + ":" + config.targetPort()
                : "本地 TCP/UDP " + config.localEndpoint() + " → TCP " + config.peerHost() + ":" + config.peerPort();
        acquireLocks();
        TunnelBus.appendLog(LogLevel.INFO, "启动 " + config.mode().label() + " · " + endpointSummary
                + (config.encrypted() ? " · AES-256-GCM" : " · 未加密"));

        final TunnelEngine next = new TunnelEngine(config, this);
        engine = next;
        TunnelBus.setEngine(next);
        Thread starter = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    next.start();
                } catch (TunnelException e) {
                    if (!destroyed && engine == next) {
                        fail(e.getMessage());
                    }
                }
            }
        }, "mc-tunnel-start");
        starter.setDaemon(true);
        starter.start();
    }

    private void fail(String message) {
        TunnelBus.setState(TunnelState.ERROR, message == null ? "启动失败" : message);
        TunnelBus.appendLog(LogLevel.ERROR, message == null ? "启动失败" : message);
        releaseLocks();
        updateNotification();
    }

    private int parsePort(String text, String label) {
        try {
            int port = Integer.parseInt(text == null ? "" : text.trim());
            if (port < 1 || port > 65535) {
                throw new NumberFormatException();
            }
            return port;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(label + "必须在 1 - 65535 之间");
        }
    }

    private void stopEngine() {
        TunnelEngine current = engine;
        engine = null;
        TunnelBus.setEngine(null);
        if (current != null) {
            current.stop();
        }
        releaseLocks();
    }

    private void acquireLocks() {
        try {
            if (wakeLock == null) {
                PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
                if (power != null) {
                    wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MC:TunnelCpu");
                    wakeLock.setReferenceCounted(false);
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) {
                wakeLock.acquire(12 * 60 * 60 * 1000L);
            }
            if (wifiLock == null) {
                WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                if (wifi != null) {
                    wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "MC:TunnelWifi");
                    wifiLock.setReferenceCounted(false);
                }
            }
            if (wifiLock != null && !wifiLock.isHeld()) {
                wifiLock.acquire();
            }
        } catch (Exception ignored) {
            // Foreground service is still the primary keepalive mechanism.
        }
    }

    private void releaseLocks() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) {
            // best effort
        }
        try {
            if (wifiLock != null && wifiLock.isHeld()) {
                wifiLock.release();
            }
        } catch (Exception ignored) {
            // best effort
        }
    }

    @Override
    public void onStateChanged(final TunnelState state, final String message) {
        lastState = state;
        lastMessage = message;
        TunnelBus.setState(state, message);
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                updateNotification();
            }
        });
    }

    @Override
    public void onLog(LogLevel level, String message) {
        TunnelBus.appendLog(level, message);
    }

    private void updateNotification() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.notify(NOTIFICATION_ID, buildNotification(TunnelBus.snapshot().state, lastMessage));
        }
    }

    private Notification buildNotification(TunnelState state, String message) {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent content = PendingIntent.getActivity(this, 1, open, flags);

        Intent stop = new Intent(this, StopReceiver.class);
        stop.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getBroadcast(this, 2, stop, flags);

        String title = "MC 隧道 · " + stateLabel(state);
        String text = endpointSummary;
        if (message != null && !message.trim().isEmpty() && state != TunnelState.IDLE) {
            text = text + " · " + message;
        }
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(R.drawable.ic_stat_tunnel)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(content)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(R.drawable.ic_stat_tunnel, getString(R.string.notification_stop), stopPending);
        if (state == TunnelState.ERROR) {
            builder.setColor(0xFFFF5B77);
        } else if (state == TunnelState.CONNECTED) {
            builder.setColor(0xFF26D3A8);
        } else {
            builder.setColor(0xFF4D89FF);
        }
        return builder.build();
    }

    private static String stateLabel(TunnelState state) {
        switch (state) {
            case CONNECTED: return "已连接";
            case WAITING: return "等待连接";
            case STARTING: return "启动中";
            case STOPPING: return "停止中";
            case ERROR: return "错误";
            default: return "未启动";
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) {
            return;
        }
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.channel_description));
        channel.setShowBadge(false);
        channel.setSound(null, null);
        manager.createNotificationChannel(channel);
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        stopEngine();
        TunnelBus.setState(TunnelState.IDLE, "已停止");
        stopForeground(true);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
