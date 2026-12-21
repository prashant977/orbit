package com.prashant977.orbit;

import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;

/** Last-error log so on-device failures are diagnosable without adb. */
final class CrashLog {
    private static final String FILE = "last-error.txt";
    private CrashLog() {}

    static void install(final Context context) {
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try { record(context, "uncaught on " + thread.getName(), error); }
            catch (Throwable ignored) {}
            if (previous != null) previous.uncaughtException(thread, error);
        });
    }

    static void record(Context context, String where, Throwable error) {
        try {
            StringWriter sw = new StringWriter();
            if (error != null) error.printStackTrace(new PrintWriter(sw));
            String text = System.currentTimeMillis() + " " + where + "\n" + sw;
            File f = new File(context.getFilesDir(), FILE);
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {}
    }

    static String read(Context context) {
        try {
            File f = new File(context.getFilesDir(), FILE);
            if (!f.exists() || f.length() == 0) return "";
            byte[] bytes = new byte[(int) Math.min(f.length(), 12000)];
            try (FileInputStream in = new FileInputStream(f)) {
                int n = in.read(bytes);
                if (n <= 0) return "";
                return new String(bytes, 0, n, StandardCharsets.UTF_8);
            }
        } catch (Throwable ignored) {
            return "";
        }
    }

    static void clear(Context context) {
        try { new File(context.getFilesDir(), FILE).delete(); }
        catch (Throwable ignored) {}
    }
}
