"""Built-in commands said in Hindi: "क्रोम खोलो", "नीचे स्क्रॉल करो", "आवाज़ बढ़ाओ".

`english` turns one into the English command that desktop.quick_plan knows, so
it runs at once and without a model. English words the Hindi model wrote in
Devanagari ("गो बैक", "न्यू टैब") are turned back as well. Anything else
gives "": the AI model reads Hindi itself.
"""

from __future__ import annotations

import re
import unicodedata

DEVANAGARI = re.compile("[ऀ-ॿ]")
# Vowels that speech recognition mixes up count as the same: खॉलो is खोलो.
_SAME = str.maketrans({"ॉ": "ो", "ौ": "ो", "ऑ": "ओ", "औ": "ओ", "ी": "ि", "ई": "इ", "ू": "ु", "ऊ": "उ", "ै": "े", "ऐ": "ए", "ँ": "ं"})  # fmt: skip


def _plain(text: str) -> str:
    text = unicodedata.normalize("NFC", text).replace("़", "").translate(_SAME)
    return re.sub(r"([ा-्])\1+", r"\1", text)


_APPS = {
    "क्रोम|क्रम|क्राउम": "chrome",
    "गूगल क्रोम": "chrome",
    "यूट्यूब|यू ट्यूब|यूटूब": "youtube",
    "गूगल": "google",
    "जीमेल|जी मेल": "gmail",
    "नोटपैड|नोट पैड|नोटपेड": "notepad",
    "कैलकुलेटर|कैल्कुलेटर|केलकुलेटर": "calculator",
    "सेटिंग|सेटिंग्स|सेटिंग्ज": "settings",
    "व्हाट्सएप|व्हाट्सऐप|वॉट्सऐप|वाट्सएप|व्हाट्सप्प|वॉट्सएप|व्हाटसेप|व्हाट्सेप|वाटसेप": "whatsapp",
    "एज|माइक्रोसॉफ्ट एज": "edge",
    "वर्ड": "word",
    "एक्सेल": "excel",
    "पावरपॉइंट|पावर पॉइंट": "powerpoint",
    "पेंट": "paint",
    "कैमरा": "camera",
    "फोटो|फोटोज|फोटोस": "photos",
    "फाइल एक्सप्लोरर|फाइल मैनेजर|एक्सप्लोरर": "file explorer",
    "स्पॉटिफाई|स्पॉटीफाई": "spotify",
    "टर्मिनल": "terminal",
    "टास्क मैनेजर": "task manager",
    "टेलीग्राम": "telegram",
    "फेसबुक": "facebook",
    "इंस्टाग्राम": "instagram",
    "नेटफ्लिक्स": "netflix",
}
APPS = {_plain(name): app for names, app in _APPS.items() for name in names.split("|")}

_DO = r"(?: (?:करो|करोो|कैरो|कैरोो|कर|कर दो|करना|कीजिए|करिए|कर दीजिए|दो|दीजिए|मारो))?"
_SCROLL = r"(?:स्क्रॉल|स्क्रल|स्क्रोल|स्क्रॉाल)"  # as the Hindi model writes it
_SOUND = r"(?:आवाज|वॉल्यूम|वोल्यूम|साउंड)(?: को)?"
_THIS = r"(?:इसे|इसको|यह|ये|इस विंडो को|विंडो|विंडो को|इस ऐप को|ऐप)"
_TAB = r"(?:(?:इस|यह|ये) )?टैब(?: को)?"
_RULES = [
    (re.compile(_plain(rx)), english)
    for rx, english in (
        (rf"(?:पेज )?(?:को )?नीचे(?: {_SCROLL})?(?:{_DO}| जाओ)|{_SCROLL}(?: डाउन| नीचे)?{_DO}", "scroll down"),
        (rf"(?:पेज )?(?:को )?ऊपर(?: {_SCROLL})?(?:{_DO}| जाओ)|{_SCROLL} (?:अप|ऐप|ऊपर){_DO}", "scroll up"),
        (rf"नया टैब(?: खोलो| खोल दो| खोलिए)?|(?:न्यू|नू) टैब{_DO}(?: खोलो)?", "new tab"),
        (rf"नई विंडो(?: खोलो| खोल दो)?|न्यू विंडो{_DO}(?: खोलो)?", "new window"),
        (rf"{_TAB} (?:बंद|क्लोज){_DO}", "close tab"),
        (rf"{_THIS} (?:बंद|बद|क्लोज){_DO}", "close this"),
        (rf"{_SOUND} (?:बढ़ाओ|बढ़ा दो|बढ़ाइए|तेज{_DO}|ज्यादा{_DO}|अप{_DO}|ऐप)", "volume up"),
        (rf"{_SOUND} (?:घटाओ|घटा दो|कम{_DO}|धीमी{_DO}|धीरे{_DO}|डाउन{_DO})", "volume down"),
        (rf"म्यूट{_DO}|{_SOUND} (?:बंद|म्यूट){_DO}", "mute"),
        (rf"(?:इसे |यह )?कॉपी{_DO}", "copy"),
        (rf"(?:इसे |यहाँ )?पेस्ट{_DO}", "paste"),
        (rf"(?:इसे |फाइल )?सेव{_DO}", "save"),
        (rf"(?:सब|सब कुछ) (?:सेलेक्ट|सिलेक्ट|चुनो){_DO}", "select all"),
        (rf"(?:अनडू|अंडू){_DO}", "undo"),
        (r"(?:एक )?स्क्रीन ?शॉट(?: (?:लो|ले लो|लीजिए|लेना|ले))?", "take a screenshot"),
        (r"डेस्कटॉप(?: पर)? (?:दिखाओ|दिखा दो|जाओ|चलो)", "show desktop"),
        (rf"(?:{_THIS} )?मिनिमाइज{_DO}", "minimize"),
        (rf"(?:{_THIS} )?(?:मैक्सिमाइज|बड़ा){_DO}", "maximize"),
        (r"(?:वापस|पीछे|बैक)(?: (?:जाओ|चलो|जाइए))", "go back"),
        (r"आगे (?:जाओ|चलो|जाइए)", "go forward"),
        (r"एंटर(?: (?:दबाओ|दबा दो|करो|मारो))?", "press enter"),
    )
]
_OPEN = re.compile(
    _plain(
        r"(?:ओपन )?(.+?)(?: को)? (?:खोल दो|खोल दीजिए|ख[ोॉौ]?ल\S{0,4}|(?:ओपन|चालू|स्टार्ट|शुरू)(?: करो| कर दो| करिए| कीजिए))"
    )
)
_SEARCH = re.compile(_plain(r"(यूट्यूब|यू ट्यूब|गूगल) (?:पर|पे|में) (.+?)(?: को)? (?:सर्च करो|सर्च कर दो|सर्च|खोजो|ढूंढो|ढूँढो|ढूंढ दो)"))
# Said around a command. A trailing "है" is what the model makes of a breath.
_AROUND = {_plain(w) for w in "प्लीज कृपया जरा जी अब यार भाई अरे सुनो मेरे लिए तो ना".split()}
_LOAN = {
    _plain(hindi): english
    for english, words in {
        "open": "ओपन ओपेन ओपिन",
        "close": "क्लोज क्लोस",
        "scroll": "स्क्रॉल स्क्रोल स्क्रल स्क्रो",
        "down": "डाउन",
        "up": "अप आप ऐप एप एप्प",
        "new": "न्यू नू",
        "tab": "टैब तैब",
        "window": "विंडो",
        "go": "गो",
        "back": "बैक",
        "forward": "फॉरवर्ड",
        "volume": "वॉल्यूम वल्यूम वोल्यूम",
        "stop": "स्टॉप स्टप",
        "cancel": "कैंसल कैंसिल",
        "pause": "पॉज पॉस",
        "copy": "कॉपी",
        "paste": "पेस्ट",
        "save": "सेव",
        "undo": "अनडू अंडू",
        "mute": "म्यूट",
        "minimize": "मिनिमाइज",
        "maximize": "मैक्सिमाइज",
        "this": "दिस",
        "the": "द",
    }.items()
    for hindi in words.split()
}


# "Chrome kholo", typed, or the way the English model writes it down.
_KHOLO = re.compile(r"(?:open )?(.+?)(?: ko)? (?:khol(?: do)?|[kc]h?[ou]l\w{0,4})", re.I)


def english(text: str) -> str:
    """The English built-in command for a Hindi one, or ""."""
    if not DEVANAGARI.search(text):
        if (m := _KHOLO.fullmatch(text.strip(" .!?"))) and m[1].lower() in APPS.values():
            return f"open {m[1]}"
        return ""
    said = re.sub(r"[।,.!?…\"'“”]+", " ", text).split()
    words = [w for w in said if _plain(w) not in _AROUND]
    if len(words) > 1 and words[-1] == "है":
        words.pop()
    plain = [_plain(w) for w in words]
    s = " ".join(plain)
    for rule, command in _RULES:
        if rule.fullmatch(s):
            return command
    if m := _SEARCH.fullmatch(s):
        first = s[: m.start(2)].count(" ")
        wanted = " ".join(words[first : first + m[2].count(" ") + 1])
        return f"search {APPS[m[1]]} for {wanted}"
    if (m := _OPEN.fullmatch(s)) and m[1] in APPS:
        return f"open {APPS[m[1]]}"
    if plain and plain[0] == _plain("ओपन") and " ".join(plain[1:]) in APPS:
        return f"open {APPS[' '.join(plain[1:])]}"
    found = [_LOAN.get(w, "") for w in plain]
    return " ".join(found) if all(found) else ""


_TIME = re.compile(
    _plain(r"(?:अभी )?(?:कितने बजे(?: हैं| है| रहे हैं)?|कितना बजा(?: है)?|(?:टाइम|समय|वक्त) (?:क्या|कितना)(?: हुआ| हो रहा| हो गया)?(?: है)?|क्या (?:टाइम|समय)(?: हुआ| हो रहा)?(?: है)?)(?: अभी)?")
)  # fmt: skip
_DATE = re.compile(
    _plain(r"आज (?:क्या )?(?:(?:कौन ?सी|क्या) )?(?:तारीख|डेट|दिन|कौन सा दिन)(?: क्या)?(?: है)?|आज कौन ?सा दिन(?: है)?")
)
_BATTERY = re.compile(_plain(r"(?:कितनी )?(?:बैटरी|बैट्री)(?: (?:कितनी|कितना|क्या))?(?: (?:बची|बाकी|चार्ज))?(?: है)?"))
_DAYS = "सोमवार मंगलवार बुधवार गुरुवार शुक्रवार शनिवार रविवार".split()
_MONTHS = "जनवरी फ़रवरी मार्च अप्रैल मई जून जुलाई अगस्त सितंबर अक्टूबर नवंबर दिसंबर".split()


def asks(text: str) -> str:
    """ "time", "date" or "battery" when that is all a Hindi question asks."""
    s = _plain(" ".join(re.sub(r"[।,.!?…]+", " ", text).split()))
    return next((k for k, rx in (("time", _TIME), ("date", _DATE), ("battery", _BATTERY)) if rx.fullmatch(s)), "")


def time_is(now) -> str:
    hour, minute = now.tm_hour % 12 or 12, now.tm_min
    part = "रात" if now.tm_hour < 4 or now.tm_hour >= 20 else "सुबह" if now.tm_hour < 12 else "दोपहर" if now.tm_hour < 16 else "शाम"  # fmt: skip
    return f"{part} के {hour} बजे हैं।" if minute == 0 else f"{part} के {hour} बजकर {minute} मिनट हुए हैं।"


def date_is(now) -> str:
    return f"आज {_DAYS[now.tm_wday]} है, {now.tm_mday} {_MONTHS[now.tm_mon - 1]} {now.tm_year}।"


def battery_is(percent: int, plugged: bool) -> str:
    return f"बैटरी {percent} प्रतिशत है{' और चार्ज हो रही है' if plugged else ''}।"
