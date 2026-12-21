package com.prashant977.orbit.engine;

import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Termux CLI bridge client (v2.2, no API key). Complex tasks go to a
 * localhost-only bridge in Termux, which invokes the user's own
 * signed-in Claude Code / Codex CLI in locked-down planner mode
 * (desktop Orbit pattern: status command only, API keys stripped
 * from child env, no shell/tools/web/MCP, ephemeral session).
 * Orbit never sees credentials; login happens in Termux/browser.
 * Personal use on your own phone only.
 */
public final class CliBridge {
    private CliBridge() {}
    public static final String BASE = "http://127.0.0.1:8091";

    public interface Transport {
        String request(String method, String url, String token,
                       String jsonBody, int timeoutMs) throws Exception;
    }
    private static volatile Transport testTransport;
    public static void setTransportForTest(Transport t) { testTransport = t; }

    public static boolean configured(String provider, String token) {
        return provider != null && !provider.equals("none")
                && !provider.trim().isEmpty()
                && token != null && !token.trim().isEmpty();
    }

    public static String redact(String text, String token) {
        if (text == null) return "";
        if (token == null || token.trim().isEmpty()) return text;
        return text.replace(token.trim(), "[bridge-token-redacted]");
    }

    private static String request(String method, String path, String token,
                                  String body, int timeoutMs) throws Exception {
        if (testTransport != null) {
            return testTransport.request(method, BASE + path, token, body, timeoutMs);
        }
        HttpURLConnection conn = (HttpURLConnection)
                new URL(BASE + path).openConnection();
        conn.setConnectTimeout(3000);
        conn.setReadTimeout(timeoutMs);
        conn.setRequestMethod(method);
        conn.setRequestProperty("X-Orbit-Token", token == null ? "" : token.trim());
        conn.setRequestProperty("Content-Type", "application/json");
        if (body != null) {
            conn.setDoOutput(true);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        int code = conn.getResponseCode();
        BufferedReader br = new BufferedReader(new InputStreamReader(
                code >= 200 && code < 300 ? conn.getInputStream()
                        : conn.getErrorStream(), StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line);
        conn.disconnect();
        if (code == 403) throw new IllegalStateException(
                "Bridge token galat hai. Termux bridge me dikha token dobara paste karo.");
        if (code < 200 || code >= 300) throw new IllegalStateException(
                "Bridge HTTP " + code + ": " + redact(sb.toString(), token));
        return sb.toString();
    }

    /** signed-in / signed-out / missing / api-key-only / unknown */
    public static String status(String provider, String token) throws Exception {
        String body = request("GET", "/status?provider=" + provider, token, null, 30000);
        return new JSONObject(body).optString("status", "unknown");
    }

    public static AiPlanner.AiResult plan(String provider, String token,
            String command, String screen, String context, Mode mode,
            String feedback) throws Exception {
        String prompt = AiPlanner.plannerPrompt() + "\nCommand: " + command
                + (context == null || context.isEmpty() ? "" : "\nCtx: " + context)
                + (screen == null || screen.isEmpty() ? "" : "\nScr: " + screen)
                + (mode == Mode.DRY_RUN || mode == Mode.GUIDE
                        ? "\nDry-run plan only." : "")
                + (feedback == null || feedback.isEmpty() ? "" : "\n" + feedback);
        JSONObject req = new JSONObject();
        req.put("provider", provider);
        req.put("prompt", prompt);
        TaskTrace.log("Sending to Termux CLI bridge provider=" + provider
                + " (subscription login, no API key, token redacted)");
        String body = request("POST", "/plan", token, req.toString(), 200000);
        JSONObject obj = new JSONObject(body);
        if (!obj.optBoolean("ok", false)) {
            throw new IllegalStateException(redact(
                    obj.optString("error", "bridge plan failed"), token));
        }
        return AiPlanner.parsePlan(command, obj.optString("text", ""));
    }


    /** SHA-256 fingerprint so verified status binds to this token
     *  without storing/logging the token again. */
    public static String tokenFingerprint(String token) {
        if (token == null || token.trim().isEmpty()) return "";
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(
                    token.trim().getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) { return ""; }
    }

    /** Route to bridge ONLY after a status check verified this exact
     *  provider+token as signed-in (v2.3). Configured != verified. */
    public static boolean canRoute(String provider, String token,
                                   String verifiedProvider,
                                   String verifiedFingerprint) {
        return configured(provider, token)
                && provider.trim().equals(verifiedProvider)
                && !verifiedFingerprint.isEmpty()
                && verifiedFingerprint.equals(tokenFingerprint(token));
    }

    public static String maskToken(String token) {
        if (token == null || token.trim().isEmpty()) return "(no token saved)";
        return "•••••••• saved (hidden)";
    }

    /** Human status: bridge down vs missing vs signed out vs signed in. */
    public static String describeStatus(String provider, String status,
                                        String error) {
        String name = "claude".equals(provider) ? "Claude"
                : "codex".equals(provider) ? "Codex" : provider;
        if (error != null && !error.trim().isEmpty()) {
            String e = error.toLowerCase(java.util.Locale.ROOT);
            if (e.contains("token galat") || e.contains("403")) {
                return "Bridge chal raha hai par token galat hai. "
                        + "Termux bridge ka naya token paste karo.";
            }
            return "Bridge down hai (Termux me bridge start nahi hua "
                    + "ya band ho gaya). Wizard step 6 chalao.";
        }
        if ("signed-in".equals(status)) {
            return name + " signed-in ✓ — bridge planning ke liye ready hai.";
        }
        if ("missing".equals(status)) {
            return name + " CLI missing hai (install nahi hua ya PATH me nahi). "
                    + "Wizard ke install step par wapas jao.";
        }
        if ("signed-out".equals(status)) {
            return name + " installed hai par signed-out hai. "
                    + "Official login command chalao.";
        }
        if ("api-key-only".equals(status)) {
            return name + " API-key mode me hai; Orbit subscription login "
                    + "chahta hai, API key nahi.";
        }
        return name + " status unknown hai. Bridge restart karke dobara check karo.";
    }

    private static final Pattern URL_PATTERN = Pattern.compile(
            "https://[^\\s\"'<>]+");

    /** First https URL in terminal/setup output (login page), or "". */
    public static String extractLoginUrl(String text) {
        if (text == null) return "";
        Matcher m = URL_PATTERN.matcher(text);
        while (m.find()) {
            String u = m.group().replaceAll("[).,]+$", "");
            String low = u.toLowerCase(java.util.Locale.ROOT);
            if (low.contains("claude") || low.contains("anthropic")
                    || low.contains("oauth") || low.contains("login")
                    || low.contains("auth")) return u;
        }
        return "";
    }

    /** Error decoder for common Termux Claude setup failures. */
    public static String decodeSetupError(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "Error text paste karo, main matlab bataunga.";
        }
        String e = raw.toLowerCase(java.util.Locale.ROOT);
        if (e.contains("native binary not installed")
                || e.contains("linux-arm64-android")
                || e.contains("platform-native optional")) {
            return "Ye expected hai: Anthropic Android/Termux binary nahi "
                    + "deta (official platforms macOS/Windows/Ubuntu/Debian/"
                    + "Alpine hain). Native Termux npm install kaam nahi "
                    + "karega. Wizard ka proot Ubuntu route use karo, ya "
                    + "Claude/Gemini app handoff use karo.";
        }
        if (e.contains("ld-linux") || e.contains("glibc")
                || e.contains("error loading shared library")
                || e.contains("cannot execute binary")
                || e.contains("exec format error")
                || e.contains("illegal instruction")) {
            return "glibc/Bionic mismatch: Linux binary seedha Termux "
                    + "(Android Bionic) par nahi chalega. proot Ubuntu ke "
                    + "andar chalao; wahi supported-distro environment hai.";
        }
        if (e.contains("command not found") && e.contains("claude")) {
            return "Claude PATH me nahi hai. proot Ubuntu me "
                    + "export PATH=\"$HOME/.local/bin:$PATH\" chalao, "
                    + "phir claude --version check karo.";
        }
        if (e.contains("could not resolve") || e.contains("name or service")
                || e.contains("temporary failure in name resolution")
                || e.contains("network is unreachable")) {
            return "DNS/network fail hai. Internet check karo, VPN/private "
                    + "DNS band karke dobara try karo, phir "
                    + "curl -I https://downloads.claude.ai/ se test karo.";
        }
        if (e.contains("403") || e.contains("syntax error near unexpected token")) {
            return "Installer ko HTML/403 mila (network filter, region ya "
                    + "proxy). Dusra network try karo; downloads.claude.ai "
                    + "reachable hona chahiye.";
        }
        if (e.contains("browser") || e.contains("xdg-open")
                || e.contains("termux-open") || e.contains("no such file")
                && e.contains("open")) {
            return "Login page browser me nahi khula. Wizard step: "
                    + "pkg install termux-api, BROWSER=termux-open-url set "
                    + "karo, ya terminal me dikha login URL copy karke "
                    + "Chrome me kholo aur auth code wapas paste karo.";
        }
        if (e.contains("oauth") || e.contains("that code")
                || e.contains("paste code") || e.contains("authorization")) {
            return "Login code wala step hai: browser me login approve karo, "
                    + "wahan mila code copy karke Termux me paste karo "
                    + "(code dikhega nahi, ye normal hai), Enter dabao. "
                    + "Code expire ho to claude auth login dobara chalao.";
        }
        if (e.contains("killed") || e.contains("out of memory")
                || e.contains("cannot allocate memory")) {
            return "Memory kam padi. Dusri apps band karo, phone charge par "
                    + "lagao, installer dobara chalao. Claude Code ko "
                    + "officially 4 GB+ RAM chahiye.";
        }
        if (e.contains("eacces") || e.contains("permission denied")) {
            return "Permission error hai. proot Ubuntu me normal user se "
                    + "chalao (root se nahi), home folder writable rakho.";
        }
        if (e.contains("node") || e.contains("npm")) {
            return "Node/npm wala route Termux par Claude ke liye reliable "
                    + "nahi hai (Android native binary nahi milta). "
                    + "proot Ubuntu + official installer route use karo.";
        }
        return "Ye error pehchana nahi. Poora error copy karke rakho; "
                + "pehle claude --version aur claude auth status ka "
                + "output check karo, phir wizard step dobara chalao.";
    }

    /** Foolproof setup wizard steps: title, copy command, expected. */
    public static final String[][] CLAUDE_WIZARD = {
        {"1. Termux ready karo (F-Droid/GitHub build best hai)",
         "pkg update -y && pkg install -y proot-distro tmux python curl termux-api",
         "Packages install ho jayein, koi DNS error na aaye."},
        {"2. Ubuntu install karo (Claude native Termux par supported nahi)",
         "proot-distro install ubuntu:24.04",
         "Ubuntu download/extract complete ho. ~600 MB+ space lagega."},
        {"3. Ubuntu me jao",
         "proot-distro login ubuntu",
         "Prompt Ubuntu jaisa ho jaye (root@localhost...)."},
        {"4. Ubuntu me Claude install karo (official installer)",
         "apt update && apt install -y curl ca-certificates && curl -fsSL https://claude.ai/install.sh | bash",
         "Installer complete ho. PATH warning aaye to agla step."},
        {"5. PATH fix + version check",
         "export PATH=\"$HOME/.local/bin:$PATH\" && claude --version",
         "Version print ho, jaise: 2.x.x (Claude Code)"},
        {"6. Browser-open fix (login page ke liye)",
         "echo 'export BROWSER=termux-open-url' >> ~/.bashrc; mkdir -p ~/bin; printf '#!/bin/sh\\nexec termux-open-url \"$1\"\\n' > ~/bin/xdg-open; chmod +x ~/bin/xdg-open; export PATH=\"$HOME/bin:$HOME/.local/bin:$PATH\"",
         "BROWSER set ho jaye. Note: proot ke andar termux-open-url "
                 + "na mile to login URL copy karke Chrome me kholo."},
        {"7. Claude login karo (subscription, API key nahi)",
         "claude auth login",
         "Browser khule ya login URL print ho. URL copy karke Chrome me "
                 + "kholo, login approve karo, mila auth code Termux me "
                 + "paste karke Enter dabao (code dikhega nahi)."},
        {"8. Login verify karo",
         "claude auth status --text",
         "Logged in dikhe. JSON me authMethod claude.ai hona chahiye."},
        {"9. Orbit bridge start karo (Termux, Ubuntu ke bahar)",
         "exit",
         "Wapas Termux prompt par aa jao. Phir neeche wala bridge "
                 + "setup button dabao aur commands chalao."},
    };

    /** Copy-paste Termux setup: Node/Python + CLI install guidance +
     *  bridge script + start command. User runs official login. */
    public static String setupCommands() {
        return "pkg update -y && pkg install -y nodejs python tmux\n"
            + "# Claude Code: Android/Termux officially supported NAHI hai.\n"
            + "# Native npm install Termux par fail hoga (no Android binary,\n"
            + "# glibc vs Bionic). proot Ubuntu route wizard me hai:\n"
            + "#   proot-distro install ubuntu:24.04 && proot-distro login ubuntu\n"
            + "#   curl -fsSL https://claude.ai/install.sh | bash\n"
            + "#   claude auth login   # URL copy karke Chrome me kholo, code paste karo\n"
            + "#   claude auth status --text\n"
            + "# Codex (ChatGPT plan):\n"
            + "#   npm install -g @openai/codex\n"
            + "#   codex login   # ya codex login --device-auth\n"
            + "#   codex login status\n"
            + "cat > ~/orbit-cli-bridge.py.b64 <<'EOF'\n"
            + BRIDGE_B64 + "\nEOF\n"
            + "base64 -d ~/orbit-cli-bridge.py.b64 > ~/orbit-cli-bridge.py\n"
            + "tmux kill-session -t orbit-bridge 2>/dev/null; "
            + "tmux new-session -d -s orbit-bridge 'python ~/orbit-cli-bridge.py'\n"
            + "sleep 1; cat ~/.orbit-bridge-token; echo; "
            + "echo 'Upar wala token Orbit app me paste karo (provider chuno).'\n";
    }

    private static final String BRIDGE_B64 =
            "IyEvdXNyL2Jpbi9lbnYgcHl0aG9uMwoiIiJPcmJpdCBUZXJtdXggQ0xJIGJyaWRnZSAodjIuMywgbm8gQVBJIGtleSkuCgpSdW5z"
            + "IE9OTFkgb24gMTI3LjAuMC4xIGluIFRlcm11eC4gT3JiaXQgc2VuZHMgYSBjb21wbGV4LXRhc2sgcHJvbXB0CndpdGggYSBsb2Nh"
            + "bGx5IGdlbmVyYXRlZCB0b2tlbjsgdGhpcyBicmlkZ2UgaW52b2tlcyB0aGUgdXNlcidzIG93bgpzaWduZWQtaW4gYWdlbnQgQ0xJ"
            + "IChDbGF1ZGUgQ29kZSAvIENvZGV4KSBpbiBsb2NrZWQtZG93biBwbGFubmVyCm1vZGUgYW5kIHJldHVybnMgaXRzIHRleHQuIE9y"
            + "Yml0IHZhbGlkYXRlcy9leGVjdXRlcy92ZXJpZmllcy4KCi0gTG9naW4gaXMgZG9uZSBieSB0aGUgdXNlciB3aXRoIHRoZSBvZmZp"
            + "Y2lhbCBDTEkgY29tbWFuZCBpbgogIFRlcm11eC9icm93c2VyLiBUaGlzIHNjcmlwdCBuZXZlciByZWFkcyBjcmVkZW50aWFsIGZp"
            + "bGVzL3Rva2Vucy4KLSBBUEkta2V5IGVudmlyb25tZW50IHZhcmlhYmxlcyBhcmUgc3RyaXBwZWQgZnJvbSB0aGUgY2hpbGQgZW52"
            + "LCBzbwogIHRoZSBzdWJzY3JpcHRpb24gc2lnbi1pbiBpcyB3aGF0IGlzIHVzZWQgKGRlc2t0b3AgT3JiaXQgcGF0dGVybikuCi0g"
            + "Q2xhdWRlOiAtLXRvb2xzICIiIChubyBzaGVsbC9maWxlcy93ZWIpLCBubyBzZXR0aW5nIHNvdXJjZXMsCiAgbm8gc2Vzc2lvbiBw"
            + "ZXJzaXN0ZW5jZS4gQ29kZXg6IC0tc2FuZGJveCByZWFkLW9ubHkgLS1lcGhlbWVyYWwuCi0gQW50aWdyYXZpdHkgKGFneSk6IHN0"
            + "YXR1cyBvbmx5OyBubyBwbGFubmVyIHJvdXRlIHlldCAoaG9uZXN0KS4KUGVyc29uYWwgdXNlIG9uIHlvdXIgb3duIHBob25lIG9u"
            + "bHkuCiIiIgppbXBvcnQganNvbiwgb3MsIHNlY3JldHMsIHNodXRpbCwgc3VicHJvY2Vzcywgc3lzCmZyb20gaHR0cC5zZXJ2ZXIg"
            + "aW1wb3J0IEJhc2VIVFRQUmVxdWVzdEhhbmRsZXIsIEhUVFBTZXJ2ZXIKZnJvbSBwYXRobGliIGltcG9ydCBQYXRoCgpQT1JUID0g"
            + "ODA5MQpUT0tFTl9GSUxFID0gUGF0aC5ob21lKCkgLyAiLm9yYml0LWJyaWRnZS10b2tlbiIKCmRlZiB0b2tlbigpOgogICAgaWYg"
            + "VE9LRU5fRklMRS5leGlzdHMoKToKICAgICAgICB0ID0gVE9LRU5fRklMRS5yZWFkX3RleHQoKS5zdHJpcCgpCiAgICAgICAgaWYg"
            + "dDogcmV0dXJuIHQKICAgIHQgPSBzZWNyZXRzLnRva2VuX3VybHNhZmUoMjQpCiAgICBUT0tFTl9GSUxFLndyaXRlX3RleHQodCkK"
            + "ICAgIHRyeTogVE9LRU5fRklMRS5jaG1vZCgwbzYwMCkKICAgIGV4Y2VwdCBPU0Vycm9yOiBwYXNzCiAgICByZXR1cm4gdAoKZGVm"
            + "IGNoaWxkX2VudigpOgogICAgcmV0dXJuIHtrOiB2IGZvciBrLCB2IGluIG9zLmVudmlyb24uaXRlbXMoKQogICAgICAgICAgICBp"
            + "ZiBub3Qgay51cHBlcigpLnN0YXJ0c3dpdGgoKCJBTlRIUk9QSUNfIiwgIkNMQVVERSIsICJPUEVOQUlfIiwgIk9SQklUXyIpKQog"
            + "ICAgICAgICAgICBhbmQgbm90IGsudXBwZXIoKS5lbmRzd2l0aCgoIl9BUElfS0VZIiwgIl9UT0tFTiIpKX0KCmRlZiBydW4oYXJn"
            + "diwgdGltZW91dD0xMjApOgogICAgdHJ5OgogICAgICAgIHIgPSBzdWJwcm9jZXNzLnJ1bihhcmd2LCBjYXB0dXJlX291dHB1dD1U"
            + "cnVlLCB0ZXh0PVRydWUsCiAgICAgICAgICAgICAgICAgICAgICAgICAgIHN0ZGluPXN1YnByb2Nlc3MuREVWTlVMTCwgZW52PWNo"
            + "aWxkX2VudigpLAogICAgICAgICAgICAgICAgICAgICAgICAgICBjd2Q9c3RyKFBhdGguaG9tZSgpKSwgdGltZW91dD10aW1lb3V0"
            + "KQogICAgICAgIHJldHVybiByLnJldHVybmNvZGUsIChyLnN0ZG91dCBvciAiIikgKyAoci5zdGRlcnIgb3IgIiIpCiAgICBleGNl"
            + "cHQgRmlsZU5vdEZvdW5kRXJyb3I6CiAgICAgICAgcmV0dXJuIDEyNywgIm5vdCBpbnN0YWxsZWQiCiAgICBleGNlcHQgc3VicHJv"
            + "Y2Vzcy5UaW1lb3V0RXhwaXJlZDoKICAgICAgICByZXR1cm4gMTI0LCAidGltZW91dCIKCmRlZiBjbGF1ZGVfYXJndihhcmdzKToK"
            + "ICAgICIiIk5hdGl2ZSBjbGF1ZGUgaWYgcHJlc2VudCwgZWxzZSBwcm9vdCBVYnVudHUgY2xhdWRlICh2Mi4zKS4KICAgIEFuZHJv"
            + "aWQvVGVybXV4IGlzIG5vdCBhbiBvZmZpY2lhbGx5IHN1cHBvcnRlZCBDbGF1ZGUgQ29kZQogICAgcGxhdGZvcm0gKG5vIEFuZHJv"
            + "aWQgYmluYXJ5OyBnbGliYyB2cyBCaW9uaWMpLCBzbyB0aGUgd2l6YXJkCiAgICBpbnN0YWxscyBDbGF1ZGUgaW5zaWRlIHByb290"
            + "IFVidW50dSBhbmQgdGhlIGJyaWRnZSBjYWxscyBpdAogICAgdGhlcmUuIExvZ2luIHN0aWxsIGhhcHBlbnMgb2ZmaWNpYWxseSBi"
            + "eSB0aGUgdXNlci4iIiIKICAgIGlmIHNodXRpbC53aGljaCgiY2xhdWRlIik6CiAgICAgICAgcmV0dXJuIFsiY2xhdWRlIl0gKyBh"
            + "cmdzCiAgICBpZiBzaHV0aWwud2hpY2goInByb290LWRpc3RybyIpOgogICAgICAgIGlubmVyID0gImV4cG9ydCBQQVRIPVwiJEhP"
            + "TUUvLmxvY2FsL2JpbjokUEFUSFwiOyBleGVjIGNsYXVkZSAiICsgIiAiLmpvaW4oCiAgICAgICAgICAgICInIiArIGEucmVwbGFj"
            + "ZSgiJyIsICInXFwnJyIpICsgIiciIGZvciBhIGluIGFyZ3MpCiAgICAgICAgcmV0dXJuIFsicHJvb3QtZGlzdHJvIiwgImxvZ2lu"
            + "IiwgInVidW50dSIsICItLSIsICJiYXNoIiwgIi1sYyIsIGlubmVyXQogICAgcmV0dXJuIE5vbmUKCmRlZiBzdGF0dXMocHJvdmlk"
            + "ZXIpOgogICAgaWYgcHJvdmlkZXIgPT0gImNsYXVkZSI6CiAgICAgICAgYXJndiA9IGNsYXVkZV9hcmd2KFsiYXV0aCIsICJzdGF0"
            + "dXMiXSkKICAgICAgICBpZiBhcmd2IGlzIE5vbmU6IHJldHVybiAibWlzc2luZyIKICAgICAgICBjb2RlLCBvdXQgPSBydW4oYXJn"
            + "diwgNjApCiAgICAgICAgdHJ5OgogICAgICAgICAgICBkYXRhID0ganNvbi5sb2FkcyhvdXRbb3V0LmZpbmQoInsiKTpvdXQucmZp"
            + "bmQoIn0iKSsxXSkKICAgICAgICBleGNlcHQgRXhjZXB0aW9uOgogICAgICAgICAgICBsb3cgPSBvdXQubG93ZXIoKQogICAgICAg"
            + "ICAgICBpZiAibm90IGluc3RhbGxlZCIgaW4gbG93IG9yICJjb21tYW5kIG5vdCBmb3VuZCIgaW4gbG93OgogICAgICAgICAgICAg"
            + "ICAgcmV0dXJuICJtaXNzaW5nIgogICAgICAgICAgICBpZiAibm90IGxvZ2dlZCIgaW4gbG93IG9yICJzaWduZWQgb3V0IiBpbiBs"
            + "b3c6CiAgICAgICAgICAgICAgICByZXR1cm4gInNpZ25lZC1vdXQiCiAgICAgICAgICAgIHJldHVybiAidW5rbm93biIKICAgICAg"
            + "ICBpZiBkYXRhLmdldCgibG9nZ2VkSW4iKSBpcyBUcnVlIGFuZCBkYXRhLmdldCgiYXV0aE1ldGhvZCIpID09ICJjbGF1ZGUuYWki"
            + "OgogICAgICAgICAgICByZXR1cm4gInNpZ25lZC1pbiIKICAgICAgICByZXR1cm4gInNpZ25lZC1vdXQiCiAgICBpZiBwcm92aWRl"
            + "ciA9PSAiY29kZXgiOgogICAgICAgIGlmIG5vdCBzaHV0aWwud2hpY2goImNvZGV4Iik6IHJldHVybiAibWlzc2luZyIKICAgICAg"
            + "ICBjb2RlLCBvdXQgPSBydW4oWyJjb2RleCIsICJsb2dpbiIsICJzdGF0dXMiXSwgMjApCiAgICAgICAgbG93ID0gb3V0Lmxvd2Vy"
            + "KCkKICAgICAgICBpZiBjb2RlICE9IDAgb3IgIm5vdCBsb2dnZWQgaW4iIGluIGxvdzogcmV0dXJuICJzaWduZWQtb3V0IgogICAg"
            + "ICAgIGlmICJjaGF0Z3B0IiBpbiBsb3c6IHJldHVybiAic2lnbmVkLWluIgogICAgICAgIGlmICJhcGkga2V5IiBpbiBsb3c6IHJl"
            + "dHVybiAiYXBpLWtleS1vbmx5IgogICAgICAgIHJldHVybiAidW5rbm93biIKICAgIGlmIHByb3ZpZGVyID09ICJhZ3kiOgogICAg"
            + "ICAgIGlmIG5vdCBzaHV0aWwud2hpY2goImFneSIpOiByZXR1cm4gIm1pc3NpbmciCiAgICAgICAgY29kZSwgXyA9IHJ1bihbImFn"
            + "eSIsICJsb2dpbiIsICItLXN0YXR1cyJdLCAyMCkKICAgICAgICByZXR1cm4gInNpZ25lZC1pbiIgaWYgY29kZSA9PSAwIGVsc2Ug"
            + "InNpZ25lZC1vdXQiCiAgICByZXR1cm4gInVua25vd24iCgpkZWYgcGxhbihwcm92aWRlciwgcHJvbXB0KToKICAgIHN0ID0gc3Rh"
            + "dHVzKHByb3ZpZGVyKQogICAgaWYgc3QgIT0gInNpZ25lZC1pbiI6CiAgICAgICAgcmV0dXJuIHsib2siOiBGYWxzZSwgImVycm9y"
            + "IjogZiJ7cHJvdmlkZXJ9IENMSSBzdGF0dXM6IHtzdH0uICIKICAgICAgICAgICAgICAgICJUZXJtdXggbWUgb2ZmaWNpYWwgbG9n"
            + "aW4gY29tbWFuZCBjaGFsYW8uIn0KICAgIGlmIHByb3ZpZGVyID09ICJjbGF1ZGUiOgogICAgICAgIGFyZ3YgPSBjbGF1ZGVfYXJn"
            + "dihbIi1wIiwgIi0tb3V0cHV0LWZvcm1hdCIsICJqc29uIiwKICAgICAgICAgICAgICAgICItLXRvb2xzIiwgIiIsICItLWFsbG93"
            + "ZWRUb29scyIsICIiLAogICAgICAgICAgICAgICAgIi0tc2V0dGluZy1zb3VyY2VzIiwgIiIsICItLW5vLXNlc3Npb24tcGVyc2lz"
            + "dGVuY2UiLAogICAgICAgICAgICAgICAgcHJvbXB0XSkKICAgICAgICBpZiBhcmd2IGlzIE5vbmU6CiAgICAgICAgICAgIHJldHVy"
            + "biB7Im9rIjogRmFsc2UsICJlcnJvciI6ICJjbGF1ZGUgQ0xJIHN0YXR1czogbWlzc2luZyJ9CiAgICAgICAgY29kZSwgb3V0ID0g"
            + "cnVuKGFyZ3YsIDE4MCkKICAgICAgICBpZiBjb2RlICE9IDA6CiAgICAgICAgICAgIHJldHVybiB7Im9rIjogRmFsc2UsICJlcnJv"
            + "ciI6ICJDbGF1ZGUgQ0xJIGZhaWxlZDogIiArIG91dFs6MzAwXX0KICAgICAgICB0cnk6CiAgICAgICAgICAgIGRhdGEgPSBqc29u"
            + "LmxvYWRzKG91dCkKICAgICAgICAgICAgaWYgZGF0YS5nZXQoImFwaUtleVNvdXJjZSIpIG5vdCBpbiAoTm9uZSwgIm5vbmUiKToK"
            + "ICAgICAgICAgICAgICAgIHJldHVybiB7Im9rIjogRmFsc2UsICJlcnJvciI6ICJDbGF1ZGUgd291bGQgdXNlIGFuIEFQSSBrZXk7"
            + "IHN0b3BwZWQuIn0KICAgICAgICAgICAgcmV0dXJuIHsib2siOiBUcnVlLCAidGV4dCI6IHN0cihkYXRhLmdldCgicmVzdWx0Iikg"
            + "b3IgIiIpfQogICAgICAgIGV4Y2VwdCBFeGNlcHRpb246CiAgICAgICAgICAgIHJldHVybiB7Im9rIjogVHJ1ZSwgInRleHQiOiBv"
            + "dXR9CiAgICBpZiBwcm92aWRlciA9PSAiY29kZXgiOgogICAgICAgIGFyZ3YgPSBbImNvZGV4IiwgImV4ZWMiLCAiLS1za2lwLWdp"
            + "dC1yZXBvLWNoZWNrIiwKICAgICAgICAgICAgICAgICItLXNhbmRib3giLCAicmVhZC1vbmx5IiwgIi0tZXBoZW1lcmFsIiwgcHJv"
            + "bXB0XQogICAgICAgIGNvZGUsIG91dCA9IHJ1bihhcmd2LCAxODApCiAgICAgICAgaWYgY29kZSAhPSAwOgogICAgICAgICAgICBy"
            + "ZXR1cm4geyJvayI6IEZhbHNlLCAiZXJyb3IiOiAiQ29kZXggQ0xJIGZhaWxlZDogIiArIG91dFs6MzAwXX0KICAgICAgICByZXR1"
            + "cm4geyJvayI6IFRydWUsICJ0ZXh0Ijogb3V0fQogICAgcmV0dXJuIHsib2siOiBGYWxzZSwgImVycm9yIjogIkFudGlncmF2aXR5"
            + "IHBsYW5uZXIgcm91dGUgbm90IGF2YWlsYWJsZSB5ZXQ7IGFwcCBoYW5kb2ZmIHVzZSBrYXJvLiJ9CgpjbGFzcyBIYW5kbGVyKEJh"
            + "c2VIVFRQUmVxdWVzdEhhbmRsZXIpOgogICAgZGVmIGxvZ19tZXNzYWdlKHNlbGYsICphKTogcGFzcwogICAgZGVmIHNlbmRfanNv"
            + "bihzZWxmLCBjb2RlLCBvYmopOgogICAgICAgIGJvZHkgPSBqc29uLmR1bXBzKG9iaikuZW5jb2RlKCkKICAgICAgICBzZWxmLnNl"
            + "bmRfcmVzcG9uc2UoY29kZSkKICAgICAgICBzZWxmLnNlbmRfaGVhZGVyKCJDb250ZW50LVR5cGUiLCAiYXBwbGljYXRpb24vanNv"
            + "biIpCiAgICAgICAgc2VsZi5zZW5kX2hlYWRlcigiQ29udGVudC1MZW5ndGgiLCBzdHIobGVuKGJvZHkpKSkKICAgICAgICBzZWxm"
            + "LmVuZF9oZWFkZXJzKCk7IHNlbGYud2ZpbGUud3JpdGUoYm9keSkKICAgIGRlZiBhdXRob3JpemVkKHNlbGYpOgogICAgICAgIHJl"
            + "dHVybiBzZWNyZXRzLmNvbXBhcmVfZGlnZXN0KAogICAgICAgICAgICBzZWxmLmhlYWRlcnMuZ2V0KCJYLU9yYml0LVRva2VuIiwg"
            + "IiIpLCB0b2tlbigpKQogICAgZGVmIGRvX0dFVChzZWxmKToKICAgICAgICBpZiBub3Qgc2VsZi5hdXRob3JpemVkKCk6CiAgICAg"
            + "ICAgICAgIHJldHVybiBzZWxmLnNlbmRfanNvbig0MDMsIHsib2siOiBGYWxzZSwgImVycm9yIjogImJhZCB0b2tlbiJ9KQogICAg"
            + "ICAgIGlmIHNlbGYucGF0aC5zdGFydHN3aXRoKCIvc3RhdHVzIik6CiAgICAgICAgICAgIGZyb20gdXJsbGliLnBhcnNlIGltcG9y"
            + "dCB1cmxwYXJzZSwgcGFyc2VfcXMKICAgICAgICAgICAgcSA9IHBhcnNlX3FzKHVybHBhcnNlKHNlbGYucGF0aCkucXVlcnkpCiAg"
            + "ICAgICAgICAgIHByb3ZpZGVyID0gKHEuZ2V0KCJwcm92aWRlciIpIG9yIFsiY2xhdWRlIl0pWzBdCiAgICAgICAgICAgIHJldHVy"
            + "biBzZWxmLnNlbmRfanNvbigyMDAsIHsib2siOiBUcnVlLCAicHJvdmlkZXIiOiBwcm92aWRlciwKICAgICAgICAgICAgICAgICAg"
            + "ICAgICAgICAgICAgICAgICAgICAgICJzdGF0dXMiOiBzdGF0dXMocHJvdmlkZXIpfSkKICAgICAgICBzZWxmLnNlbmRfanNvbig0"
            + "MDQsIHsib2siOiBGYWxzZSwgImVycm9yIjogIm5vdCBmb3VuZCJ9KQogICAgZGVmIGRvX1BPU1Qoc2VsZik6CiAgICAgICAgaWYg"
            + "bm90IHNlbGYuYXV0aG9yaXplZCgpOgogICAgICAgICAgICByZXR1cm4gc2VsZi5zZW5kX2pzb24oNDAzLCB7Im9rIjogRmFsc2Us"
            + "ICJlcnJvciI6ICJiYWQgdG9rZW4ifSkKICAgICAgICBpZiBzZWxmLnBhdGggIT0gIi9wbGFuIjoKICAgICAgICAgICAgcmV0dXJu"
            + "IHNlbGYuc2VuZF9qc29uKDQwNCwgeyJvayI6IEZhbHNlLCAiZXJyb3IiOiAibm90IGZvdW5kIn0pCiAgICAgICAgdHJ5OgogICAg"
            + "ICAgICAgICBsZW5ndGggPSBtaW4oaW50KHNlbGYuaGVhZGVycy5nZXQoIkNvbnRlbnQtTGVuZ3RoIiwgIjAiKSksIDY1NTM2KQog"
            + "ICAgICAgICAgICBkYXRhID0ganNvbi5sb2FkcyhzZWxmLnJmaWxlLnJlYWQobGVuZ3RoKSBvciBiInt9IikKICAgICAgICBleGNl"
            + "cHQgRXhjZXB0aW9uOgogICAgICAgICAgICByZXR1cm4gc2VsZi5zZW5kX2pzb24oNDAwLCB7Im9rIjogRmFsc2UsICJlcnJvciI6"
            + "ICJiYWQganNvbiJ9KQogICAgICAgIHByb3ZpZGVyID0gc3RyKGRhdGEuZ2V0KCJwcm92aWRlciIpIG9yICJjbGF1ZGUiKQogICAg"
            + "ICAgIHByb21wdCA9IHN0cihkYXRhLmdldCgicHJvbXB0Iikgb3IgIiIpWzo4MDAwXQogICAgICAgIGlmIG5vdCBwcm9tcHQ6CiAg"
            + "ICAgICAgICAgIHJldHVybiBzZWxmLnNlbmRfanNvbig0MDAsIHsib2siOiBGYWxzZSwgImVycm9yIjogImVtcHR5IHByb21wdCJ9"
            + "KQogICAgICAgIHNlbGYuc2VuZF9qc29uKDIwMCwgcGxhbihwcm92aWRlciwgcHJvbXB0KSkKCmlmIF9fbmFtZV9fID09ICJfX21h"
            + "aW5fXyI6CiAgICBwcmludCgiT3JiaXQgQ0xJIGJyaWRnZSBvbiBodHRwOi8vMTI3LjAuMC4xOiVkIiAlIFBPUlQpCiAgICBwcmlu"
            + "dCgiQnJpZGdlIHRva2VuIChPcmJpdCBhcHAgbWUgcGFzdGUga2Fybyk6IiwgdG9rZW4oKSkKICAgIHByaW50KCJQcm92aWRlcnM6"
            + "IGNsYXVkZSAvIGNvZGV4IC8gYWd5KHN0YXR1cyBvbmx5KS4gQ3RybCtDIHRvIHN0b3AuIikKICAgIEhUVFBTZXJ2ZXIoKCIxMjcu"
            + "MC4wLjEiLCBQT1JUKSwgSGFuZGxlcikuc2VydmVfZm9yZXZlcigpCg==";
}
