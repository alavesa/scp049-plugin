package fi.alavesa.scp049.ai;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import fi.alavesa.scp049.config.Settings;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * The Gemini REST API ({@code POST <endpoint>/models/<model>:generateContent}), fully asynchronous. The future completes
 * on an HTTP worker thread - never on the server thread - and never exceptionally: every failure is a {@link GeminiResult}.
 * Hop back to the server thread before touching Bukkit.
 * <p>
 * A request that fails with 429, a 5xx status or a timeout is retried with exponential backoff
 * (gemini.max-retries, gemini.retry-base-delay-ms, doubling). The API key travels only in the {@code x-goog-api-key}
 * header and is scrubbed from every error text.
 */
public final class GeminiClient {

    private static final Gson GSON = new Gson();

    private final Supplier<Settings> settings;
    private final ExecutorService executor;
    private final HttpClient http;

    public GeminiClient(Supplier<Settings> settings) {
        this.settings = settings;
        this.executor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "SCP049-Gemini");
            t.setDaemon(true);
            return t;
        });
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).executor(executor).build();
    }

    /** @param turns the conversation, oldest first, starting with and ending on a user turn */
    public CompletableFuture<GeminiResult> generate(String systemPrompt, List<Turn> turns) {
        Settings s = settings.get();
        String key = s.effectiveApiKey();
        if (key.isEmpty())
            return CompletableFuture.completedFuture(GeminiResult.failure("no Gemini API key: set gemini.api-key in config.yml or the environment variable GEMINI_API_KEY", 0));
        String body = GSON.toJson(body(s, systemPrompt, turns));
        return attempt(s, key, body, 0, System.nanoTime());
    }

    private CompletableFuture<GeminiResult> attempt(Settings s, String key, String body, int n, long started) {
        HttpRequest request;
        try {
            String model = URLEncoder.encode(s.model, StandardCharsets.UTF_8).replace("+", "%20");
            request = HttpRequest.newBuilder(URI.create(s.endpoint + "/models/" + model + ":generateContent"))
                .timeout(Duration.ofSeconds(s.timeoutSeconds))
                .header("Content-Type", "application/json; charset=utf-8")
                .header("x-goog-api-key", key)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        } catch (IllegalArgumentException e) {
            return CompletableFuture.completedFuture(GeminiResult.failure("gemini.endpoint / gemini.model make an invalid URL: " + scrub(e.getMessage(), key), 0));
        }
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).handle((response, error) -> {
            long millis = (System.nanoTime() - started) / 1_000_000;
            GeminiResult result;
            boolean retryable;
            if (error != null) {
                Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
                retryable = true;
                result = GeminiResult.failure(cause instanceof HttpTimeoutException
                    ? "no answer within " + s.timeoutSeconds + " s (gemini.timeout-seconds)"
                    : cause.getClass().getSimpleName() + ": " + scrub(String.valueOf(cause.getMessage()), key), millis);
            } else {
                result = interpret(response.statusCode(), response.body(), millis, key);
                retryable = response.statusCode() == 429 || response.statusCode() / 100 == 5;
            }
            if (result.ok() || !retryable || n >= s.maxRetries) return CompletableFuture.completedFuture(result);
            long wait = (long) s.retryBaseDelayMs << n;
            return CompletableFuture.supplyAsync(() -> null, CompletableFuture.delayedExecutor(wait, TimeUnit.MILLISECONDS, executor))
                .thenCompose(v -> attempt(s, key, body, n + 1, started));
        }).thenCompose(f -> f);
    }

    static JsonObject body(Settings s, String systemPrompt, List<Turn> turns) {
        JsonObject body = new JsonObject();
        if (systemPrompt != null && !systemPrompt.isBlank()) body.add("systemInstruction", content(null, systemPrompt));
        JsonArray contents = new JsonArray();
        for (Turn t : turns) contents.add(content(t.role(), t.text()));
        body.add("contents", contents);
        JsonObject generation = new JsonObject();
        generation.addProperty("temperature", s.temperature);
        generation.addProperty("maxOutputTokens", s.maxOutputTokens);
        generation.addProperty("candidateCount", 1);
        if (!s.thinkingLevel.isEmpty()) {
            JsonObject thinking = new JsonObject();
            thinking.addProperty("thinkingLevel", s.thinkingLevel);
            generation.add("thinkingConfig", thinking);
        }
        body.add("generationConfig", generation);
        return body;
    }

    private static JsonObject content(String role, String text) {
        JsonObject part = new JsonObject();
        part.addProperty("text", text);
        JsonArray parts = new JsonArray();
        parts.add(part);
        JsonObject content = new JsonObject();
        if (role != null) content.addProperty("role", role);
        content.add("parts", parts);
        return content;
    }

    /** Package-private for tests: maps an HTTP response to a result. */
    static GeminiResult interpret(int status, String body, long millis, String key) {
        JsonObject json = null;
        try {
            JsonElement parsed = JsonParser.parseString(body == null ? "" : body);
            if (parsed.isJsonObject()) json = parsed.getAsJsonObject();
        } catch (RuntimeException ignored) {
            // not JSON (a proxy's HTML error page): reported by status below
        }
        if (status < 200 || status >= 300) {
            String message = "";
            if (json != null && json.has("error") && json.get("error").isJsonObject()) {
                JsonObject e = json.getAsJsonObject("error");
                message = string(e.get("status")) + (e.has("message") ? " - " + string(e.get("message")) : "");
            }
            return GeminiResult.failure(scrub("HTTP " + status + (message.isBlank() ? "" : ": " + shorten(message)), key), millis);
        }
        if (json == null) return GeminiResult.failure("HTTP " + status + " but the body is not JSON", millis);
        StringBuilder text = new StringBuilder();
        String finish = "";
        if (json.has("candidates") && json.get("candidates").isJsonArray() && !json.getAsJsonArray("candidates").isEmpty()
            && json.getAsJsonArray("candidates").get(0).isJsonObject()) {
            JsonObject candidate = json.getAsJsonArray("candidates").get(0).getAsJsonObject();
            finish = string(candidate.get("finishReason"));
            if (candidate.has("content") && candidate.get("content").isJsonObject() && candidate.getAsJsonObject("content").has("parts")) {
                for (JsonElement p : candidate.getAsJsonObject("content").getAsJsonArray("parts")) {
                    if (!p.isJsonObject()) continue;
                    JsonObject part = p.getAsJsonObject();
                    if (part.has("thought") && part.get("thought").isJsonPrimitive() && part.get("thought").getAsBoolean()) continue;   // reasoning summary
                    text.append(string(part.get("text")));
                }
            }
        }
        if (!text.toString().isBlank()) return GeminiResult.success(text.toString(), millis);
        return GeminiResult.failure("the response has no text" + (finish.isEmpty() ? "" : " (finishReason " + finish + ")")
            + (finish.equals("MAX_TOKENS") ? " - raise gemini.max-output-tokens or lower gemini.thinking-level" : ""), millis);
    }

    private static String string(JsonElement e) { return e == null || !e.isJsonPrimitive() ? "" : e.getAsString(); }

    private static String shorten(String s) {
        String one = s.replaceAll("\\s+", " ").trim();
        return one.length() > 300 ? one.substring(0, 300) + "..." : one;
    }

    private static String scrub(String text, String key) { return key.isEmpty() ? text : text.replace(key, "<key>"); }

    /** Aborts requests in flight and stops the worker threads. */
    public void close() {
        http.shutdownNow();
        executor.shutdownNow();
    }
}
