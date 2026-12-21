package com.prashant977.orbit;

import com.prashant977.orbit.engine.AudioLevel;
import com.prashant977.orbit.engine.AudioPreprocessor;
import com.prashant977.orbit.engine.WakeCalibration;
import com.prashant977.orbit.engine.ListeningStateMachine;
import com.prashant977.orbit.engine.VoskModelStore;
import com.prashant977.orbit.engine.VoskWakeGrammar;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * v2.1 Vosk wake sandbox tests: grammar matching, Vosk JSON parsing,
 * audio level/silence, model validation + unzip fixtures (incl.
 * zip-slip), wake state transitions. Native Vosk decoding and real
 * mic behaviour need the Nothing Phone 1.
 */
public final class VoskWakeTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        // --- Grammar ---
        String en = VoskWakeGrammar.grammarJson(VoskWakeGrammar.MODEL_EN_IN);
        check(en.contains("\"hey orbit\"") && en.contains("\"hello orbit\"")
                && en.contains("\"hi orbit\"") && en.contains("\"orbit suno\"")
                && en.contains("\"[unk]\""), "en grammar phrases");
        String hi = VoskWakeGrammar.grammarJson(VoskWakeGrammar.MODEL_HI);
        check(hi.contains("ऑर्बिट सुनो") && hi.contains("[unk]"),
                "hi grammar phrases");

        // --- Vosk JSON extraction ---
        check(VoskWakeGrammar.extractText(
                "{\"partial\" : \"hey orbit\"}").equals("hey orbit"),
                "partial extract");
        check(VoskWakeGrammar.extractText(
                "{\"text\" : \"hello orbit\"}").equals("hello orbit"),
                "text extract");
        check(VoskWakeGrammar.extractText(
                "{\"partial\" : \"\"}").isEmpty(), "empty partial");
        check(VoskWakeGrammar.extractText(null).isEmpty(), "null json");
        check(VoskWakeGrammar.extractText(
                "{\"text\" : \"\\u0913\\u0930\\u094d\\u092c\\u093f\\u091f\"}")
                .equals("ओर्बिट"), "unicode escape extract");

        // --- Wake matching ---
        for (String wake : new String[]{"orbit", "hey orbit",
                "hello orbit", "hi orbit", "orbit suno",
                "ऑर्बिट", "हे ऑर्बिट", "ऑर्बिट सुनो"}) {
            check(VoskWakeGrammar.isWakeText(wake), "wake: " + wake);
        }
        for (String no : new String[]{"", "[unk]", "hey", "hello",
                "volume kam karo", "orbit mechanics"}) {
            check(!VoskWakeGrammar.isWakeText(no), "no wake: " + no);
        }
        check(VoskWakeGrammar.isStopText("stop listening"), "stop en");
        check(VoskWakeGrammar.isStopText("सुनना बंद"), "stop hi");
        check(!VoskWakeGrammar.isStopText("hey orbit"), "wake not stop");
        // v2.4 calibration scoring / sensitivity / history
        check(WakeCalibration.score("hey orbit", -1) == 100, "score exact");
        check(WakeCalibration.score("or bit", -1) == 74, "score misrecog");
        check(WakeCalibration.thresholdFor(70) == 64, "threshold 70");
        check(WakeCalibration.shouldWake("or bit", 74, 70, false),
                "misrecog wakes at 70");
        check(!WakeCalibration.shouldWake("orbit", 92, 70, true),
                "bare blocked when phrase required");
        check(WakeCalibration.shouldWake("hey orbit", 100, 20, true),
                "strong wakes low sensitivity");
        check(VoskWakeGrammar.extractConfidence(
                "{\"result\":[{\"conf\":0.9,\"word\":\"hey\"},{\"conf\":0.7,\"word\":\"orbit\"}]}")
                > 0.79, "confidence extract");
        WakeCalibration.History history = new WakeCalibration.History();
        for (int i = 0; i < 12; i++) {
            history.add("hey orbit " + i, 100, -1, true, true);
        }
        check(history.snapshot().size() == 10, "history capped 10");
        check(en.contains("or bit"), "grammar misrecognition");
        // Audio preprocessing: quiet tone boosted, loud not clipped.
        short[] quiet = new short[1600];
        for (int i = 0; i < quiet.length; i++) {
            quiet[i] = (short) (300 * Math.sin(2 * Math.PI * 300 * i / 16000));
        }
        AudioPreprocessor pre = new AudioPreprocessor();
        double gain = 1;
        for (int r = 0; r < 8; r++) {
            for (int i = 0; i < quiet.length; i++) {
                quiet[i] = (short) (300 * Math.sin(
                        2 * Math.PI * 300 * i / 16000));
            }
            gain = pre.process(quiet, quiet.length);
        }
        check(gain > 2, "quiet gain boosted " + gain);
        check(AudioLevel.rawRms(quiet, quiet.length) > 600,
                "quiet rms raised");
        short[] loud = new short[1600];
        for (int i = 0; i < loud.length; i++) {
            loud[i] = (short) (28000 * Math.sin(2 * Math.PI * 300 * i / 16000));
        }
        new AudioPreprocessor().process(loud, loud.length);
        int peak = 0;
        for (short v : loud) peak = Math.max(peak, Math.abs((int) v));
        check(peak <= 32767, "loud no overflow");

        // --- Audio level ---
        short[] silence = new short[4000];
        check(AudioLevel.rmsDb(silence, silence.length) <= -90,
                "silence rms");
        check(AudioLevel.isSilent(AudioLevel.rmsDb(silence, 4000)),
                "silence detected");
        short[] tone = new short[4000];
        for (int i = 0; i < tone.length; i++) {
            tone[i] = (short) (12000 * Math.sin(2 * Math.PI * 440 * i / 16000));
        }
        float toneDb = AudioLevel.rmsDb(tone, tone.length);
        check(toneDb > -30 && toneDb < -5, "tone rms " + toneDb);
        check(!AudioLevel.isSilent(toneDb), "tone not silent");
        check(AudioLevel.peakDb(tone, tone.length) > toneDb, "peak > rms");
        check(AudioLevel.rawRms(silence, silence.length) == 0,
                "raw rms silence zero");
        check(AudioLevel.isDigitalSilence(silence, silence.length),
                "digital silence exact zeros");
        check(AudioLevel.rawRms(tone, tone.length) > 1000,
                "raw rms tone");
        check(!AudioLevel.isDigitalSilence(tone, tone.length),
                "tone not digital silence");
        check(AudioLevel.bar(-99).contains("silent"), "bar silent");
        check(AudioLevel.bar(-20).contains("-20 dB"), "bar level");

        // --- Model store fixtures ---
        File tmp = Files.createTempDirectory("orbit-vosk-test").toFile();
        File zip = new File(tmp, "model.zip");
        try (ZipOutputStream zos = new ZipOutputStream(
                new FileOutputStream(zip))) {
            write(zos, "vosk-model-small-en-in-0.4/am/final.mdl", "mdl");
            write(zos, "vosk-model-small-en-in-0.4/conf/model.conf", "conf");
            write(zos, "vosk-model-small-en-in-0.4/graph/HCLr.fst", "hcl");
            write(zos, "vosk-model-small-en-in-0.4/graph/Gr.fst", "gr");
        }
        File dest = new File(tmp, "model");
        check(!VoskModelStore.isModelReady(dest), "not ready before unzip");
        int files = VoskModelStore.unzipModel(zip, dest);
        check(files == 4, "unzipped 4 files, got " + files);
        check(VoskModelStore.isModelReady(dest), "ready after unzip");
        check(VoskModelStore.dirBytes(dest) > 0, "dir bytes");
        // Incomplete model is not ready.
        new File(dest, "graph/Gr.fst").delete();
        check(!VoskModelStore.isModelReady(dest), "incomplete not ready");
        // Zip-slip rejected.
        File evil = new File(tmp, "evil.zip");
        try (ZipOutputStream zos = new ZipOutputStream(
                new FileOutputStream(evil))) {
            write(zos, "top/../../evil.txt", "x");
        }
        boolean rejected = false;
        try {
            VoskModelStore.unzipModel(evil, new File(tmp, "evil-out"));
        } catch (Exception e) {
            rejected = true;
        }
        check(rejected, "zip-slip rejected");
        check(VoskModelStore.specFor(VoskWakeGrammar.MODEL_HI).zipBytes
                == 44_458_845L, "hi model size");
        check(VoskModelStore.specFor("unknown").id
                .equals(VoskWakeGrammar.MODEL_EN_IN), "default spec en-in");

        // --- Wake state transitions WAKE->SESSION->WAKE ---
        ListeningStateMachine sm = ListeningStateMachine.shared();
        sm.force(ListeningStateMachine.Owner.WAKE);
        check(sm.owner() == ListeningStateMachine.Owner.WAKE, "owner wake");
        sm.force(ListeningStateMachine.Owner.SESSION);
        check(sm.owner() == ListeningStateMachine.Owner.SESSION,
                "owner session after wake");
        sm.force(ListeningStateMachine.Owner.WAKE);
        check(sm.owner() == ListeningStateMachine.Owner.WAKE,
                "owner wake after session");

        System.out.println("VoskWakeTest: all " + checks + " checks passed");
    }

    private static void write(ZipOutputStream zos, String name,
                              String content) throws Exception {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes("UTF-8"));
        zos.closeEntry();
    }

    private static void check(boolean condition, String label) {
        checks++;
        if (!condition) throw new AssertionError("FAILED: " + label);
    }
}
