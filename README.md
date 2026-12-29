# ReviewPilot

[![CI](https://github.com/yumuhunzhu03/reviewpilot/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/yumuhunzhu03/reviewpilot/actions/workflows/ci.yml)

ReviewPilot is a self-hosted AI code review agent for GitHub pull requests. It combines deterministic rules with LLM analysis, validates every finding against the actual diff, and measures review quality on a seeded-defect benchmark.

The goal is not to replace GitHub Copilot code review or human reviewers. ReviewPilot is an experiment in making AI review transparent, customizable, and measurable: rules are explicit, findings are traceable, token cost is recorded, and precision/recall are evaluated instead of assumed.

## Demo

Rules-only review of a pasted diff (no API key configured, so the LLM
stage is skipped and the deterministic rules still run):

![ReviewPilot rules-only demo](docs/assets/reviewpilot-rules-demo.png)

## Status

Day 1 foundation, the Day 2 deterministic rule engine, the Day 3 LLM reviewer, Day 4 GitHub PR ingestion, Day 5 webhook + write-back, and the Day 6 evaluation set are in place:

- Spring Boot 3.3 / Java 21 backend skeleton
- Review job state machine (`PENDING -> RUNNING -> COMPLETED/FAILED`)
- Unified diff parser with file, hunk, and line-number tracking
- Idempotent local-diff submission by SHA-256 diff hash
- MySQL schema managed by Flyway, H2 for local demos and tests
- Deterministic rule engine with six rules: secret leakage (evidence redacted), large/binary changes, missing tests, swallowed exceptions, TODO residue, and debug output
- Findings persisted with severity, file/line, evidence, and suggestions, sorted by severity in the report
- LLM reviewer (OpenAI-compatible, DeepSeek by default): structured JSON findings, every finding validated against the parsed diff so hallucinated files/lines are dropped, merged with rule findings without duplicating a line
- LLM call log per job: status, model, prompt version, token usage, latency, attempts, dropped findings; no API key means the LLM stage is skipped and rules still run, and LLM failures degrade to rules-only instead of failing the job
- GitHub webhook endpoint (`POST /api/webhooks/github`): HMAC-SHA256 signature verification, delivery-ID idempotency, PR opened/reopened/synchronize/ready-for-review triggers a review; disabled until `GITHUB_WEBHOOK_SECRET` is set
- PR comment write-back: Markdown report with findings and LLM token usage; dry-run by default (preview stored on the job), posts for real only with `REVIEWPILOT_WRITEBACK_ENABLED=true` and a write-capable `GITHUB_TOKEN`; a job never posts twice
- Seeded-defect evaluation: 30 labelled diffs (12 rule defects, 12 logic defects, 6 clean) with rules/LLM/hybrid precision, recall, F1, latency, and token reporting — see [docs/evaluation.md](docs/evaluation.md). Measured 2026-12-29 with DeepSeek `deepseek-flash` (non-thinking, 2048-token cap): rules precision 1.000 / recall 0.500 / F1 0.667; LLM 0.600 / 0.625 / 0.612; hybrid 0.575 / 0.958 / 0.719 (23 of 24 seeded defects found). LLM and HYBRID used different model samples; the [paired comparison protocol](docs/paired-evaluation.md) explains how to isolate the effect of adding rules.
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
    WH --> JOB
    JOB[Review job<br/>state machine + idempotency] --> PARSE[Unified diff parser<br/>file / hunk / line tracking]
    PARSE --> RULES[Deterministic rules<br/>6 checks, redacted evidence]
    PARSE --> LLM[LLM reviewer<br/>structured JSON findings]
    LLM --> VALIDATE[Diff validation<br/>drop hallucinated file/line]
    RULES --> MERGE[Merge + dedupe<br/>by file and line]
    VALIDATE --> MERGE
    MERGE --> REPORT[Findings report<br/>severity-sorted]
    REPORT --> DB[(MySQL / H2<br/>Flyway migrations)]
    REPORT --> COMMENT[PR comment write-back<br/>dry-run by default]
    EVAL[Seeded-defect evaluation<br/>30 labelled diffs] -.-> RULES
    EVAL -.-> LLM
```

Every review follows the same loop: a code change comes in (pasted diff,
PR URL, or webhook), the diff is parsed with exact line numbers,
deterministic rules and the LLM review it independently, LLM findings are
validated against the real diff and merged with rule findings, and the
report is stored and optionally written back to the PR as a comment. The
evaluation harness reuses the same stages on labelled diffs to measure
precision and recall. Rules need no network; live LLM or hybrid runs call the configured model.

## Run locally

Requirements: Java 21 and Maven 3.9+.

```bash
mvn test
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

To enable the LLM reviewer, set `LLM_API_KEY` in your environment before starting (never commit it). Without a key, only the deterministic rules run.

Then open <http://localhost:8080> and paste a unified diff, or call the API:

```bash
# Webhook: point a GitHub repository webhook (pull_request events) at
# POST http://localhost:8080/api/webhooks/github with the same secret as
# GITHUB_WEBHOOK_SECRET. Write-back stays dry-run until
# REVIEWPILOT_WRITEBACK_ENABLED=true.

curl -X POST http://localhost:8080/api/evaluations/run \
  -H 'Content-Type: application/json' -d '{"mode":"RULES"}'

curl -X POST http://localhost:8080/api/reviews/github-pr \
  -H 'Content-Type: application/json' \
  -d '{"pullRequestUrl":"https://github.com/owner/repo/pull/123"}'
```

```bash
curl -X POST http://localhost:8080/api/reviews/local-diff \
  -H 'Content-Type: application/json' \
  -d '{"sourceRef":"demo","diffText":"diff --git a/A.java b/A.java\n--- a/A.java\n+++ b/A.java\n@@ -1 +1 @@\n-class A {}\n+class A { int x; }\n"}'
```

Poll the returned job:

```bash
curl http://localhost:8080/api/reviews/{jobId}
```

## Run with Docker Compose

```bash
docker compose up --build
```

This starts MySQL and the application on <http://localhost:8080>.

## License

MIT
