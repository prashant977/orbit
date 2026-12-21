package com.prashant977.orbit.engine;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Vosk model catalogue + on-disk validation/unzip (v2.1).
 * Pure Java (java.io only), unit-tested with fixture zips.
 *
 * Models (official Alpha Cephei list, Apache 2.0, verified
 * 2026-12-20): Indian English small 36 MB zip for English wake
 * phrases, Hindi small 42 MB zip for Devanagari wake phrases.
 * Downloaded in-app to app-private storage; never bundled in APK.
 */
public final class VoskModelStore {

    private VoskModelStore() {}

    public static final class Spec {
        public final String id;
        public final String label;
        public final String url;
        public final long zipBytes;
        Spec(String id, String label, String url, long zipBytes) {
            this.id = id; this.label = label;
            this.url = url; this.zipBytes = zipBytes;
        }
        public String zipFileName() { return id + ".zip"; }
        public String sizeLabel() {
            return Math.round(zipBytes / 1_000_000.0) + " MB";
        }
    }

    public static final Spec EN_IN = new Spec(
            VoskWakeGrammar.MODEL_EN_IN,
            "Indian English (recommended for Hey/Hello Orbit)",
            "https://alphacephei.com/vosk/models/"
                    + "vosk-model-small-en-in-0.4.zip",
            37_573_330L);
    public static final Spec HI = new Spec(
            VoskWakeGrammar.MODEL_HI,
            "Hindi (ऑर्बिट सुनो)",
            "https://alphacephei.com/vosk/models/"
                    + "vosk-model-small-hi-0.22.zip",
            44_458_845L);

    public static Spec specFor(String modelId) {
        return HI.id.equals(modelId) ? HI : EN_IN;
    }

    /** Directory a model unpacks into under the app files dir. */
    public static File modelDir(File filesDir, String modelId) {
        return new File(new File(filesDir, "vosk"), modelId);
    }

    public static File zipFile(File filesDir, String modelId) {
        return new File(new File(filesDir, "vosk"),
                modelId + ".zip");
    }

    public static File partFile(File filesDir, String modelId) {
        return new File(new File(filesDir, "vosk"),
                modelId + ".zip.part");
    }

    /**
     * A usable Vosk model needs the acoustic model, config and graph.
     * Checked before the native loader ever sees the path, so a
     * half-downloaded model reports "not ready" instead of crashing.
     */
    public static boolean isModelReady(File dir) {
        if (dir == null || !dir.isDirectory()) return false;
        return nonEmpty(new File(dir, "am/final.mdl"))
                && nonEmpty(new File(dir, "conf/model.conf"))
                && nonEmpty(new File(dir, "graph/HCLr.fst"))
                && nonEmpty(new File(dir, "graph/Gr.fst"));
    }

    private static boolean nonEmpty(File f) {
        return f.isFile() && f.length() > 0;
    }

    /** Total bytes under a directory (model status display). */
    public static long dirBytes(File dir) {
        if (dir == null || !dir.exists()) return 0;
        if (dir.isFile()) return dir.length();
        long total = 0;
        File[] kids = dir.listFiles();
        if (kids != null) for (File kid : kids) total += dirBytes(kid);
        return total;
    }

    /**
     * Unzip a model archive into {@code destDir}, stripping the single
     * top-level folder the official zips contain. Zip-slip safe:
     * entries escaping destDir are rejected. Returns files written.
     */
    public static int unzipModel(File zip, File destDir) throws IOException {
        if (!destDir.exists() && !destDir.mkdirs()) {
            throw new IOException("cannot create " + destDir);
        }
        String destCanonical = destDir.getCanonicalPath();
        int written = 0;
        byte[] buffer = new byte[64 * 1024];
        try (InputStream in = new BufferedInputStream(new FileInputStream(zip));
             ZipInputStream zis = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName().replace('\\', '/');
                int slash = name.indexOf('/');
                // Strip "vosk-model-.../" top folder when present.
                String relative = slash >= 0 ? name.substring(slash + 1) : name;
                if (relative.isEmpty()) continue;
                File out = new File(destDir, relative);
                if (!out.getCanonicalPath().startsWith(destCanonical)) {
                    throw new IOException("unsafe zip entry: " + name);
                }
                if (entry.isDirectory()) {
                    out.mkdirs();
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                try (OutputStream os = new BufferedOutputStream(
                        new FileOutputStream(out))) {
                    int read;
                    while ((read = zis.read(buffer)) > 0) {
                        os.write(buffer, 0, read);
                    }
                }
                written++;
            }
        }
        return written;
    }

    /** Delete a directory tree; returns true when fully gone. */
    public static boolean deleteTree(File file) {
        if (file == null || !file.exists()) return true;
        if (file.isDirectory()) {
            File[] kids = file.listFiles();
            if (kids != null) for (File kid : kids) deleteTree(kid);
        }
        return file.delete();
    }
}
