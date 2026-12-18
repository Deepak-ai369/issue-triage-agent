package dev.deepak.triage;

/** Result of triaging one issue. */
final class Triage {
    final String label;   // bug, feature, question, documentation (offline only)
    final String summary;
    final String reply;   // drafted first reply, never posted automatically

    Triage(String label, String summary, String reply) {
        this.label = label; this.summary = summary; this.reply = reply;
    }
}
