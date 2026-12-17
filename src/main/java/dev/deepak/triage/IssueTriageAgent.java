package dev.deepak.triage;

import com.sun.net.httpserver.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Receives GitHub "issues" webhooks, triages new issues with an LLM (or an offline mock),
 * and writes a label + summary + drafted reply to a log file and an optional notify webhook.
 * It never comments on or labels the issue by itself: a human reviews the draft first.
 */
public class IssueTriageAgent {
    private final Llm llm, fallback = new Llm.Mock();
    private final String secret, notifyUrl;
    private final Path log;
    private final HttpClient http = HttpClient.newHttpClient();

    IssueTriageAgent(Llm llm, String secret, String notifyUrl, Path log) {
        this.llm = llm; this.secret = secret; this.notifyUrl = notifyUrl; this.log = log;
    }

    /** Checks GitHub's X-Hub-Signature-256 header. */
    static boolean validSignature(String secret, byte[] body, String header) throws Exception {
        if (header == null || !header.startsWith("sha256=")) return false;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        StringBuilder sb = new StringBuilder("sha256=");
        for (byte x : mac.doFinal(body)) sb.append(String.format("%02x", x));
        return MessageDigest.isEqual(sb.toString().getBytes(StandardCharsets.UTF_8), header.getBytes(StandardCharsets.UTF_8));
    }

    /** Why this issue should not be triaged, or null to triage it. */
    static String skipReason(Map<?, ?> payload, Map<?, ?> issue) {
        if (isBot(issue.get("user")) || isBot(payload.get("sender"))) return "bot author";
        Object labels = issue.get("labels");
        if (labels instanceof List<?> list && !list.isEmpty()) return "already labelled";
        return null;
    }

    private static boolean isBot(Object user) {
        if (!(user instanceof Map<?, ?> map)) return false;
        return "Bot".equalsIgnoreCase(String.valueOf(map.get("type")))
                || String.valueOf(map.get("login")).endsWith("[bot]");
    }

    /** Handles one webhook. Returns an HTTP status code. */
    int handle(String event, String signature, byte[] body) throws Exception {
        if (secret != null && !validSignature(secret, body, signature)) return 401;
        if (!"issues".equals(event)) return 202;
        Map<?, ?> payload = (Map<?, ?>) MiniJson.parse(new String(body, StandardCharsets.UTF_8));
        if (!"opened".equals(payload.get("action"))) return 202;
        Map<?, ?> issue = (Map<?, ?>) payload.get("issue");
        String title = String.valueOf(issue.get("title"));
        String text = issue.get("body") == null ? "" : String.valueOf(issue.get("body"));
        String repo = String.valueOf(((Map<?, ?>) payload.get("repository")).get("full_name"));
        String skip = skipReason(payload, issue);
        if (skip != null) {
            Map<String, Object> rec = new LinkedHashMap<>();
            rec.put("repo", repo);
            rec.put("issue", issue.get("number"));
            rec.put("skipped", true);
            rec.put("reason", skip);
            Files.write(log, (MiniJson.write(rec) + System.lineSeparator()).getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            System.out.println("Skipped issue #" + issue.get("number") + " in " + repo + ": " + skip);
            return 202;
        }
        Triage t;
        try { t = llm.triage(title, text); }
        catch (Exception e) { System.err.println("LLM failed (" + e.getMessage() + "), using offline rules"); t = fallback.triage(title, text); }
        Map<String, Object> rec = new LinkedHashMap<>();
        rec.put("time", Instant.now().toString()); rec.put("repo", repo);
        rec.put("issue", issue.get("number")); rec.put("title", title);
        rec.put("label", t.label); rec.put("summary", t.summary); rec.put("draftReply", t.reply);
        Files.write(log, (MiniJson.write(rec) + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        if (notifyUrl != null && !notifyUrl.isEmpty()) {
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("text", "[" + t.label + "] " + repo + " #" + ((Double) issue.get("number")).longValue() + ": " + t.summary + "\nDraft reply: " + t.reply);
            http.send(HttpRequest.newBuilder(URI.create(notifyUrl)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(MiniJson.write(n))).build(), HttpResponse.BodyHandlers.discarding());
        }
        return 200;
    }

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        String key = System.getenv("LLM_API_KEY");
        Llm llm = (key == null || key.isEmpty()) ? new Llm.Mock()
                : new Llm.OpenAiCompatible(System.getenv().getOrDefault("LLM_BASE_URL", "https://api.openai.com/v1"), key,
                        System.getenv().getOrDefault("LLM_MODEL", "gpt-4o-mini"));
        IssueTriageAgent agent = new IssueTriageAgent(llm, System.getenv("GITHUB_WEBHOOK_SECRET"), System.getenv("NOTIFY_WEBHOOK_URL"), Paths.get("triage-log.jsonl"));
        HttpServer server = HttpServer.create(new java.net.InetSocketAddress(port), 0);
        server.createContext("/webhook/github", ex -> {
            int code;
            try {
                byte[] body = ex.getRequestBody().readAllBytes();
                code = "POST".equals(ex.getRequestMethod())
                        ? agent.handle(ex.getRequestHeaders().getFirst("X-GitHub-Event"), ex.getRequestHeaders().getFirst("X-Hub-Signature-256"), body) : 405;
            } catch (Exception e) { System.err.println("Bad request: " + e); code = 400; }
            ex.sendResponseHeaders(code, -1);
            ex.close();
        });
        server.start();
        System.out.println("Issue triage agent on :" + port + " (" + (llm instanceof Llm.Mock ? "offline mock rules" : "LLM mode") + ", signature check "
                + (agent.secret != null ? "ON" : "OFF") + ")");
    }
}
