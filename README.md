# ReviewPilot

ReviewPilot is a self-hosted AI code review agent for GitHub pull requests. It combines deterministic rules with LLM analysis, validates every finding against the actual diff, and measures review quality on a seeded-defect benchmark.

The goal is not to replace GitHub Copilot code review or human reviewers. ReviewPilot is an experiment in making AI review transparent, customizable, and measurable: rules are explicit, findings are traceable, token cost is recorded, and precision/recall are evaluated instead of assumed.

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
- Seeded-defect evaluation: 30 labelled diffs (12 rule defects, 12 logic defects, 6 clean) with rules/LLM/hybrid precision, recall, F1, latency, and token reporting — see [docs/evaluation.md](docs/evaluation.md). Rules-only baseline: precision 1.000, recall 0.500, F1 0.667
- Minimal web page for submitting a diff and inspecting findings
- Actuator health endpoint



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

## Roadmap

1. Run the LLM and hybrid evaluation modes with a real model and record the measured precision/recall and token cost.
2. Publish: screenshots/demo, architecture diagram, and resume bullets backed by the measured numbers.

## License

MIT
