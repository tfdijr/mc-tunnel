package io.udp2tcp.win;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.Font;

public final class WindowsApp {
    private WindowsApp() {
    }

    public static void main(String[] args) {
        System.setProperty("awt.useSystemAAFontSettings", "on");
        System.setProperty("swing.aatext", "true");
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread thread, Throwable error) {
                writeCrash(thread.getName(), error);
            }
        });
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                try {
                    UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
                } catch (Exception ignored) {
                    // The custom-rendered UI does not depend on the look and feel.
                }
                UIManager.put("OptionPane.messageFont", Theme.font(Font.PLAIN, 13));
                UIManager.put("OptionPane.buttonFont", Theme.font(Font.PLAIN, 12));
                try {
                    new MainFrame().setVisible(true);
                } catch (Throwable error) {
                    writeCrash("main-edt", error);
                    throw error;
                }
            }
        });
    }

    private static void writeCrash(String thread, Throwable error) {
        try {
            java.io.File file = new java.io.File(System.getProperty("user.home"), "udp2tcp-crash.log");
            java.io.FileWriter writer = new java.io.FileWriter(file, true);
            writer.write("--- " + new java.util.Date() + " thread=" + thread + " ---\n");
            java.io.PrintWriter printer = new java.io.PrintWriter(writer);
            error.printStackTrace(printer);
            printer.flush();
            printer.close();
        } catch (Throwable ignored) {
            // Last-resort diagnostics must not mask the original failure.
        }
    }
}
