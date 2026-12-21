package com.prashant977.orbit;

import com.prashant977.orbit.engine.AppHandoff;
import com.prashant977.orbit.engine.SkillRouter;

/** v2.2 no-API-key subscription handoff parsing tests. */
public final class AppHandoffTest {
    private static int checks;
    public static void main(String[] args) {
        AppHandoff.Request r = AppHandoff.parse(
                "Gemini se poochho kal ka plan banao");
        check(r != null && r.appName.equals("Gemini")
                && r.packageName.equals("com.google.android.apps.bard")
                && r.prompt.equals("kal ka plan banao"), "gemini hinglish");
        r = AppHandoff.parse("Claude se poochho ki ye email likho");
        check(r != null && r.appName.equals("Claude")
                && r.packageName.equals("com.anthropic.claude")
                && r.prompt.equals("ye email likho"), "claude hinglish");
        r = AppHandoff.parse("ask ChatGPT about black holes");
        check(r != null && r.appName.equals("ChatGPT")
                && r.prompt.equals("black holes"), "chatgpt english");
        check(AppHandoff.parse("volume kam karo") == null, "skill not handoff");
        check(AppHandoff.parse("Gemini kholo") == null, "open app not handoff");
        check(AppHandoff.parse("") == null, "empty");
        check(AppHandoff.parse(null) == null, "null");
        String unknown = AppHandoff.unknownReply("kuch complex");
        check(unknown.length() < 120
                && unknown.contains("kya bol sakta hun"),
                "unknown spoken reply short: " + unknown.length());
        check(AppHandoff.unknownOptions("x").contains("Gemini se poochho")
                && AppHandoff.unknownOptions("x").length() > unknown.length(),
                "unknown options detailed for log only");
        check(SkillRouter.match("camera kholo") != null, "camera skill");
        check(SkillRouter.match("photo lo").steps.size() == 3, "photo skill");
        check(SkillRouter.match("notifications padho").steps.size() == 3, "notif skill");
        check(SkillRouter.match("downloads kholo") != null, "downloads skill");
        check(SkillRouter.match("likho hello orbit") != null, "type skill");
        check(SkillRouter.match("home jao") != null, "home skill");
        System.out.println("AppHandoffTest: " + checks + " checks passed");
    }
    private static void check(boolean ok, String name) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + name);
    }
}
