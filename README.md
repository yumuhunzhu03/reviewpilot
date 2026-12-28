# ReviewPilot

ReviewPilot is a self-hosted AI code review agent for GitHub pull requests. It combines deterministic rules with LLM analysis, validates every finding against the actual diff, and measures review quality on a seeded-defect benchmark.

The goal is not to replace GitHub Copilot code review or human reviewers. ReviewPilot is an experiment in making AI review transparent, customizable, and measurable: rules are explicit, findings are traceable, token cost is recorded, and precision/recall are evaluated instead of assumed.

## Status

Day 1 foundation, the Day 2 deterministic rule engine, the Day 3 LLM reviewer, and Day 4 GitHub PR ingestion are in place:

- Spring Boot 3.3 / Java 21 backend skeleton
- Review job state machine (`PENDING -> RUNNING -> COMPLETED/FAILED`)
- Unified diff parser with file, hunk, and line-number tracking
- Idempotent local-diff submission by SHA-256 diff hash
- MySQL schema managed by Flyway, H2 for local demos and tests
- Deterministic rule engine with six rules: secret leakage (evidence redacted), large/binary changes, missing tests, swallowed exceptions, TODO residue, and debug output
- Findings persisted with severity, file/line, evidence, and suggestions, sorted by severity in the report
- LLM reviewer (OpenAI-compatible, DeepSeek by default): structured JSON findings, every finding validated against the parsed diff so hallucinated files/lines are dropped, merged with rule findings without duplicating a line
- LLM call log per job: status, model, prompt version, token usage, latency, attempts, dropped findings; no API key means the LLM stage is skipped and rules still run, and LLM failures degrade to rules-only instead of failing the job
- Minimal web page for submitting a diff and inspecting findings
- Actuator health endpoint

Next milestones are webhook write-back and the seeded-defect evaluation benchmark.

## Run locally

Requirements: Java 21 and Maven 3.9+.

```bash
mvn test
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

To enable the LLM reviewer, set `LLM_API_KEY` in your environment before starting (never commit it). Without a key, only the deterministic rules run.

Then open <http://localhost:8080> and paste a unified diff, or call the API:

```bash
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

1. GitHub integration: PR diff ingestion, HMAC-verified webhooks, idempotent jobs, dry-run and comment write-back.
2. Evaluation: 30 seeded-defect diffs, rules-only vs LLM-only vs hybrid precision/recall and cost comparison.

## License

MIT
