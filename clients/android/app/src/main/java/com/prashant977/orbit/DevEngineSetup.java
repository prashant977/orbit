package com.prashant977.orbit;

import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import java.io.File;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Termux + tiny Orbit Brain setup (v2.0). Code Studio/VS Code and the
 * Coder model are deferred to a later phase; only Qwen2.5-0.5B/1.5B
 * Instruct Brain downloads remain. Nothing runs silently: guided
 * one-tap install/copy/download with user review in Termux.
 */
final class DevEngineSetup {

    static final String TERMUX_FDROID_URL = "https://f-droid.org/en/packages/com.termux/";
    // v1.0 Fast Planner (non-coder, verified HF bartowski 2026-12-20):
    // Qwen2.5-1.5B-Instruct Q4_K_M ~986 MB; 0.5B Q4_K_M ~0.40 GB.
    static final String PLANNER_15B_FILE = "Qwen2.5-1.5B-Instruct-Q4_K_M.gguf";
    static final String PLANNER_05B_FILE = "Qwen2.5-0.5B-Instruct-Q4_K_M.gguf";
    static final String PLANNER_15B_URL =
            "https://huggingface.co/bartowski/Qwen2.5-1.5B-Instruct-GGUF"
            + "/resolve/main/" + PLANNER_15B_FILE;
    static final String PLANNER_05B_URL =
            "https://huggingface.co/bartowski/Qwen2.5-0.5B-Instruct-GGUF"
            + "/resolve/main/" + PLANNER_05B_FILE;
    static final long PLANNER_15B_BYTES = 986_000_000L;
    static final long PLANNER_05B_BYTES = 400_000_000L;
    // Orbit Brain alternatives (verified HF bartowski 2026-12-20):
    // SmolLM2-360M Q4_K_M 271 MB (English, fastest, weak Hindi);
    // Llama-3.2-1B Q4_K_M 808 MB (stronger, slower, Hindi weaker than Qwen).
    static final String BRAIN_SMOL_FILE = "SmolLM2-360M-Instruct-Q4_K_M.gguf";
    static final String BRAIN_SMOL_URL =
            "https://huggingface.co/bartowski/SmolLM2-360M-Instruct-GGUF"
            + "/resolve/main/" + BRAIN_SMOL_FILE;
    static final String BRAIN_LLAMA_FILE = "Llama-3.2-1B-Instruct-Q4_K_M.gguf";
    static final String BRAIN_LLAMA_URL =
            "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF"
            + "/resolve/main/" + BRAIN_LLAMA_FILE;

    private DevEngineSetup() {}

    static boolean isTermuxInstalled(Context context) {
        try {
            context.getPackageManager().getPackageInfo(DevTools.TERMUX_PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    static void openTermuxInstallPage(Context context) {
        DevTools.openUrl(context, TERMUX_FDROID_URL);
    }

    /** Human download status for a DownloadManager id, with stuck help. */
    static String downloadStatus(Context context, long id) {
        DownloadManager dm = (DownloadManager)
                context.getSystemService(Context.DOWNLOAD_SERVICE);
        if (dm == null) return "DownloadManager unavailable.";
        long useId = id;
        if (useId < 0) useId = findModelDownloadId(dm);
        if (useId < 0) {
            if (isPlannerDownloaded(true) || isPlannerDownloaded(false)) {
                return "Model already downloaded ✓ in Downloads/Orbit.";
            }
            return "No model download started yet. Tap a model download button above.";
        }
        try (Cursor c = dm.query(new DownloadManager.Query().setFilterById(useId))) {
            if (c == null || !c.moveToFirst()) {
                if (isPlannerDownloaded(true) || isPlannerDownloaded(false)) {
                    return "Model already downloaded ✓ in Downloads/Orbit.";
                }
                return "Download not found (finished or cleared). "
                        + "If the model file is missing, tap download again.";
            }
            int status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            int reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON));
            long done = c.getLong(c.getColumnIndexOrThrow(
                    DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
            long total = c.getLong(c.getColumnIndexOrThrow(
                    DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
            switch (status) {
                case DownloadManager.STATUS_SUCCESSFUL:
                    return "Download complete ✓ (" + mb(done) + "). "
                            + "Now copy + run the Brain start command in Termux.";
                case DownloadManager.STATUS_FAILED:
                    return "Download failed: " + reasonName(reason)
                            + " (" + percent(done, total) + "). Check Wi-Fi/storage, "
                            + "then tap the Brain download button again.";
                case DownloadManager.STATUS_PAUSED:
                    return "Download paused at " + percent(done, total)
                            + " (" + mb(done) + " / " + mb(total) + "): "
                            + reasonName(reason) + ". It resumes when Wi-Fi/storage "
                            + "is back; if it stays stuck, download again.";
                case DownloadManager.STATUS_PENDING:
                    return "Download queued… (waiting for network/DownloadManager). "
                            + "Keep Wi-Fi on; check again in a minute.";
                default:
                    return "Downloading… " + percent(done, total)
                            + " (" + mb(done) + " / " + mb(total) + "). "
                            + "Large file: keep Wi-Fi on and phone plugged in. "
                            + "If % does not move for 5 minutes, tap Retry.";
            }
        } catch (Exception e) {
            return "Download status unavailable: " + e.getMessage();
        }
    }

    /** Find an earlier Orbit model download when the id was lost (app restart). */
    private static long findModelDownloadId(DownloadManager dm) {
        try (Cursor c = dm.query(new DownloadManager.Query())) {
            if (c == null) return -1;
            int idCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID);
            int titleCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE);
            int uriCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI);
            long found = -1;
            while (c.moveToNext()) {
                String title = c.getString(titleCol);
                String uri = c.getString(uriCol);
                if ("Orbit Fast Planner model".equals(title) || "Orbit Brain model".equals(title)
                        || (uri != null && uri.contains("Orbit/")
                        && uri.endsWith(".gguf"))) {
                    found = c.getLong(idCol); // keep the most recent match
                }
            }
            return found;
        } catch (Exception e) {
            return -1;
        }
    }

    private static String reasonName(int reason) {
        switch (reason) {
            case DownloadManager.PAUSED_WAITING_TO_RETRY:
                return "waiting to retry (network)";
            case DownloadManager.PAUSED_WAITING_FOR_NETWORK:
                return "waiting for network";
            case DownloadManager.PAUSED_QUEUED_FOR_WIFI:
                return "queued for Wi-Fi";
            case DownloadManager.PAUSED_UNKNOWN:
                return "paused (unknown reason)";
            case DownloadManager.ERROR_INSUFFICIENT_SPACE:
                return "not enough storage space";
            case DownloadManager.ERROR_DEVICE_NOT_FOUND:
                return "storage not found";
            case DownloadManager.ERROR_HTTP_DATA_ERROR:
                return "network data error";
            case DownloadManager.ERROR_TOO_MANY_REDIRECTS:
                return "too many redirects";
            case DownloadManager.ERROR_UNHANDLED_HTTP_CODE:
                return "server HTTP error";
            case DownloadManager.ERROR_FILE_ERROR:
                return "file error";
            case DownloadManager.ERROR_CANNOT_RESUME:
                return "cannot resume";
            default:
                return "reason " + reason;
        }
    }

    private static String percent(long done, long total) {
        return total > 0 ? (done * 100 / total) + "%" : "…";
    }

    private static String mb(long bytes) {
        return bytes <= 0 ? "?" : String.format("%.0f MB", bytes / 1_000_000.0);
    }

    static File plannerFile(boolean tiny) {
        File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "Orbit");
        return new File(dir, tiny ? PLANNER_05B_FILE : PLANNER_15B_FILE);
    }
    static boolean isPlannerDownloaded(boolean tiny) {
        File f = plannerFile(tiny);
        long expected = tiny ? PLANNER_05B_BYTES : PLANNER_15B_BYTES;
        return f.exists() && f.length() > expected * 0.9;
    }
    static long downloadPlanner(Context context, boolean tiny) {
        if (isPlannerDownloaded(tiny)) return -1;
        try {
            DownloadManager dm = (DownloadManager)
                    context.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) return -1;
            String file = tiny ? PLANNER_05B_FILE : PLANNER_15B_FILE;
            DownloadManager.Request request = new DownloadManager.Request(
                    Uri.parse(tiny ? PLANNER_05B_URL : PLANNER_15B_URL));
            request.setTitle("Orbit Fast Planner model");
            request.setDescription(file + " (Qwen2.5 Instruct, open-source)");
            request.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS, "Orbit/" + file);
            request.setAllowedOverMetered(true);
            return dm.enqueue(request);
        } catch (Exception e) { return -1; }
    }
    static long downloadBrainFile(Context context, String url, String file) {
        try {
            DownloadManager dm = (DownloadManager)
                    context.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) return -1;
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
            r.setTitle("Orbit Brain model");
            r.setDescription(file);
            r.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            r.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS, "Orbit/" + file);
            r.setAllowedOverMetered(true);
            return dm.enqueue(r);
        } catch (Exception e) { return -1; }
    }

    /** Orbit Brain llama-server command (Nothing Phone 1 tuned). */
    static String plannerStartCommand(boolean tiny) {
        String file = tiny ? PLANNER_05B_FILE : PLANNER_15B_FILE;
        String alias = tiny ? "qwen2.5-0.5b-instruct" : "qwen2.5-1.5b-instruct";
        return "termux-setup-storage\n"
                + "cp ~/storage/downloads/Orbit/" + file + " ~/planner.gguf\n"
                + "tmux kill-session -t local-ai 2>/dev/null; "
                + "tmux new-session -d -s local-ai 'llama-server -m ~/planner.gguf "
                + "--host 127.0.0.1 --port 8081 -c 1024 -t 4 --threads-batch 8 "
                + "-b 512 -ub 256 --parallel 1 --alias " + alias + "'\n"
                + "# Fast Planner: http://127.0.0.1:8081 alias=" + alias + "\n"
                + "# Agar --alias error aaye to purana llama.cpp hai: --alias "
                + alias + " hata kar chalao.\n";
    }

    interface ReachableCallback { void onResult(boolean reachable); }

    /** Async port check for llama-server (8081). */
    static void checkReachable(int port, ReachableCallback callback) {
        checkReachable("127.0.0.1", port, callback);
    }

    static void checkReachable(String host, int port, ReachableCallback callback) {
        new Thread(() -> {
            boolean ok = false;
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(
                        host == null || host.trim().isEmpty()
                                ? "127.0.0.1" : host.trim(), port), 1200);
                ok = true;
            } catch (Exception ignored) {}
            final boolean result = ok;
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .post(() -> callback.onResult(result));
        }, "orbit-port-check-" + port).start();
    }
}
