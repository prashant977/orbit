package com.prashant977.orbit.engine;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Port of src/orbit/hindi.py: built-in commands said in Hindi
 * ("क्रोम खोलो", "नीचे स्क्रॉल करो") become the English command the instant
 * grammar knows, so they run at once and without a model. English words
 * written in Devanagari ("गो बैक") are turned back too. Anything else
 * returns "" -- the planner/AI reads Hindi itself.
 */
public final class HindiNormalizer {

    private static final Pattern DEVANAGARI = Pattern.compile("[\\u0900-\\u097F]");
    private static final Map<String, String> APPS = new HashMap<>();
    private static final Map<String, String> LOAN = new HashMap<>();

    static {
        app("chrome", "क्रोम|क्रम|क्राउम|गूगल क्रोम");
        app("youtube", "यूट्यूब|यू ट्यूब|यूटूब");
        app("google", "गूगल");
        app("gmail", "जीमेल|जी मेल");
        app("calculator", "कैलकुलेटर|कैल्कुलेटर|केलकुलेटर");
        app("settings", "सेटिंग|सेटिंग्स|सेटिंग्ज");
        app("whatsapp", "व्हाट्सएप|व्हाट्सऐप|वॉट्सऐप|वाट्सएप|व्हाट्सप्प");
        app("camera", "कैमरा");
        app("photos", "फोटो|फोटोज|फोटोस");
        app("spotify", "स्पॉटिफाई|स्पॉटीफाई");
        app("terminal", "टर्मिनल");
        app("telegram", "टेलीग्राम");
        app("facebook", "फेसबुक");
        app("instagram", "इंस्टाग्राम");
        app("netflix", "नेटफ्लिक्स");
        app("maps", "मैप्स|मैप|गूगल मैप्स");

        loan("open", "ओपन ओपेन ओपिन");
        loan("close", "क्लोज क्लोस");
        loan("scroll", "स्क्रॉल स्क्रोल स्क्रल स्क्रो");
        loan("down", "डाउन");
        loan("up", "अप आप ऐप एप एप्प");
        loan("new", "न्यू नू");
        loan("tab", "टैब तैब");
        loan("go", "गो");
        loan("back", "बैक");
        loan("forward", "फॉरवर्ड");
        loan("volume", "वॉल्यूम वल्यूम वोल्यूम");
        loan("stop", "स्टॉप स्टप");
        loan("cancel", "कैंसल कैंसिल");
        loan("pause", "पॉज पॉस");
        loan("copy", "कॉपी");
        loan("paste", "पेस्ट");
        loan("save", "सेव");
        loan("undo", "अनडू अंडू");
        loan("mute", "म्यूट");
        loan("the", "द");
    }

    private static void app(String english, String hindiNames) {
        for (String name : hindiNames.split("\\|")) APPS.put(plain(name), english);
    }

    private static void loan(String english, String hindiWords) {
        for (String w : hindiWords.split(" ")) LOAN.put(plain(w), english);
    }

    private HindiNormalizer() {}

    /** Vowels speech recognition mixes up count as the same: खॉलो is खोलो. */
    public static String plain(String text) {
        String s = Normalizer.normalize(text, Normalizer.Form.NFC).replace("़", "");
        StringBuilder out = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case 'ॉ': case 'ौ': out.append('ो'); break;
                case 'ऑ': case 'औ': out.append('ओ'); break;
                case 'ी': out.append('ि'); break;
                case 'ई': out.append('इ'); break;
                case 'ू': out.append('ु'); break;
                case 'ऊ': out.append('उ'); break;
                case 'ै': out.append('े'); break;
                case 'ऐ': out.append('ए'); break;
                case 'ँ': out.append('ं'); break;
                default: out.append(c);
            }
        }
        return out.toString().replaceAll("([\\u093e-\\u094d])\\1+", "$1");
    }

    private static final String DO = "(?: (?:करो|कर|कर दो|करना|कीजिए|करिए|कर दीजिए|दो|दीजिए|मारो))?";
    private static final String SOUND = "(?:आवाज|वॉल्यूम|वोल्यूम|साउंड)(?: को)?";

    private static Pattern rule(String rx) { return Pattern.compile(plain(rx)); }

    private static final Object[][] RULES = {
        {rule("(?:पेज )?(?:को )?नीचे(?: स्क्रॉल)?(?:" + DO + "| जाओ)|स्क्रॉल(?: डाउन| नीचे)?" + DO), "scroll down"},
        {rule("(?:पेज )?(?:को )?ऊपर(?: स्क्रॉल)?(?:" + DO + "| जाओ)|स्क्रॉल (?:अप|ऐप|ऊपर)" + DO), "scroll up"},
        {rule(SOUND + " (?:बढ़ाओ|बढ़ा दो|बढ़ाइए|तेज" + DO + "|ज्यादा" + DO + ")"), "volume up"},
        {rule("(?:टॉर्च|फ्लैशलाइट|लाइट) (?:ऑन|चालू|जलाओ|जला दो)" + DO), "torch on karo"},
        {rule("(?:टॉर्च|फ्लैशलाइट|लाइट) (?:ऑफ" + DO + "|बंद" + DO + "|बुझाओ)"), "torch band karo"},
        {rule("टेक्स्ट दिखाओ|कैप्शन दिखाओ|कैप्शंस दिखाओ"), "text dikhao"},
        {rule("टेक्स्ट बंद" + DO + "|कैप्शन बंद" + DO), "text band karo"},
        {rule("स्क्रीन पढ़ो|स्क्रीन पढो"), "screen padho"},
        {rule(SOUND + " (?:घटाओ|घटा दो|कम" + DO + ")"), "volume down"},
        {rule("म्यूट" + DO + "|" + SOUND + " (?:बंद|म्यूट)" + DO), "mute"},
        {rule("(?:वापस|पीछे|बैक)(?: (?:जाओ|चलो|जाइए))"), "go back"},
        {rule("आगे (?:जाओ|चलो|जाइए)"), "go forward"},
        {rule("एंटर(?: (?:दबाओ|दबा दो|करो|मारो))?"), "press enter"},
        {rule("(?:एक )?स्क्रीन ?शॉट(?: (?:लो|ले लो|लीजिए|लेना|ले))?"), "take a screenshot"},
        {rule("होम(?: स्क्रीन)?(?: पर)? (?:जाओ|चलो)"), "home"},
        {rule("फोन (?:लॉक|बंद)" + DO + "|स्क्रीन लॉक" + DO), "lock screen"},
    };

    private static final Pattern OPEN = Pattern.compile(plain(
            "(?:ओपन )?(.+?)(?: को)? (?:खोल दो|खोल दीजिए|ख[ोॉौ]?ल\\S{0,4}|(?:ओपन|चालू|स्टार्ट|शुरू)(?: करो| कर दो| करिए| कीजिए))"));
    private static final Pattern SEARCH = Pattern.compile(plain(
            "(यूट्यूब|यू ट्यूब|गूगल) (?:पर|पे|में) (.+?)(?: को)? (?:सर्च करो|सर्च कर दो|सर्च|खोजो|ढूंढो|ढूँढो|ढूंढ दो)"));
    private static final Pattern KHOLO = Pattern.compile(
            "(?:open )?(.+?)(?: ko)? (?:khol(?: do)?|[kc]h?[ou]l\\w{0,4})",
            Pattern.CASE_INSENSITIVE);

    /** The English built-in command for a Hindi one, or "". */
    public static String english(String text) {
        if (text == null) return "";
        if (!DEVANAGARI.matcher(text).find()) {
            // "Chrome kholo", typed or heard that way.
            Matcher m = KHOLO.matcher(text.trim().replaceAll("[.!?]+$", ""));
            if (m.matches() && APPS.containsValue(m.group(1).toLowerCase())) {
                return "open " + m.group(1).toLowerCase();
            }
            return "";
        }
        String[] said = text.replaceAll("[।,.!?…\"'“”]+", " ").trim().split("\\s+");
        StringBuilder joined = new StringBuilder();
        for (String w : said) {
            String p = plain(w);
            if (p.equals(plain("प्लीज")) || p.equals(plain("कृपया")) || p.equals(plain("जरा"))
                    || p.equals(plain("जी")) || p.equals(plain("सुनो"))) continue;
            if (joined.length() > 0) joined.append(' ');
            joined.append(p);
        }
        String s = joined.toString().trim();
        if (s.endsWith(" " + plain("है"))) s = s.substring(0, s.length() - 2).trim();
        for (Object[] r : RULES) {
            if (((Pattern) r[0]).matcher(s).matches()) return (String) r[1];
        }
        Matcher search = SEARCH.matcher(s);
        if (search.matches() && APPS.containsKey(search.group(1))) {
            return "open " + APPS.get(search.group(1)) + " and search " + search.group(2);
        }
        Matcher open = OPEN.matcher(s);
        if (open.matches() && APPS.containsKey(open.group(1))) {
            return "open " + APPS.get(open.group(1));
        }
        if (s.startsWith(plain("ओपन") + " ")) {
            String rest = s.substring(plain("ओपन").length()).trim();
            if (APPS.containsKey(rest)) return "open " + APPS.get(rest);
        }
        StringBuilder found = new StringBuilder();
        for (String w : s.split(" ")) {
            String e = LOAN.get(w);
            if (e == null) return "";
            if (found.length() > 0) found.append(' ');
            found.append(e);
        }
        return found.toString();
    }

    private static final Pattern TIME = Pattern.compile(plain(
            "(?:अभी )?(?:कितने बजे(?: हैं| है| रहे हैं)?|कितना बजा(?: है)?|(?:टाइम|समय|वक्त) (?:क्या|कितना)(?: हुआ| हो रहा| हो गया)?(?: है)?)(?: अभी)?"));
    private static final Pattern DATE = Pattern.compile(plain(
            "आज (?:क्या )?(?:(?:कौन ?सी|क्या) )?(?:तारीख|डेट|दिन|कौन सा दिन)(?: क्या)?(?: है)?|आज कौन ?सा दिन(?: है)?"));
    private static final Pattern BATTERY = Pattern.compile(plain(
            "(?:कितनी )?(?:बैटरी|बैट्री)(?: (?:कितनी|कितना|क्या))?(?: (?:बची|बाकी|चार्ज))?(?: है)?"));

    /** "time", "date" or "battery" when that is all a Hindi question asks. */
    public static String asks(String text) {
        if (text == null) return "";
        String s = plain(text.replaceAll("[।,.!?…]+", " ").trim());
        if (TIME.matcher(s).matches()) return "time";
        if (DATE.matcher(s).matches()) return "date";
        if (BATTERY.matcher(s).matches()) return "battery";
        return "";
    }
}
