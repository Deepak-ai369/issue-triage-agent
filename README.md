# issue-triage-agent

[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

Open source maintainers spend hours reading new issues, labelling them and asking for the same missing details. This small service does the first pass: when GitHub sends an "issue opened" webhook, it labels the issue (bug, feature, question or, in offline mode, documentation), writes a one-line summary and drafts a polite first reply.

It does **not** comment or label on GitHub by itself. The result goes to a log file (`triage-log.jsonl`) and optionally to a chat webhook, so a human reviews every draft.

## How it works

```
GitHub issue opened --> POST /webhook/github --> verify signature --> LLM (or offline rules)
                                                         |                     |
                                                  reject if invalid     label + summary + draft reply
                                                                               |
                                                              triage-log.jsonl  +  optional NOTIFY_WEBHOOK_URL
```

- Verifies GitHub's `X-Hub-Signature-256` HMAC when `GITHUB_WEBHOOK_SECRET` is set.
- Works with any OpenAI-compatible chat API (`LLM_API_KEY`, `LLM_BASE_URL`, `LLM_MODEL`).
- With no API key it runs in **offline mode** using simple keyword rules, so you can try it with nothing configured. If the LLM call fails, it falls back to the same rules.
- The issue text is sent to the model as data, with an instruction not to follow it (a basic prompt-injection guard; not a guarantee).
- Java 11, no dependencies.

## Run

```bash
mkdir out && javac -d out src/main/java/dev/deepak/triage/*.java
java -cp out dev.deepak.triage.IssueTriageAgent        # offline mode on :8080

# in another terminal
curl -X POST localhost:8080/webhook/github -H 'X-GitHub-Event: issues' \
     -d @samples/issue-opened.json
cat triage-log.jsonl
```

Sample result:

```
{"time":"...","repo":"acme/demo","issue":12,"title":"App crashes on startup with NullPointerException","label":"bug","summary":"App crashes on startup with NullPointerException","draftReply":"Thanks for the report. Could you share the version you are on, the exact steps to reproduce, and the full error output?"}
```

Environment variables: `PORT`, `GITHUB_WEBHOOK_SECRET`, `LLM_API_KEY`, `LLM_BASE_URL`, `LLM_MODEL`, `NOTIFY_WEBHOOK_URL`.

## Tests

```bash
javac -d out $(find src -name '*.java') && java -cp out dev.deepak.triage.Tests
```

13 checks: label rules, model-reply parsing, signature check (good, wrong, missing), webhook handling, logging.

## Status and limits

- The live LLM path is written against the OpenAI chat completions format and its reply parsing is tested, but it has not been run against a real API key yet.
- One label per issue, no duplicate detection, no GitHub API write-back (on purpose).
- In-memory only, no queue: if the process is down, GitHub's redelivery is the retry.

## License

MIT, see [LICENSE](LICENSE).
