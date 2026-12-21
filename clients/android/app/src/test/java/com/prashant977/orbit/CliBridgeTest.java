package com.prashant977.orbit;

import com.prashant977.orbit.engine.AiPlanner;
import com.prashant977.orbit.engine.CliBridge;
import com.prashant977.orbit.engine.Mode;

/** v2.2 Termux CLI bridge mock tests (no real CLI/login). */
public final class CliBridgeTest {
    private static int checks;
    public static void main(String[] args) throws Exception {
        check(CliBridge.configured("claude", "tok"), "configured");
        check(!CliBridge.configured("none", "tok"), "none provider");
        check(!CliBridge.configured("claude", ""), "no token");
        check(CliBridge.redact("token=secret123 ok", "secret123")
                .equals("token=[bridge-token-redacted] ok"), "redaction");
        // v2.3 bridge gating: configured != verified signed-in.
        String fp = CliBridge.tokenFingerprint("tok");
        check(!CliBridge.canRoute("codex", "tok", "", ""),
                "unverified bridge cannot route");
        check(CliBridge.canRoute("codex", "tok", "codex", fp),
                "verified bridge can route");
        check(!CliBridge.canRoute("codex", "other", "codex", fp),
                "token change invalidates verification");
        check(!CliBridge.canRoute("claude", "tok", "codex", fp),
                "provider change invalidates verification");
        check(CliBridge.maskToken("secret123").indexOf("secret") < 0,
                "token masked");
        check(CliBridge.describeStatus("claude", "missing", "")
                .contains("missing"), "status missing distinct");
        check(CliBridge.describeStatus("claude", "signed-out", "")
                .contains("signed-out"), "status signed-out distinct");
        check(CliBridge.describeStatus("claude", "signed-in", "")
                .contains("signed-in"), "status signed-in distinct");
        check(CliBridge.describeStatus("claude", "", "connect refused")
                .contains("Bridge down"), "status bridge down distinct");
        check(CliBridge.extractLoginUrl(
                "visit https://claude.ai/oauth/authorize?x=1 now")
                .startsWith("https://claude.ai/oauth"), "login url extract");
        check(CliBridge.decodeSetupError(
                "Error: claude native binary not installed")
                .contains("proot"), "decoder native binary");
        check(CliBridge.decodeSetupError("ld-linux-aarch64.so.1 missing")
                .contains("glibc"), "decoder glibc");
        check(CliBridge.decodeSetupError("Could not resolve host")
                .contains("DNS"), "decoder dns");
        check(CliBridge.decodeSetupError("xdg-open: not found")
                .contains("termux-open-url"), "decoder browser open");
        check(CliBridge.CLAUDE_WIZARD.length >= 8
                && CliBridge.CLAUDE_WIZARD[6][1].contains("claude auth login"),
                "wizard login step");
        check(CliBridge.setupCommands().contains("claude auth login")
                && CliBridge.setupCommands().contains("codex login")
                && CliBridge.setupCommands().contains("orbit-cli-bridge.py"),
                "setup commands");
        CliBridge.setTransportForTest((method, url, token, body, timeout) -> {
            if (url.contains("/status")) {
                return "{\"ok\":true,\"provider\":\"claude\",\"status\":\"signed-in\"}";
            }
            return "{\"ok\":true,\"text\":\"{\\\"answer\\\":\\\"karta hun\\\","
                    + "\\\"steps\\\":[{\\\"action\\\":\\\"volume_down\\\","
                    + "\\\"target\\\":\\\"20\\\"}]}\"}";
        });
        check(CliBridge.status("claude", "tok").equals("signed-in"), "status mock");
        AiPlanner.AiResult r = CliBridge.plan("claude", "tok",
                "volume kam karo", "", "", Mode.ACTION, "");
        check(r.plan.steps.size() == 1
                && r.plan.steps.get(0).action
                        == CommandPlanner.Action.VOLUME_DOWN, "plan mock validated");
        CliBridge.setTransportForTest((method, url, token, body, timeout) ->
                "{\"ok\":false,\"error\":\"claude CLI status: signed-out\"}");
        boolean threw = false;
        try {
            CliBridge.plan("claude", "tok", "x", "", "", Mode.ACTION, "");
        } catch (Exception e) {
            threw = e.getMessage().contains("signed-out");
        }
        check(threw, "signed-out clear error");
        CliBridge.setTransportForTest(null);
        System.out.println("CliBridgeTest: " + checks + " checks passed");
    }
    private static void check(boolean ok, String name) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + name);
    }
}
