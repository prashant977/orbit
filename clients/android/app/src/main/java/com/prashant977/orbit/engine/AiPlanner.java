package com.prashant977.orbit.engine;

import com.prashant977.orbit.CommandPlanner;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Offline-AI planner: the local llama-server model plans actions, Orbit
 * validates them. The model never executes anything directly.
 *
 * Endpoint: configurable, default http://127.0.0.1:8081 (OpenAI-compatible,
 * served by llama.cpp in the Termux Dev Engine; a LAN IP is also accepted).
 * The model must reply with
 * one JSON object:
 *   {"answer":"...","steps":[{"action":"open_app|youtube_search|
 *     search_in_app|tap_text|tap_content_description|type_text|scroll|
 *     volume_up|volume_down|set_volume|mute|unmute|back|home|recents|
 *     notifications|quick_settings|press_enter|read_screen|wait|done",
 *     "target":"...","text":"...","reason":"..."}]}
 *
 * v0.9: every AI HTTP call goes through AiGateway (single-flight):
 * planner preempts Code Studio, duplicate chat asks are dropped,
 * so llama-server's single generation slot is never flooded. Planner
 * prompt is compact with a stable cache-friendly prefix.
 *
 * v0.8: YouTube search and volume are planned HERE by the local AI.
 * Deterministic code only validates parameters, executes the chosen
 * primitives, verifies each step, and feeds failures back for replan
 * (max 2). There is no pre-AI intent bypass for search/volume.
 * Every step is checked against an allowlist here; unknown/unsafe actions
 * are rejected, credentials are refused, and risky plans still go through
 * SafetyGate confirmation in the UI layer.
 */
public final class AiPlanner {

    public static final String DEFAULT_ENDPOINT = "http://127.0.0.1:8081";
    public static final String ENDPOINT = DEFAULT_ENDPOINT + "/v1/chat/completions";
    public static final String DEFAULT_MODEL = "qwen2.5-0.5b-instruct";
    public static final String PLANNER_MODEL = "qwen2.5-0.5b-instruct";
    public static final String BRAIN_15B_MODEL = "qwen2.5-1.5b-instruct";
    public static final String PLANNER_TINY_MODEL = "qwen2.5-0.5b-instruct";
    // 3B model on Nothing Phone 1 can need >45s for a cold plan (v0.7
    // screenshot timed out at 45s); 90s default, cancel anytime.
    public static final int DEFAULT_TIMEOUT_MS = 90_000;
    /** Planner latency above this suggests switching to the 1.5B model. */
    public static final long SLOW_PLANNER_MS = 35_000;
    public static final String FAST_MODEL = PLANNER_TINY_MODEL;
    private static volatile boolean fastMode = true;
    private static volatile long plannerTotalMs; private static volatile long plannerCount;
    public static void setFastMode(boolean on){fastMode=on;}
    public static boolean fastMode(){return fastMode;}
    public static long avgPlannerMs(){return plannerCount==0?-1:plannerTotalMs/plannerCount;}
    public static long plannerCount(){return plannerCount;}
    private static final int MAX_STEPS = 8;
    private static volatile HttpURLConnection activeConnection;
    /** Single-flight gate shared by planner + Code Studio (v0.9). */
    private static final AiGateway GATEWAY = new AiGateway();
    private static volatile long lastPlannerLatencyMs = -1;
    private static volatile boolean lastPlannerTimedOut;

    public static AiGateway gateway() { return GATEWAY; }
    public static long lastPlannerLatencyMs() { return lastPlannerLatencyMs; }
    /** True when the 1.5B model would likely plan much faster. */
    public static boolean plannerSlow() {
        return lastPlannerTimedOut || lastPlannerLatencyMs > SLOW_PLANNER_MS;
    }
    // Last AI request diagnostics (no passwords ever stored here).
    private static volatile String lastCommand = "";
    private static volatile String lastEndpoint = "";
    private static volatile String lastModel = "";
    private static volatile long lastStartedAt;
    private static volatile int lastHttpStatus = -1;
    private static volatile long lastLatencyMs = -1;
    private static volatile String lastOutcome = "No AI request yet.";

    public static String lastAiRequestSummary() {
        if (lastStartedAt == 0) return "Last AI request: none yet. "
                + "Give a non-instant command (e.g. volume kam karo) "
                + "with offline AI actions ON.";
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(
                "HH:mm:ss", Locale.ROOT);
        return "Last AI request:\n"
                + "Command: " + lastCommand + "\n"
                + "Endpoint: " + lastEndpoint + "/v1/chat/completions\n"
                + "Model: " + lastModel + "\n"
                + "Started: " + fmt.format(new java.util.Date(lastStartedAt)) + "\n"
                + "HTTP status: " + (lastHttpStatus < 0 ? "—" : lastHttpStatus) + "\n"
                + "Latency: " + (lastLatencyMs < 0 ? "—" : lastLatencyMs + "ms") + "\n"
                + "Outcome: " + lastOutcome + "\n"
                + GATEWAY.statusSummary()
                + (plannerSlow()
                        ? "\nPlanner slow hai (" + (lastPlannerLatencyMs < 0
                                ? "timeout" : lastPlannerLatencyMs + "ms")
                                + "). 1.5B model ("
                                + FAST_MODEL + ") zyada fast plan karega — "
                                + "neeche 'Use 1.5B model' button hai."
                        : "");
    }

    /** Thrown when the hard planner deadline expires. */
    public static final class AiTimeoutException extends Exception {
        AiTimeoutException(String message) { super(message); }
    }

    public static final class Health {
        public final boolean reachable;
        public final long millis;
        public final String detail;
        Health(boolean reachable, long millis, String detail) {
            this.reachable = reachable; this.millis = millis; this.detail = detail;
        }
    }

    /** Disconnect the in-flight AI request, if any. Safe from any thread. */
    public static void cancelActive() {
        GATEWAY.cancelActive("cancelled by user/watchdog");
        HttpURLConnection conn = activeConnection;
        if (conn != null) {
            try { conn.disconnect(); } catch (Exception ignored) {}
        }
    }

    /** Thrown when a request is preempted/superseded/cancelled (not an error). */
    public static final class AiCancelledException extends Exception {
        AiCancelledException(String message) { super(message); }
    }

    /**
     * Accept "192.168.1.20", "192.168.1.20:8081", "http://192.168.1.20:8081",
     * or a full ".../v1/chat/completions" URL; return the base URL.
     */
    public static String normalizeBase(String endpoint) {
        String value = endpoint == null ? "" : endpoint.trim();
        if (value.isEmpty()) value = DEFAULT_ENDPOINT;
        if (!value.startsWith("http://") && !value.startsWith("https://")) {
            value = "http://" + value;
        }
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        if (value.endsWith("/v1/chat/completions")) {
            value = value.substring(0, value.length() - "/v1/chat/completions".length());
        } else if (value.endsWith("/v1")) {
            value = value.substring(0, value.length() - 3);
        }
        // Bare host/IP with no port gets the llama-server default port.
        try {
            URL url = new URL(value);
            if (url.getPort() < 0 && (url.getPath() == null || url.getPath().isEmpty())) {
                value = url.getProtocol() + "://" + url.getHost() + ":8081";
            }
        } catch (Exception ignored) {}
        return value;
    }

    public static String chatEndpoint(String endpoint) {
        return normalizeBase(endpoint) + "/v1/chat/completions";
    }

    /** Fast health check: /health, then /v1/models. Blocking; background only. */
    /**
     * Brain-client transport seam. Production = HttpURLConnection to
     * llama-server. Sandbox tests inject a mock transport because the
     * VM network policy intercepts Java TCP; parser/timeout/coverage
     * logic under test is the real production code either way.
     */
    public interface Transport {
        Response get(String url, int timeoutMs) throws Exception;
        Response post(String url, String jsonBody, int timeoutMs)
                throws Exception;
    }
    public static final class Response {
        public final int code;
        public final String body;
        public Response(int code, String body) {
            this.code = code;
            this.body = body == null ? "" : body;
        }
    }
    private static volatile Transport testTransport;
    public static void setTransportForTest(Transport transport) {
        testTransport = transport;
    }

    public static Health healthCheck(String endpoint) {
        String base = normalizeBase(endpoint);
        long started = System.currentTimeMillis();
        String lastError = "";
        for (String path : new String[]{"/health", "/v1/models"}) {
            if (testTransport != null) {
                try {
                    Response r = testTransport.get(base + path, 3000);
                    lastHttpStatus = r.code;
                    long ms = System.currentTimeMillis() - started;
                    if (r.code >= 200 && r.code < 300) {
                        return new Health(true, ms,
                                base + path + " HTTP " + r.code);
                    }
                    lastError = path + " HTTP " + r.code;
                } catch (Exception e) {
                    lastError = path + ": " + friendlyError(e);
                }
                continue;
            }
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(base + path).openConnection();
                conn.setConnectTimeout(3000);
                conn.setReadTimeout(3000);
                conn.setRequestMethod("GET");
                int code = conn.getResponseCode();
            lastHttpStatus = code;
                String body = readLimited(code >= 200 && code < 300
                        ? conn.getInputStream() : conn.getErrorStream(), 4000);
                long ms = System.currentTimeMillis() - started;
                if (code >= 200 && code < 300) {
                    String model = "";
                    try {
                        JSONArray data = new JSONObject(body).optJSONArray("data");
                        if (data != null && data.length() > 0) {
                            model = data.optJSONObject(0) == null ? ""
                                    : data.optJSONObject(0).optString("id", "");
                        }
                    } catch (Exception ignored) {}
                    return new Health(true, ms, base + path + " HTTP " + code
                            + (model.isEmpty() ? "" : " · model " + model));
                }
                lastError = path + " HTTP " + code + " " + clip(body, 160);
            } catch (Exception e) {
                lastError = path + ": " + friendlyError(e);
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return new Health(false, System.currentTimeMillis() - started,
                base + " not reachable — " + lastError);
    }

    private static String friendlyError(Exception e) {
        if (e instanceof SocketTimeoutException) return "timeout";
        String m = e.getMessage();
        return e.getClass().getSimpleName() + (m == null || m.isEmpty() ? "" : ": " + m);
    }

    private static String readLimited(InputStream stream, int maxChars) throws Exception {
        if (stream == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            char[] buf = new char[2048];
            int n;
            while ((n = reader.read(buf)) > 0 && sb.length() < maxChars) {
                sb.append(buf, 0, Math.min(n, maxChars - sb.length()));
            }
        }
        return sb.toString();
    }

    public static final class AiResult {
        public final String answer;
        public final CommandPlanner.Plan plan; // may have zero steps (answer only)
        AiResult(String answer, CommandPlanner.Plan plan) {
            this.answer = answer == null ? "" : answer.trim();
            this.plan = plan;
        }
    }

    private AiPlanner() {}

    /**
     * Compact planner system prompt (v0.9). Deliberately short: prefill
     * cost dominates planner latency on-device. Keep byte-stable so the
     * llama.cpp prompt cache hits across requests.
     */
    static final String SYSTEM_PROMPT =
            "Orbit planner. Reply ONLY JSON {\"answer\":\"short\",\"steps\":"
            + "[{\"action\":\"..\",\"target\":\"..\",\"text\":\"..\"}]}. "
            + "Actions: open_app(target) youtube_search(text) search_in_app(text) "
            + "tap_text(target) type_text(text) press_enter scroll(target=down/up) "
            + "touch_tap(target,x,y,expect) touch_long_press(target,x,y,expect) "
            + "touch_swipe(x,y,x2,y2,expect) touch_drag(target,x,y,x2,y2,expect) "
            + "point_at(target,x,y) coords 0-1000, expect any_change|"
            + "foreground_change|package:<pkg>|text:<visible>|text_gone:<gone>. "
            + "volume_down(target=pts) volume_up(target=pts) set_volume(target=pct) "
            + "mute unmute back home read_screen wait(target=sec) done. "
            + "1-3 steps, cover every part. volume kam=volume_down 20, thoda=10, "
            + "aadha=set_volume 50. app=youtube+usme X search=youtube_search X. "
            + "Question only: steps=[]. Never password/OTP.\n"
            + "open YouTube search lo-fi->{\"answer\":\"karta hun\",\"steps\":"
            + "[{\"action\":\"youtube_search\",\"text\":\"lo-fi\"}]}\n"
            + "volume kam karo->{\"answer\":\"karta hun\",\"steps\":"
            + "[{\"action\":\"volume_down\",\"target\":\"20\"}]}";

    /** Planner prompt size guard for tests/diagnostics. */
    public static int systemPromptChars() { return SYSTEM_PROMPT.length(); }

    /** Blocking call — always run on a background thread. */
    public static AiResult plan(String command, String screenSummary,
                                Mode mode, String model) throws Exception {
        return plan(command, screenSummary, mode, model, "",
                DEFAULT_ENDPOINT, DEFAULT_TIMEOUT_MS);
    }

    public static AiResult plan(String command, String screenSummary,
                                Mode mode, String model,
                                String conversationContext) throws Exception {
        return plan(command, screenSummary, mode, model, conversationContext,
                DEFAULT_ENDPOINT, DEFAULT_TIMEOUT_MS);
    }

    /** Ambient-session overload with configurable endpoint + hard deadline. */
    public static AiResult plan(String command, String screenSummary,
                                Mode mode, String model,
                                String conversationContext,
                                String endpoint, int timeoutMs) throws Exception {
        return planInternal(command, screenSummary, mode, model,
                conversationContext, endpoint, timeoutMs, "");
    }

    /**
     * Replan after a validation/execution failure. The failure, previous
     * plan and current foreground/screen are fed back to the SAME local
     * AI; deterministic code never silently substitutes its own intent.
     */
    public static AiResult replan(String command, String screenSummary,
                                  Mode mode, String model,
                                  String conversationContext,
                                  String endpoint, int timeoutMs,
                                  String previousPlan, String failure)
            throws Exception {
        String feedback = "PREVIOUS PLAN FAILED. Previous plan:\n"
                + clip(previousPlan, 500)
                + "\nFailure/verification feedback: " + clip(failure, 400)
                + "\nReturn a NEW complete JSON plan that fixes this. "
                + "If youtube_search verification failed, prefer "
                + "tap_content_description Search, then type_text query, "
                + "then press_enter. Do not repeat a step that just failed "
                + "in exactly the same way.";
        return planInternal(command, screenSummary, mode, model,
                conversationContext, endpoint, timeoutMs, feedback);
    }

    private static AiResult planInternal(String command, String screenSummary,
                                Mode mode, String model,
                                String conversationContext,
                                String endpoint, int timeoutMs,
                                String feedback) throws Exception {
        // v0.9 latency: much smaller prompt. Every extra hundred tokens
        // is seconds of prefill on a phone CPU.
        command = clip(command == null ? "" : command.trim(), 240);
        screenSummary = clip(screenSummary == null ? "" : screenSummary, fastMode ? 600 : 1200);
        conversationContext = clip(conversationContext == null
                ? "" : conversationContext, fastMode ? 320 : 900);
        // Stable prefix (identical every request) so llama.cpp prompt
        // cache can reuse it; mode/context/screen go in the user turn.
        String system = SYSTEM_PROMPT;
        String user = command
                + "\n" + AndroidContextPack.compact()
                + (conversationContext.isEmpty() ? "" : "\nCtx:" + conversationContext)
                + (screenSummary.isEmpty() ? "" : "\nScr:" + screenSummary)
                + (mode == Mode.DRY_RUN || mode == Mode.GUIDE ? "\nDry-run plan only." : "")
                + (feedback == null || feedback.isEmpty()
                        ? "" : "\n" + clip(feedback, 350));
        lastCommand = command;
        lastEndpoint = normalizeBase(endpoint);
        lastModel = model == null || model.trim().isEmpty() ? DEFAULT_MODEL : model.trim();
        lastStartedAt = System.currentTimeMillis();
        lastHttpStatus = -1;
        lastLatencyMs = -1;
        lastOutcome = "request in flight…";
        TaskTrace.log("Sending to local AI: \"" + command + "\" endpoint="
                + lastEndpoint + " model=" + lastModel);
        TaskTrace.log("AI planning start endpoint=" + normalizeBase(endpoint)
                + " timeout=" + timeoutMs + "ms contextChars="
                + conversationContext.length() + " screenChars="
                + screenSummary.length() + " replan=" + (feedback != null && !feedback.isEmpty()));
        long started = System.currentTimeMillis();
        String content;
        try {
            content = callChat(model, system, user, 0.0,
                    endpoint, timeoutMs, fastMode ? 96 : 256,
                    AiGateway.Priority.PLANNER, "", true);
            lastPlannerTimedOut = false;
        } catch (AiTimeoutException e) {
            lastPlannerTimedOut = true;
            lastPlannerLatencyMs = System.currentTimeMillis() - started;
            throw e;
        }
        lastPlannerLatencyMs = System.currentTimeMillis() - started;
        plannerTotalMs += lastPlannerLatencyMs; plannerCount++;
        TaskTrace.log("AI planning HTTP done in "
                + (System.currentTimeMillis() - started) + "ms, replyChars="
                + content.length());
        AiResult result;
        try {
            result = parse(command, content);
        } catch (Exception e) {
            lastOutcome = "AI replied but JSON parse failed: " + e.getMessage()
                    + " | raw reply start: " + clip(content, 240);
            TaskTrace.log("AI parse failed " + e);
            throw e;
        }
        lastLatencyMs = System.currentTimeMillis() - started;
        lastOutcome = "AI plan received: " + result.plan.steps.size()
                + " step(s) — " + result.plan.describe().replace('\n', ';');
        TaskTrace.log("AI plan parsed steps=" + result.plan.steps.size()
                + " answerChars=" + result.answer.length()
                + " plan=" + result.plan.describe().replace('\n', ';'));
        return result;
    }

    /** Screen summary only when grounding is actually needed (fast mode). */
    public static boolean needsScreen(String command) {
        if (command == null) return false;
        String c = command.toLowerCase(Locale.ROOT);
        return c.contains("tap") || c.contains("click") || c.contains("type")
                || c.contains("likho") || c.contains("screen") || c.contains("padho")
                || c.contains("ye wala") || c.contains("is par") || c.contains("button");
    }
    private static volatile long lastWarmupAt;
    /** Tiny warmup so first real plan does not pay cold-start. Best-effort. */
    public static void warmup(String endpoint, String model) {
        long now = System.currentTimeMillis();
        if (now - lastWarmupAt < 300_000 || GATEWAY.isBusy()) return;
        lastWarmupAt = now;
        try {
            callChat(model, SYSTEM_PROMPT, "volume kam karo", 0.0, endpoint,
                    30_000, 1, AiGateway.Priority.PLANNER, "", true);
            TaskTrace.log("AI planner warmup done");
        } catch (Exception e) {
            TaskTrace.log("AI planner warmup skipped: " + e.getMessage());
        }
    }

    /**
     * Deterministic VALIDATION only (not intent planning): does the AI
     * plan cover the search/volume parts the user asked for? Returns
     * feedback for an AI replan, or "" when covered / not applicable.
     */
    public static String coverageFeedback(String command, CommandPlanner.Plan plan) {
        if (command == null || plan == null) return "";
        boolean wantsSearch = CommandPlanner.isSearchCommand(command);
        boolean wantsVolume = CommandPlanner.isVolumeCommand(command);
        if (!wantsSearch && !wantsVolume) return "";
        boolean hasSearch = false;
        boolean hasVolume = false;
        for (CommandPlanner.Step step : plan.steps) {
            switch (step.action) {
                case YOUTUBE_SEARCH:
                case SEARCH_IN_APP:
                case TYPE_TEXT:
                    hasSearch = true; break;
                case TAP_TEXT:
                case TAP_CONTENT_DESCRIPTION:
                    if (step.argument.toLowerCase(Locale.ROOT).contains("search")) {
                        hasSearch = true;
                    }
                    break;
                case VOLUME_UP:
                case VOLUME_DOWN:
                case SET_VOLUME:
                case MUTE:
                case UNMUTE:
                    hasVolume = true; break;
                default:
                    break;
            }
        }
        StringBuilder missing = new StringBuilder();
        if (wantsSearch && !hasSearch) {
            missing.append("Plan is missing the SEARCH part. Add youtube_search "
                    + "(YouTube/context app=youtube) or search_in_app with the exact query. ");
        }
        if (wantsVolume && !hasVolume) {
            missing.append("Plan is missing the VOLUME part. Add volume_down/volume_up "
                    + "(target=percent-points), set_volume (target=percent), mute or unmute. ");
        }
        if (plan.steps.isEmpty() && (wantsSearch || wantsVolume)) {
            missing.append("Empty steps are not acceptable for an action command. ");
        }
        return missing.toString().trim();
    }

    /** General offline answer (Code Studio / questions). Blocking. */
    public static String callChat(String model, String system, String user,
                                  double temperature) throws Exception {
        return callChat(model, system, user, temperature,
                DEFAULT_ENDPOINT, DEFAULT_TIMEOUT_MS, 640);
    }

    /** Code Studio entry: low priority, deduplicated by prompt. */
    public static String callChat(String model, String system, String user,
                                  double temperature, String endpoint,
                                  int timeoutMs, int maxTokens) throws Exception {
        return callChat(model, system, user, temperature, endpoint,
                timeoutMs, maxTokens, AiGateway.Priority.CODE_STUDIO,
                "code:" + Integer.toHexString(
                        (system + "\n" + user).hashCode()), false);
    }

    /**
     * Single-flight AI call. Planner preempts Code Studio; identical
     * chat asks are rejected instead of flooding llama-server.
     * The queue wait counts against the caller's timeout budget.
     */
    static String callChat(String model, String system, String user,
                           double temperature, String endpoint,
                           int timeoutMs, int maxTokens,
                           AiGateway.Priority priority, String dedupeKey,
                           boolean jsonObject) throws Exception {
        int totalTimeout = Math.max(5_000, Math.min(180_000, timeoutMs));
        long callStarted = System.currentTimeMillis();
        String label = priority == AiGateway.Priority.PLANNER
                ? "task planner" : "chat";
        if (GATEWAY.isBusy()) {
            TaskTrace.log("AI gateway: " + label + " queued ("
                    + GATEWAY.statusSummary() + ")"
                    + (priority == AiGateway.Priority.PLANNER
                            ? " — chat request preempt/cancel hoga" : ""));
        }
        AiGateway.Lease lease;
        try {
            lease = GATEWAY.acquire(priority, label, dedupeKey, totalTimeout);
        } catch (AiGateway.DuplicateRequestException
                 | AiGateway.CancelledException e) {
            TaskTrace.log("AI gateway: " + label + " not sent — "
                    + e.getMessage());
            throw new AiCancelledException(e.getMessage());
        }
        try {
            if (lease.wasQueued) {
                TaskTrace.log("AI gateway: " + label + " started after "
                        + lease.waitedMs + "ms queue wait");
            }
            int remaining = (int) Math.max(5_000,
                    totalTimeout - (System.currentTimeMillis() - callStarted));
            try {
                return doCallChat(model, system, user, temperature, endpoint,
                        remaining, maxTokens, jsonObject, lease);
            } catch (IllegalStateException e) {
                // Older llama.cpp may reject response_format; retry once
                // without it rather than failing the plan.
                if (jsonObject && e.getMessage() != null
                        && (e.getMessage().contains("HTTP 400")
                            || e.getMessage().contains("HTTP 422"))) {
                    TaskTrace.log("AI endpoint rejected response_format, "
                            + "retrying plain JSON prompt");
                    int retryRemaining = (int) Math.max(5_000, totalTimeout
                            - (System.currentTimeMillis() - callStarted));
                    return doCallChat(model, system, user, temperature,
                            endpoint, retryRemaining, maxTokens, false, lease);
                }
                throw e;
            }
        } finally {
            lease.close();
        }
    }

    private static String doCallChat(String model, String system, String user,
                                     double temperature, String endpoint,
                                     int timeoutMs, int maxTokens,
                                     boolean jsonObject,
                                     AiGateway.Lease lease) throws Exception {
        int totalTimeout = Math.max(5_000, Math.min(180_000, timeoutMs));
        long deadline = System.currentTimeMillis() + totalTimeout;
        JSONObject body = new JSONObject();
        body.put("model", model == null || model.trim().isEmpty()
                ? DEFAULT_MODEL : model.trim());
        body.put("temperature", temperature);
        body.put("max_tokens", Math.max(1, Math.min(1024, maxTokens)));
        body.put("stream", false);
        if (jsonObject) {
            // llama.cpp honours OpenAI-style JSON mode (grammar-backed);
            // callChat retries without it if the server rejects it.
            body.put("response_format",
                    new JSONObject().put("type", "json_object"));
        }
        JSONArray messages = new JSONArray();
        messages.put(new JSONObject().put("role", "system")
                .put("content", clip(system, 2500)));
        messages.put(new JSONObject().put("role", "user")
                .put("content", clip(user, 4500)));
        body.put("messages", messages);

        String url = chatEndpoint(endpoint);
        if (testTransport != null) {
            final String payload = body.toString();
            java.util.concurrent.ExecutorService exec =
                    java.util.concurrent.Executors.newSingleThreadExecutor();
            try {
                java.util.concurrent.Future<Response> future =
                        exec.submit(() -> testTransport.post(
                                url, payload, totalTimeout));
                long remainingMs = deadline - System.currentTimeMillis();
                Response r = future.get(Math.max(1, remainingMs),
                        java.util.concurrent.TimeUnit.MILLISECONDS);
                lastHttpStatus = r.code;
                if (r.code < 200 || r.code >= 300) {
                    throw new IllegalStateException("Offline AI HTTP "
                            + r.code + " at " + url + ": "
                            + clip(r.body, 300));
                }
                JSONObject json = new JSONObject(r.body);
                return json.getJSONArray("choices").getJSONObject(0)
                        .getJSONObject("message").getString("content").trim();
            } catch (java.util.concurrent.TimeoutException e) {
                lastOutcome = "AI request timeout at " + url;
                throw new AiTimeoutException("Offline AI timeout ("
                        + (totalTimeout / 1000) + "s) at " + url);
            } finally {
                exec.shutdownNow();
            }
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        activeConnection = conn;
        if (lease != null) {
            lease.setCancelAction(() -> {
                try { conn.disconnect(); } catch (Exception ignored) {}
            });
        }
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(3000);
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) throw new AiTimeoutException(
                    "Offline AI timeout (" + (totalTimeout / 1000) + "s) at " + url);
            conn.setReadTimeout((int) Math.max(1000, remaining));
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }
            int code = conn.getResponseCode();
            lastHttpStatus = code;
            String response = readLimited(code >= 200 && code < 300
                    ? conn.getInputStream() : conn.getErrorStream(), 64_000);
            if (System.currentTimeMillis() > deadline) {
                throw new AiTimeoutException("Offline AI timeout ("
                        + (totalTimeout / 1000) + "s) at " + url);
            }
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("Offline AI HTTP " + code
                        + " at " + url + ": " + clip(response, 300));
            }
            JSONObject json = new JSONObject(response);
            return json.getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").getString("content").trim();
        } catch (SocketTimeoutException e) {
            if (lease != null && lease.isCancelled()) {
                lastOutcome = "AI request cancelled/preempted";
                throw new AiCancelledException(
                        "AI request cancelled (planner priority / user cancel)");
            }
            lastOutcome = "AI request timeout at " + url;
            throw new AiTimeoutException("Offline AI timeout ("
                    + (totalTimeout / 1000) + "s) at " + url
                    + ". Model slow hai ya endpoint galat hai. "
                    + "1.5B model zyada fast rahega.");
        } catch (java.io.IOException e) {
            if (lease != null && lease.isCancelled()) {
                lastOutcome = "AI request cancelled/preempted";
                throw new AiCancelledException(
                        "AI request cancelled (planner priority / user cancel)");
            }
            throw e;
        } finally {
            if (activeConnection == conn) activeConnection = null;
            try { conn.disconnect(); } catch (Exception ignored) {}
        }
    }

    /** Robust parse: strip fences, tolerate prose around the JSON object. */
    /** Bridge planner prompt: stable Android context prefix + schema. */
    public static String plannerPrompt() {
        return SYSTEM_PROMPT + "\n" + AndroidContextPack.full();
    }
    public static String compactAndroidContext() {
        return AndroidContextPack.compact();
    }
    public static AiResult parsePlan(String command, String content) throws Exception {
        return parse(command, content);
    }
    static AiResult parse(String command, String content) throws Exception {
        String jsonText = extractJson(content);
        JSONObject obj = new JSONObject(jsonText);
        String answer = obj.optString("answer", "").trim();
        JSONArray steps = obj.optJSONArray("steps");
        boolean risky = SafetyGate.isRisky(command);
        CommandPlanner.Plan plan = new CommandPlanner.Plan(command, risky);
        if (steps != null) {
            for (int i = 0; i < steps.length() && plan.steps.size() < MAX_STEPS; i++) {
                JSONObject s = steps.optJSONObject(i);
                if (s == null) continue;
                CommandPlanner.Step step = validate(s);
                if (step == null) continue; // rejected: unknown/unsafe action
                plan.steps.add(step);
            }
        }
        // Recompute risk honestly from command + validated steps.
        boolean anyRisky = risky;
        for (CommandPlanner.Step st : plan.steps) {
            if (SafetyGate.isRisky(st.argument + " " + st.describe)) anyRisky = true;
        }
        if (anyRisky != plan.risky) {
            CommandPlanner.Plan fixed = new CommandPlanner.Plan(command, true);
            fixed.steps.addAll(plan.steps);
            plan = fixed;
        }
        if (answer.isEmpty() && plan.steps.isEmpty()) {
            answer = "Offline AI ne koi plan nahi diya. Command dobara, saaf shabdon me bolo.";
        }
        return new AiResult(answer, plan);
    }

    private static CommandPlanner.Step validate(JSONObject s) {
        String action = s.optString("action", "").trim().toLowerCase(Locale.ROOT);
        String target = clip(s.optString("target", "").trim(), 120);
        String text = clip(s.optString("text", "").trim(), 1000);
        String reason = clip(s.optString("reason", "").trim(), 160);
        String all = (target + " " + text).toLowerCase(Locale.ROOT);
        // Hard refusals: credentials, shell, arbitrary URLs from the model.
        if (all.contains("password") || all.contains("otp") || all.contains("pin code")
                || all.contains("cvv") || all.contains("http://") || all.contains("https://")
                || all.contains("git push") || all.contains("rm -") || all.contains("sudo")) {
            return null;
        }
        switch (action) {
            case "open_app":
                if (target.isEmpty()) return null;
                return step(CommandPlanner.Action.OPEN_APP, target,
                        "Open " + target + why(reason));
            case "youtube_search": {
                String query = !text.isEmpty() ? text : target;
                if (query.isEmpty()) return null;
                return step(CommandPlanner.Action.YOUTUBE_SEARCH, query,
                        "AI plan: search YouTube for \"" + clip(query, 80) + "\""
                                + why(reason));
            }
            case "search_in_app": {
                String query = !text.isEmpty() ? text : target;
                if (query.isEmpty()) return null;
                return step(CommandPlanner.Action.SEARCH_IN_APP, query,
                        "AI plan: search current app for \"" + clip(query, 80) + "\""
                                + why(reason));
            }
            case "tap_content_description": {
                String label = !target.isEmpty() ? target : text;
                if (label.isEmpty()) return null;
                return step(CommandPlanner.Action.TAP_CONTENT_DESCRIPTION, label,
                        "AI plan: tap content-description \"" + label + "\""
                                + why(reason));
            }
            case "volume_up":
            case "volume_down": {
                int delta = parsePercent(target.isEmpty() ? text : target, 20);
                delta = CommandPlanner.clampDelta(delta);
                boolean up = action.equals("volume_up");
                return step(up ? CommandPlanner.Action.VOLUME_UP
                                : CommandPlanner.Action.VOLUME_DOWN,
                        String.valueOf(delta),
                        "AI plan: " + (up ? "increase" : "reduce")
                                + " volume by " + delta + " percent-points"
                                + why(reason));
            }
            case "set_volume": {
                int percent = CommandPlanner.clampPercent(
                        parsePercent(target.isEmpty() ? text : target, 50));
                return step(CommandPlanner.Action.SET_VOLUME,
                        String.valueOf(percent),
                        "AI plan: set volume to " + percent + "%" + why(reason));
            }
            case "mute":
                return step(CommandPlanner.Action.MUTE, "",
                        "AI plan: mute" + why(reason));
            case "unmute":
                return step(CommandPlanner.Action.UNMUTE, "",
                        "AI plan: unmute" + why(reason));
            case "tap_text": {
                String label = !target.isEmpty() ? target : text;
                if (label.isEmpty()) return null;
                return step(CommandPlanner.Action.TAP_TEXT, label,
                        "Tap \"" + label + "\"" + why(reason));
            }
            case "type_text": {
                String body = !text.isEmpty() ? text : target;
                if (body.isEmpty()) return null;
                return step(CommandPlanner.Action.TYPE_TEXT, body,
                        "Type \"" + clip(body, 80) + "\"" + why(reason));
            }
            case "scroll": {
                boolean up = target.toLowerCase(Locale.ROOT).contains("up")
                        || text.toLowerCase(Locale.ROOT).contains("up");
                return step(up ? CommandPlanner.Action.SCROLL_UP
                                : CommandPlanner.Action.SCROLL_DOWN,
                        "3", "Scroll " + (up ? "up" : "down") + why(reason));
            }
            case "back":
                return step(CommandPlanner.Action.BACK, "", "Press Back" + why(reason));
            case "home":
                return step(CommandPlanner.Action.HOME, "", "Go Home" + why(reason));
            case "recents":
                return step(CommandPlanner.Action.RECENTS, "", "Open Recents" + why(reason));
            case "split_screen":
                return step(CommandPlanner.Action.SPLIT_SCREEN, "", "Split screen" + why(reason));
            case "last_app": case "switch_app":
                return step(CommandPlanner.Action.LAST_APP, "", "Switch to the last app" + why(reason));
            case "power_menu":
                return step(CommandPlanner.Action.POWER_MENU, "", "Open the power menu" + why(reason));
            case "notifications":
                return step(CommandPlanner.Action.NOTIFICATIONS, "",
                        "Open notifications" + why(reason));
            case "quick_settings":
                return step(CommandPlanner.Action.QUICK_SETTINGS, "",
                        "Open Quick Settings" + why(reason));
            case "press_enter":
                return step(CommandPlanner.Action.PRESS_ENTER, "",
                        "Press Enter/Search" + why(reason));
            case "read_screen":
                return step(CommandPlanner.Action.READ_SCREEN, "",
                        "Read visible screen text" + why(reason));
            case "wait": {
                int secs = 2;
                try { secs = Integer.parseInt(target.replaceAll("[^0-9]", "")); }
                catch (Exception ignored) {}
                secs = Math.max(1, Math.min(10, secs));
                return step(CommandPlanner.Action.WAIT, String.valueOf(secs),
                        "Wait " + secs + "s" + why(reason));
            }
            case "touch_tap": case "tap_at":
            case "touch_long_press": case "long_press":
            case "touch_swipe": case "swipe":
            case "touch_drag": case "drag":
            case "touch_scroll": case "point_at": case "cursor_point": {
                TouchPlan touch = TouchPlan.fromPlanner(action, target, text,
                        s.optInt("x", 0), s.optInt("y", 0),
                        s.optInt("x2", 0), s.optInt("y2", 0),
                        s.optString("expect", "any_change"));
                if (touch == null) return null;
                return step(CommandPlanner.Action.TOUCH, touch.encode(),
                        "AI touch plan: " + touch.describe() + why(reason));
            }
            case "done":
                return null; // terminal marker, not an executable step
            default:
                return null; // unknown action: rejected
        }
    }

    private static CommandPlanner.Step step(CommandPlanner.Action a, String arg, String desc) {
        return new CommandPlanner.Step(a, arg, desc);
    }

    private static int parsePercent(String value, int fallback) {
        if (value == null) return fallback;
        try {
            String digits = value.replaceAll("[^0-9]", "");
            if (digits.isEmpty()) return fallback;
            return Integer.parseInt(digits);
        } catch (Exception e) {
            return fallback;
        }
    }

    private static String why(String reason) {
        return reason == null || reason.isEmpty() ? "" : " (" + reason + ")";
    }

    private static String extractJson(String content) throws Exception {
        if (content == null) throw new IllegalStateException("Empty AI reply");
        String s = content.trim();
        int fence = s.indexOf("```");
        if (fence >= 0) {
            int nl = s.indexOf('\n', fence);
            int end = s.lastIndexOf("```");
            if (nl > fence && end > nl) s = s.substring(nl + 1, end).trim();
        }
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        if (start >= 0 && end > start) {
            // Small-model JSON repair: trailing commas before ] or }.
            return s.substring(start, end + 1)
                    .replaceAll(",\\s*([}\\]])", "$1");
        }
        if (start < 0 || end <= start) {
            // Model answered in prose: treat whole reply as the answer.
            JSONObject fallback = new JSONObject();
            fallback.put("answer", clip(s, 2000));
            fallback.put("steps", new JSONArray());
            return fallback.toString();
        }
        return s.substring(start, end + 1);
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
