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

        check(mock.triage("Fix a typo in README", "").label.equals("documentation"), "mock labels README typo as documentation");
        check(mock.triage("Add docs for exports", "").label.equals("documentation"), "docs request takes precedence over feature");
        check(mock.triage("Small correction", "There is a typo in the tutorial.").label.equals("documentation"), "mock recognizes documentation clues in body");
        check(mock.triage("App crashes", "The README setup was followed.").label.equals("bug"), "body mentions of README do not override a bug");
        check(mock.triage("Add Docker support", "").label.equals("feature"), "mock does not treat Docker as docs");
        check(mock.triage("README", "").reply.contains("which section"), "mock drafts a documentation-specific reply");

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
        String line = new String(Files.readAllBytes(log), StandardCharsets.UTF_8);
        check(line.contains("\"label\":\"bug\"") && line.contains("acme/app") && line.contains("draftReply"), "log has label, repo and draft reply");
        check(line.split("\n").length == 1, "only the valid event was logged");
        Files.deleteIfExists(log);
        if (failed > 0) { System.out.println(failed + " failed"); System.exit(1); }
        System.out.println("All tests passed");
    }
}
