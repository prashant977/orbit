package com.prashant977.orbit.engine;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * No-API-key complex-question route (v2.2, user: "We dont want to use
 * api key"). Orbit cannot call Gemini/Claude/ChatGPT as an integrated
 * cloud planner without a key, and must not scrape credentials or
 * bypass login. The legitimate route is an app handoff: copy/prefill
 * the prompt, open the user's installed app, and let the user review
 * and send it there themselves.
 */
public final class AppHandoff {
    private AppHandoff() {}

    public static final class Request {
        public final String appName;
        public final String packageName;
        public final String prompt;
        Request(String appName, String packageName, String prompt) {
            this.appName = appName;
            this.packageName = packageName;
            this.prompt = prompt;
        }
        public String describe() {
            return "App handoff -> " + appName + " (" + packageName
                    + "), prompt copied/prefilled, user reviews and sends";
        }
    }

    private static final Pattern HINGLISH = Pattern.compile(
            "^(gemini|claude|chatgpt|chat gpt)\\s+"
                    + "(?:se|ko|par)\\s+"
                    + "(?:poochho|puchho|poocho|pucho|ask karo|batao)\\s+"
                    + "(?:ki\\s+)?(.+)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ENGLISH = Pattern.compile(
            "^ask\\s+(gemini|claude|chatgpt|chat gpt)\\s+"
                    + "(?:to\\s+|about\\s+)?(.+)$",
            Pattern.CASE_INSENSITIVE);

    public static Request parse(String raw) {
        if (raw == null) return null;
        String input = raw.trim();
        Matcher m = HINGLISH.matcher(input);
        if (!m.matches()) {
            m = ENGLISH.matcher(input);
            if (!m.matches()) return null;
        }
        String app = m.group(1).toLowerCase(Locale.ROOT).replace(" ", "");
        String prompt = m.group(2) == null ? "" : m.group(2).trim();
        if (prompt.isEmpty()) return null;
        if (app.equals("gemini")) {
            return new Request("Gemini",
                    "com.google.android.apps.bard", prompt);
        }
        if (app.equals("claude")) {
            return new Request("Claude",
                    "com.anthropic.claude", prompt);
        }
        return new Request("ChatGPT",
                "com.openai.chatgpt", prompt);
    }

    /** Short spoken unknown reply (v2.3): one sentence only. The
     *  detailed options go to log/UI, never a 420-char TTS monologue. */
    public static String unknownReply(String command) {
        return "Ye samajh nahi aaya. Simple command bolo, ya "
                + "\"kya bol sakta hun\" bolo.";
    }

    /** Detailed options for log/UI only (not spoken). */
    public static String unknownOptions(String command) {
        return "Unknown/complex task options: (1) simple skill bolo — "
                + "\"YouTube par lo-fi search karo\", \"volume kam karo\", "
                + "\"WhatsApp kholo\", \"screen padho\"; "
                + "(2) \"Gemini se poochho ...\" ya \"Claude se poochho ...\" "
                + "bolne par official app handoff hoga (subscription login "
                + "wahi hoga, user review/send karega); "
                + "(3) Termux CLI bridge sirf tab chalega jab status check "
                + "me provider signed-in verify ho; "
                + "(4) optional local Brain Advanced me ON kar sakte ho. "
                + "\"kya bol sakta hun\" par saare commands milenge.";
    }
}
