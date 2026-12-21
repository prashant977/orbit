package com.prashant977.orbit.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Voice macros/routines (v2.8), inspired by MacroDroid's
 * trigger -> actions -> constraints model (ideas only, own code).
 * A macro is a named series of Orbit commands with an optional
 * constraint (charging / wifi / battery) checked before replay.
 * Variables {battery} {time} {wifi} expand at run time.
 * Pure Java: parsing, storage format and constraint logic are
 * sandbox-tested; MainActivity supplies live device state.
 */
public final class MacroRoutine {
    private MacroRoutine() {}

    public static final class Macro {
        public final String name;
        public final String constraint; // "", charging, wifi, battery20
        public final List<String> commands;
        Macro(String n, String c, List<String> cmds) {
            name = n; constraint = c == null ? "" : c; commands = cmds;
        }
        public String describe() {
            return name + (constraint.isEmpty() ? "" : " [" + constraint + "]")
                    + ": " + String.join(" -> ", commands);
        }
    }

    public enum Op { SAVE, RUN, LIST, DELETE, NONE }

    public static final class Parsed {
        public final Op op; public final Macro macro; public final String name;
        Parsed(Op o, Macro m, String n) { op = o; macro = m; name = n; }
    }

    private static final Pattern SAVE = Pattern.compile(
            "^(?:macro|routine)\\s+(?:banao|bana|save karo|create)\\s+"
            + "([a-z0-9 ]{1,30}?)\\s*:\\s*(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern RUN = Pattern.compile(
            "^(?:run\\s+(?:macro|routine)\\s+(.+)|(.+?)\\s+(?:macro|routine)\\s+"
            + "(?:chalao|run karo|start karo))$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DELETE = Pattern.compile(
            "^(.+?)\\s+(?:macro|routine)\\s+(?:delete karo|hatao|mitao)$",
            Pattern.CASE_INSENSITIVE);

    public static Parsed parse(String raw) {
        if (raw == null) return new Parsed(Op.NONE, null, "");
        String s = raw.trim();
        String low = s.toLowerCase(Locale.ROOT);
        if (low.equals("macro list dikhao") || low.equals("routine list dikhao")
                || low.equals("macros dikhao") || low.equals("list macros")) {
            return new Parsed(Op.LIST, null, "");
        }
        Matcher save = SAVE.matcher(s);
        if (save.matches()) {
            String name = norm(save.group(1));
            String body = save.group(2).trim();
            String constraint = "";
            String bl = body.toLowerCase(Locale.ROOT);
            if (bl.contains("sirf charging") || bl.contains("only when charging")) {
                constraint = "charging";
                body = body.replaceAll("(?i)sirf charging par|only when charging", "").trim();
            } else if (bl.contains("sirf wifi") || bl.contains("only on wifi")) {
                constraint = "wifi";
                body = body.replaceAll("(?i)sirf wifi par|only on wifi", "").trim();
            } else if (bl.contains("battery 20")) {
                constraint = "battery20";
                body = body.replaceAll("(?i)battery 20 se upar", "").trim();
            }
            List<String> cmds = new ArrayList<>();
            for (String part : body.split("\\s*;\\s*")) {
                String c = part.trim().replaceAll("[,]+$", "").trim();
                if (!c.isEmpty()) cmds.add(c);
            }
            if (name.isEmpty() || cmds.isEmpty() || cmds.size() > 10) {
                return new Parsed(Op.NONE, null, "");
            }
            return new Parsed(Op.SAVE, new Macro(name, constraint, cmds), name);
        }
        Matcher del = DELETE.matcher(s);
        if (del.matches()) return new Parsed(Op.DELETE, null, norm(del.group(1)));
        Matcher run = RUN.matcher(s);
        if (run.matches()) {
            String name = norm(run.group(1) != null ? run.group(1) : run.group(2));
            if (!name.isEmpty()) return new Parsed(Op.RUN, null, name);
        }
        return new Parsed(Op.NONE, null, "");
    }

    public static String norm(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ");
    }

    /** Constraint check against live state supplied by the app. */
    public static String constraintBlocker(Macro macro, boolean charging,
            boolean wifi, int batteryPercent) {
        if (macro == null || macro.constraint.isEmpty()) return "";
        switch (macro.constraint) {
            case "charging":
                return charging ? "" : "charging nahi ho raha";
            case "wifi":
                return wifi ? "" : "Wi-Fi connected nahi hai";
            case "battery20":
                return batteryPercent > 20 ? ""
                        : "battery " + batteryPercent + "% hai, 20 se upar chahiye";
            default:
                return "";
        }
    }

    /** MacroDroid-style live variables in commands. */
    public static String expand(String command, int batteryPercent,
            String time, boolean wifi) {
        if (command == null) return "";
        return command.replace("{battery}", batteryPercent + " percent")
                .replace("{time}", time == null ? "" : time)
                .replace("{wifi}", wifi ? "wifi on" : "wifi off");
    }

    // Storage: one line per macro, tab-separated.
    public static String serialize(Map<String, Macro> macros) {
        StringBuilder sb = new StringBuilder();
        for (Macro m : macros.values()) {
            sb.append(m.name).append('\t').append(m.constraint).append('\t')
              .append(String.join(";;", m.commands)).append('\n');
        }
        return sb.toString();
    }

    public static Map<String, Macro> deserialize(String stored) {
        Map<String, Macro> out = new LinkedHashMap<>();
        if (stored == null) return out;
        for (String line : stored.split("\n")) {
            String[] parts = line.split("\t", -1);
            if (parts.length < 3) continue;
            List<String> cmds = new ArrayList<>();
            for (String c : parts[2].split(";;")) {
                if (!c.trim().isEmpty()) cmds.add(c.trim());
            }
            if (!parts[0].trim().isEmpty() && !cmds.isEmpty()) {
                out.put(norm(parts[0]),
                        new Macro(norm(parts[0]), parts[1].trim(), cmds));
            }
        }
        return out;
    }
}
