package io.udp2tcp.android;

import io.udp2tcp.core.LogLevel;
import io.udp2tcp.core.TunnelEngine;
import io.udp2tcp.core.TunnelState;
import io.udp2tcp.core.TunnelStats;

import java.util.ArrayList;
import java.util.List;

/** Process-local state bridge between the foreground service and the activity. */
final class TunnelBus {
    private static final int MAX_LOGS = 300;
    private static final Object LOCK = new Object();

    private static TunnelState state = TunnelState.IDLE;
    private static String message = "未启动";
    private static TunnelEngine engine;
    private static long logVersion;
    private static final List<LogEntry> logs = new ArrayList<LogEntry>();

    private TunnelBus() {
    }

    static final class LogEntry {
        final long time;
        final LogLevel level;
        final String message;

        LogEntry(long time, LogLevel level, String message) {
            this.time = time;
            this.level = level;
            this.message = message;
        }
    }

    static final class Snapshot {
        final TunnelState state;
        final String message;
        final TunnelStats stats;
        final List<LogEntry> logs;
        final long logVersion;
        final boolean running;

        Snapshot(TunnelState state, String message, TunnelStats stats,
                 List<LogEntry> logs, long logVersion, boolean running) {
            this.state = state;
            this.message = message;
            this.stats = stats;
            this.logs = logs;
            this.logVersion = logVersion;
            this.running = running;
        }
    }

    static void reset() {
        synchronized (LOCK) {
            state = TunnelState.IDLE;
            message = "未启动";
            engine = null;
            logs.clear();
            logVersion++;
        }
    }

    static void setEngine(TunnelEngine next) {
        synchronized (LOCK) {
            engine = next;
        }
    }

    static void setState(TunnelState next, String text) {
        synchronized (LOCK) {
            state = next;
            message = text == null ? "" : text;
        }
    }

    static void appendLog(LogLevel level, String text) {
        synchronized (LOCK) {
            logs.add(new LogEntry(System.currentTimeMillis(), level, text));
            while (logs.size() > MAX_LOGS) {
                logs.remove(0);
            }
            logVersion++;
        }
    }

    static void clearLogs() {
        synchronized (LOCK) {
            logs.clear();
            logVersion++;
        }
    }

    static boolean isRunning() {
        synchronized (LOCK) {
            return engine != null && engine.isRunning();
        }
    }

    static Snapshot snapshot() {
        synchronized (LOCK) {
            TunnelStats current = engine == null ? TunnelStats.EMPTY : engine.snapshot();
            return new Snapshot(state, message, current, new ArrayList<LogEntry>(logs),
                    logVersion, engine != null && engine.isRunning());
        }
    }
}
