package io.udp2tcp.win;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Properties;

final class SettingsStore {
    private SettingsStore() {
    }

    static File file() {
        String override = System.getProperty("udp2tcp.settings");
        if (override != null && !override.trim().isEmpty()) {
            return new File(override.trim());
        }
        String appData = System.getenv("APPDATA");
        File base = appData == null || appData.trim().isEmpty()
                ? new File(System.getProperty("user.home"), ".udp2tcp")
                : new File(appData, "UDP2TCP");
        return new File(base, "settings.properties");
    }

    static Properties load() {
        Properties properties = new Properties();
        File file = file();
        if (!file.isFile()) {
            return properties;
        }
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            properties.load(in);
        } catch (IOException ignored) {
            // Corrupt or unreadable settings fall back to defaults.
        } finally {
            close(in);
        }
        return properties;
    }

    static void save(Properties properties) {
        File file = file();
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            return;
        }
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(file);
            properties.store(out, "UDP2TCP desktop settings (shared secret is never stored)");
        } catch (IOException ignored) {
            // Settings are a convenience; never block the UI on them.
        } finally {
            close(out);
        }
    }

    static String get(Properties properties, String key, String fallback) {
        String value = properties.getProperty(key);
        return value == null || value.trim().isEmpty() ? fallback : value;
    }

    static int getInt(Properties properties, String key, int fallback) {
        try {
            return Integer.parseInt(properties.getProperty(key, String.valueOf(fallback)).trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static void close(java.io.Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (IOException ignored) {
                // best effort
            }
        }
    }
}
