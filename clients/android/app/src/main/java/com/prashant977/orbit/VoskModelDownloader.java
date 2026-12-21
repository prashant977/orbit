package com.prashant977.orbit;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import com.prashant977.orbit.engine.TaskTrace;
import com.prashant977.orbit.engine.VoskModelStore;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * In-app Vosk model download (v2.1): resumable (HTTP Range on a .part
 * file), progress callbacks, unzip + validation, retry by tapping
 * again. Model stays in app-private storage; APK stays small.
 */
final class VoskModelDownloader {

    interface Callback {
        void onProgress(int percent, String note);
        void onDone(String note);
        void onError(String message);
    }

    private static volatile boolean downloading;

    private VoskModelDownloader() {}

    static boolean isDownloading() { return downloading; }

    static void download(Context context, Callback callback) {
        if (downloading) {
            callback.onError("Vosk model download already running");
            return;
        }
        downloading = true;
        Context app = context.getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            String modelId = OrbitPrefs.voskModel(app);
            VoskModelStore.Spec spec = VoskModelStore.specFor(modelId);
            File filesDir = app.getFilesDir();
            File part = VoskModelStore.partFile(filesDir, modelId);
            File zip = VoskModelStore.zipFile(filesDir, modelId);
            File dir = VoskModelStore.modelDir(filesDir, modelId);
            try {
                if (VoskModelStore.isModelReady(dir)) {
                    main.post(() -> callback.onDone(
                            "Vosk model already ready ✓"));
                    return;
                }
                File parent = part.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                long have = part.isFile() ? part.length() : 0;
                if (have >= spec.zipBytes) {
                    // Complete .part from an interrupted unzip: reuse it.
                    if (!part.renameTo(zip)) {
                        throw new java.io.IOException(
                                "could not finish downloaded model file");
                    }
                } else {
                    HttpURLConnection conn = (HttpURLConnection)
                            new URL(spec.url).openConnection();
                    conn.setConnectTimeout(15_000);
                    conn.setReadTimeout(30_000);
                    if (have > 0) {
                        conn.setRequestProperty("Range", "bytes=" + have + "-");
                    }
                    int code = conn.getResponseCode();
                    boolean append = have > 0 && code == 206;
                    if (code != 200 && code != 206) {
                        throw new java.io.IOException(
                                "download HTTP " + code);
                    }
                    if (!append) have = 0;
                    long total = spec.zipBytes;
                    TaskTrace.log("vosk model download start " + modelId
                            + " resumeFrom=" + have + " total=" + total);
                    try (InputStream in = new BufferedInputStream(
                            conn.getInputStream());
                         OutputStream out = new FileOutputStream(part, append)) {
                        byte[] buffer = new byte[64 * 1024];
                        long done = have;
                        int lastPct = -1;
                        int read;
                        while ((read = in.read(buffer)) > 0) {
                            out.write(buffer, 0, read);
                            done += read;
                            int pct = (int) Math.min(99,
                                    done * 100 / total);
                            if (pct != lastPct) {
                                lastPct = pct;
                                final int p = pct;
                                main.post(() -> callback.onProgress(p,
                                        "Downloading Vosk model… " + p
                                                + "% (" + spec.sizeLabel()
                                                + ", Wi-Fi recommended)"));
                            }
                        }
                    } finally {
                        conn.disconnect();
                    }
                    if (part.length() < spec.zipBytes * 0.95) {
                        throw new java.io.IOException("download incomplete ("
                                + part.length() + " bytes) — tap Download "
                                + "again to resume");
                    }
                    if (zip.exists()) zip.delete();
                    if (!part.renameTo(zip)) {
                        throw new java.io.IOException(
                                "could not finish downloaded model file");
                    }
                }
                main.post(() -> callback.onProgress(99,
                        "Unpacking Vosk model…"));
                VoskModelStore.deleteTree(dir);
                int files = VoskModelStore.unzipModel(zip, dir);
                if (!VoskModelStore.isModelReady(dir)) {
                    throw new java.io.IOException(
                            "model unpacked but incomplete (" + files
                                    + " files) — delete and retry");
                }
                zip.delete();
                TaskTrace.log("vosk model ready " + modelId
                        + " files=" + files);
                main.post(() -> callback.onDone(
                        "Vosk model ready ✓ Ab Always Listening ON karo "
                                + "aur bolo: Hey Orbit"));
            } catch (Exception e) {
                String message = "Vosk model download failed: "
                        + e.getMessage() + " — tap Download again to "
                        + "resume (progress is kept)";
                TaskTrace.log(message);
                main.post(() -> callback.onError(message));
            } finally {
                downloading = false;
            }
        }, "orbit-vosk-download").start();
    }
}
