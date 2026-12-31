# ReviewPilot

ReviewPilot is a self-hosted AI code review agent for GitHub pull requests. It combines deterministic rules with LLM analysis, validates every finding against the actual diff, and measures review quality on a seeded-defect benchmark.

The goal is not to replace GitHub Copilot code review or human reviewers. ReviewPilot is an experiment in making AI review transparent, customizable, and measurable: rules are explicit, findings are traceable, token cost is recorded, and precision/recall are evaluated instead of assumed.

## Demo

[Try a local rules-only review](docs/release-candidate.md#offline-demo) or read the [upgrade notes](docs/release-candidate.md). The screenshot shows the earlier UI. The current UI adds authentication, per-job model consent and review resumption.

![ReviewPilot rules-only demo](docs/assets/reviewpilot-rules-demo.png)

## Status

This release candidate includes the following changes.

- Spring Boot 4.1 / Java 21 backend
- Review job state machine (`PENDING -> RUNNING -> COMPLETED/PARTIAL/FAILED`)
- Unified diff parser with file, hunk, and line-number tracking
- Idempotent local-diff submission by SHA-256 diff hash
- MySQL schema managed by Flyway, H2 for local demos and tests
- Deterministic rule engine with six rules: secret leakage (evidence redacted), large/binary changes, missing tests, swallowed exceptions, TODO residue, and debug output
- Findings persisted with severity, file/line, evidence, and suggestions, sorted by severity in the report
- LLM reviewer (OpenAI-compatible, DeepSeek by default): structured JSON findings, every finding validated against the parsed diff so hallucinated files/lines are dropped, merged with rule findings only for the same line and known defect category
- LLM call log per job: status, model, prompt version, token usage, latency, attempts, dropped findings; no API key means the LLM stage is skipped and rules still run, and model failures retain a PARTIAL rules report
- GitHub webhook endpoint (`POST /api/webhooks/github`): HMAC-SHA256 signature verification, delivery-ID idempotency, PR opened/reopened/synchronize/ready-for-review triggers a review; disabled until `GITHUB_WEBHOOK_SECRET` is set
- PR comment write-back: Markdown report with findings and LLM token usage; dry-run by default (preview stored on the job), posts for real only with `REVIEWPILOT_WRITEBACK_ENABLED=true` and a write-capable `GITHUB_TOKEN`; durable outbox claims a job before sending; uncertain outcomes are reconciled, never blindly retried
- Seeded-defect evaluation: 30 labelled diffs (12 rule defects, 12 logic defects, 6 clean) with rules/LLM/hybrid precision, recall, F1, latency, and token reporting — see [docs/evaluation.md](docs/evaluation.md). Measured 2026-12-29 with DeepSeek `deepseek-flash` (non-thinking, 2048-token cap): rules precision 1.000 / recall 0.500 / F1 0.667; LLM 0.600 / 0.625 / 0.612; hybrid 0.575 / 0.958 / 0.719 (23 of 24 seeded defects found). These are historical review-v1 independent model runs; review-v2 has different redaction, merge and validation, and no new real-model scores have been measured.
- Minimal web page for submitting a diff and inspecting findings
- Actuator health endpoint

## Architecture

```mermaid
flowchart LR
    subgraph Inputs
        UI[Minimal web page]
        API[REST API<br/>local diff / PR URL]
        WH[GitHub webhook<br/>HMAC-SHA256 verified]
    end
    UI --> JOB
    API --> JOB
    WH --> DELIVERY[Durable delivery queue] --> JOB
    JOB[Review job<br/>state machine + idempotency] --> PARSE[Unified diff parser<br/>file / hunk / line tracking]
    PARSE --> RULES[Deterministic rules<br/>6 checks, redacted evidence]
    PARSE --> POLICY[Consent / allowlist and budget] --> LLM[LLM reviewer<br/>structured JSON findings]
    LLM --> VALIDATE[Diff validation<br/>drop hallucinated file/line]
    RULES --> MERGE[Merge + dedupe<br/>same file, line and category]
    VALIDATE --> MERGE
    MERGE --> REPORT[Findings report<br/>severity-sorted]
    REPORT --> DB[(MySQL / H2<br/>Flyway migrations)]
    REPORT --> OUTBOX[Outbox and live PR check] --> COMMENT[PR comment write-back<br/>dry-run by default]
    EVAL[Seeded-defect evaluation<br/>30 labelled diffs] -.-> RULES
    EVAL -.-> LLM
```

Every review follows the same loop: a code change comes in (pasted diff,
PR URL, or webhook), the diff is parsed with exact line numbers,
rules run locally and an authorized model may also review it, LLM findings are
validated against the real diff and merged with rule findings, and the
report is stored and optionally written back to the PR as a comment. The
evaluation harness reuses the same review stages on synthetic labelled diffs. For a paired comparison, capture one authorized model batch and replay it without model calls; see [evaluation](docs/evaluation.md).

## Run locally

Requirements: Java 21 and Maven 3.9+.

```bash
mvn test
REVIEWPILOT_LOCAL_DEMO=true mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

The explicit local demo accepts loopback local diffs only; it cannot use GitHub or a configured model. For authenticated use, set a long random `REVIEWPILOT_ADMIN_TOKEN` and optionally a distinct `REVIEWPILOT_READ_TOKEN` (read-only). Enter the admin token in the local UI, or supply an Authorization bearer header for API calls. GitHub PR access additionally requires an exact comma-separated `REVIEWPILOT_ALLOWED_REPOS` list. Do not expose the application directly to the Internet; put HTTPS and authenticated access in front of it.

Live model calls are disabled by default. To enable them, explicitly set `LLM_ENABLED=true`, a local environment API key, positive daily/task token and attempt budgets, and a repository model allowlist (`REVIEWPILOT_MODEL_REPOS`) for GitHub code. Pasted local diffs are always rules-only unless operators also enable REVIEWPILOT_LOCAL_MODEL_ENABLED=true and the submitting admin explicitly selects “Also send…” or passes "useModel":true per job. Consent is persisted and rechecked at execution; older local jobs remain rules-only. Evaluation model calls need the separate `REVIEWPILOT_EVALUATION_ENABLED=true` switch. Budget reservations conservatively count attempts before sending, including retries; they are not billing statements. Treat model outputs and pattern-based redaction as fallible. Do not submit private code without authorization; rotate any previously disclosed credentials and protect existing backups.

Open <http://127.0.0.1:8080> to paste a unified diff. The API examples below assume a separate authenticated instance. GitHub operations also require repository authorization.

```bash
# For a separately secured HTTPS webhook receiver, configure pull_request
# events at POST /api/webhooks/github with the same secret as
# GITHUB_WEBHOOK_SECRET. Write-back stays dry-run until
# REVIEWPILOT_WRITEBACK_ENABLED=true; automatic comments also require
# REVIEWPILOT_AUTO_WRITEBACK_ENABLED=true.

curl -X POST http://127.0.0.1:8080/api/evaluations/run \
  -H "Authorization: Bearer $REVIEWPILOT_ADMIN_TOKEN" \
  -H 'Content-Type: application/json' -d '{"mode":"RULES"}'

curl -X POST http://127.0.0.1:8080/api/reviews/github-pr \
  -H "Authorization: Bearer $REVIEWPILOT_ADMIN_TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"pullRequestUrl":"https://github.com/owner/repo/pull/123"}'
```

```bash
curl -X POST http://127.0.0.1:8080/api/reviews/local-diff \
  -H "Authorization: Bearer $REVIEWPILOT_ADMIN_TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"sourceRef":"demo","diffText":"diff --git a/A.java b/A.java\n--- a/A.java\n+++ b/A.java\n@@ -1 +1 @@\n-class A {}\n+class A { int x; }\n"}'
```

Poll the returned job:

```bash
curl -H "Authorization: Bearer $REVIEWPILOT_ADMIN_TOKEN" http://127.0.0.1:8080/api/reviews/{jobId}
```

### Queue, write-back, and data lifecycle

A busy model slot defers a durable review; a failed model request produces a PARTIAL rules report, never an automatic comment. To retry the model explicitly, the administrator can call POST /api/reviews/{jobId}/retry-model (same task and budget reservations; disabled or revoked consent is rejected). ReviewPilot rechecks PR head/base and open/non-draft state just before posting; a change during the remote GET-to-POST gap is still possible, so the comment identifies the reviewed SHA. Failed Webhook deliveries back off, become EXHAUSTED after five attempts, and can be requeued by a verified redelivery of the same delivery ID and payload after backoff. Distinct delivery IDs with identical bodies remain duplicates.

Defaults: up to 100 active reviews, 1000 retained full reports, 100000 review identity records, 100 active webhook deliveries and 10000 webhook identity records. Configure the corresponding REVIEWPILOT_LIMITS_ACTIVE, REVIEWPILOT_LIMITS_STORED, REVIEWPILOT_LIMITS_IDENTITY_ROWS, REVIEWPILOT_LIMITS_WEBHOOK_ACTIVE, and REVIEWPILOT_LIMITS_WEBHOOK_ROWS environment values. At capacity new requests are rejected (HTTP 429); a full identity ledger requires planned operator maintenance, not silent deletion. Each diff is bounded to 20,000 lines and 1,000 files, and a stored rule report to 500 findings with explicit omitted-count reporting.

An authorized administrator may explicitly archive a settled review using POST /api/reviews/{jobId}/archive. This removes its stored diff, finding and file details irreversibly from the active database but retains identity, statuses and accounting logs to prevent duplicate reviews or comments. Back up and review your retention policy before calling it; there is no automatic deletion. Archive is refused for running or uncertain/queued/sending write-back. Review list responses are lightweight projections without evidence or diff content; use the per-job detail endpoint to read a report.

Use an isolated fresh database for anonymous loopback demos, never behind a public proxy. Do not run legacy and upgraded instances concurrently against the same database; protect/rotate old credentials and separately secure backups, database logs and provider data. Pattern redaction is not a substitute for authorization.

## Run with Docker Compose

Supply random DB_PASSWORD and MYSQL_ROOT_PASSWORD values plus a long random REVIEWPILOT_ADMIN_TOKEN before starting Compose.

```bash
python3 scripts/fetch-mysql-patches.py
docker compose up --build
```

The application uses digest-pinned Maven and Eclipse Temurin 21 Jammy images. MySQL is built from the pinned official base; exact Oracle RPMs must pass SHA-256 and trusted vendor signature checks or the build stops. These fix the reviewed SQLite/shadow package versions only; perform an updated image vulnerability scan before public deployment. The binaries are not included in Git. The final database image runs as mysql (UID 999) and includes the server, classic client and vendor entrypoint. It omits MySQL Shell and the root-only privilege switch. Use a new named volume or verify ownership on an isolated restored copy before upgrading. MySQL is isolated on an internal network and persisted in a named volume. The application binds to loopback, not all host interfaces. Back up the volume before upgrades. The container defaults to offline model review and dry-run write-back.

## License

MIT
