package dev.deepak.triage;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Tiny dependency-free test runner. Exits 1 on failure. */
public class Tests {
    static int failed = 0;
    static void check(boolean ok, String name) { System.out.println((ok ? "PASS " : "FAIL ") + name); if (!ok) failed++; }

    static String sign(String secret, byte[] body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        StringBuilder sb = new StringBuilder("sha256=");
        for (byte b : mac.doFinal(body)) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    public static void main(String[] a) throws Exception {
        Llm.Mock mock = new Llm.Mock();
        check(mock.triage("App crashes with NullPointerException", "stack trace below").label.equals("bug"), "mock labels crash as bug");
        check(mock.triage("Please add dark mode", "would be nice").label.equals("feature"), "mock labels request as feature");
        check(mock.triage("How do I configure the port?", "").label.equals("question"), "mock labels how-to as question");

        String reply = "{\"choices\":[{\"message\":{\"content\":\"Sure: {\\\"label\\\":\\\"BUG\\\",\\\"summary\\\":\\\"Crash on start\\\",\\\"reply\\\":\\\"Please share logs.\\\"}\"}}]}";
        Triage t = Llm.OpenAiCompatible.parseModelReply(reply);
        check(t.label.equals("bug") && t.summary.equals("Crash on start"), "parses model reply wrapped in text");
        check(Llm.OpenAiCompatible.parseModelReply(reply.replace("BUG", "weird")).label.equals("question"), "unknown label becomes question");

        byte[] body = "{\"action\":\"opened\",\"issue\":{\"number\":7,\"title\":\"Login fails with error 500\",\"body\":\"stack trace\"},\"repository\":{\"full_name\":\"acme/app\"}}".getBytes(StandardCharsets.UTF_8);
        check(IssueTriageAgent.validSignature("s3cret", body, sign("s3cret", body)), "accepts correct signature");
        check(!IssueTriageAgent.validSignature("s3cret", body, sign("other", body)), "rejects wrong signature");
        check(!IssueTriageAgent.validSignature("s3cret", body, null), "rejects missing signature");

        Path log = Files.createTempFile("triage", ".jsonl");
        IssueTriageAgent agent = new IssueTriageAgent(mock, "s3cret", null, log);
        check(agent.handle("issues", "sha256=bad", body) == 401, "bad signature gets 401");
        check(agent.handle("issues", sign("s3cret", body), body) == 200, "valid issue webhook gets 200");
        check(agent.handle("ping", sign("s3cret", body), body) == 202, "non-issue event ignored");
        String bot = "{\"action\":\"opened\",\"issue\":{\"number\":8,\"title\":\"Bump deps\",\"body\":\"x\",\"labels\":[],\"user\":{\"login\":\"dependabot[bot]\",\"type\":\"Bot\"}},\"repository\":{\"full_name\":\"acme/app\"},\"sender\":{\"login\":\"dependabot[bot]\",\"type\":\"Bot\"}}";
        check(agent.handle("issues", sign("s3cret", bot.getBytes(StandardCharsets.UTF_8)), bot.getBytes(StandardCharsets.UTF_8)) == 202, "bot issue skipped");
        String labelled = "{\"action\":\"opened\",\"issue\":{\"number\":9,\"title\":\"Crash\",\"body\":\"x\",\"labels\":[{\"name\":\"bug\"}],\"user\":{\"login\":\"alice\",\"type\":\"User\"}},\"repository\":{\"full_name\":\"acme/app\"}}";
        check(agent.handle("issues", sign("s3cret", labelled.getBytes(StandardCharsets.UTF_8)), labelled.getBytes(StandardCharsets.UTF_8)) == 202, "labelled issue skipped");
        String line = new String(Files.readAllBytes(log), StandardCharsets.UTF_8);
        check(line.contains("\"label\":\"bug\"") && line.contains("acme/app") && line.contains("draftReply"), "log has label, repo and draft reply");
        check(line.split("\n").length == 3, "valid event and skips logged");
        check(line.contains("bot author") && line.contains("already labelled"), "skip reasons logged"); Files.deleteIfExists(log);
        if (failed > 0) { System.out.println(failed + " failed"); System.exit(1); }
        System.out.println("All tests passed");
    }
}
