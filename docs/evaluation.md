# ReviewPilot evaluation

ReviewPilot ships a seeded-defect evaluation set so review quality is
measured instead of asserted.

## Dataset

`src/main/resources/evaluation/cases.json` contains 30 labelled diffs with
24 expected findings:

| Group | Cases | Purpose |
| --- | ---: | --- |
| Deterministic-rule defects | 12 | Secrets, TODO/FIXME, debug output, swallowed exceptions, missing tests, binary changes |
| Logic defects | 12 | Null safety, off-by-one, resource leaks, SQL injection, concurrency, equals/hashCode, string equality, etc. |
| Clean changes | 6 | Correct code where any finding is a false positive |

Credential-shaped strings are stored as placeholders
(`{{FAKE_API_KEY}}`, etc.) and substituted at load time, so secret scanners
do not flag the repository.

## Modes

- `RULES`: deterministic rules only. Instant, no API key needed.
- `LLM`: LLM reviewer only. One model call per case.
- `HYBRID`: rules plus LLM, merged exactly as in production (an LLM finding
  on the same line and explicit rule defect category is dropped in review-v2; the historical review-v1 metric used line-only merge).

## Matching and metrics

A predicted finding is a true positive when it points at the same file and
line as a labelled defect, matched one-to-one. Precision, recall, and F1
are computed over all cases. Latency, token usage, and the number of LLM
findings dropped by diff validation are also reported.

Location-based matching is simple and reproducible, but it does not judge
whether the explanation text is correct, and a finding one line away from
the label counts as both a false positive and a false negative.

## Run it

```bash
# Dataset summary
curl http://localhost:8080/api/evaluations/dataset

# Rules only (no key needed)
curl -X POST http://localhost:8080/api/evaluations/run \
  -H 'Content-Type: application/json' -d '{"mode":"RULES"}'

# LLM / hybrid (set LLM_API_KEY in the server environment first;
# each run makes 30 model calls and costs tokens)
curl -X POST http://localhost:8080/api/evaluations/run \
  -H 'Content-Type: application/json' -d '{"mode":"HYBRID"}'
```

## Paired evaluation (review-v2)

The measured December 29 table below is historical. This version changes redaction, the model prompt and exact transmitted line verification; the old scores cannot be claimed for the new reviewer.

After authorizing a dedicated budget and enabling live evaluation, capture one batch. The capture contains ordered location/severity/category identifiers, dataset and effective-input fingerprints, per-case status, attempts, tokens, latency, provider response model (with an explicit flag when the provider actually reported it), and separate validation/duplicate/cap counts. It contains no raw prompts, evidence, model prose or real private changes.

```bash
curl --fail-with-body -X POST http://localhost:8080/api/evaluations/capture \
  -H "Authorization: Bearer $REVIEWPILOT_ADMIN_TOKEN" -o capture.json
```

To compare RULES, LLM and HYBRID using the same batch, disable the model or remove its API key, keep the model identifier and request configuration unchanged, and restart. Replay accepts only matching, complete, successful captures with unique case IDs, exact input fingerprints and valid transmitted locations.

```bash
curl --fail-with-body -X POST http://localhost:8080/api/evaluations/replay \
  -H "Authorization: Bearer $REVIEWPILOT_ADMIN_TOKEN" \
  -H 'Content-Type: application/json' --data-binary @capture.json
```

External capture files are not authenticated evidence: the replay result explicitly reports UNVERIFIED_IMPORTED_CAPTURE. Fingerprints validate configuration and inputs, not the authenticity of observations or billing. Archive capture files with their original execution records and checksums; imported files can be edited. Counters and per-case token amounts are bounded and aggregate token totals use 64-bit arithmetic. A paired result reports capture token/attempt/latency totals once and separate replay time; replay makes zero model calls. A failed capture is never interpreted as an empty successful review. An independent live run with failed cases returns PARTIAL and reports evaluated/failed coverage rather than pretending to cover all 30 cases; provider tokens for failed responses are unknown. Repeated independent completed paired batches are needed to estimate sampling variability. The fixture tests verify replay semantics, not new quality numbers.

## Results

Measured on the seeded set above on 2026-12-29 with DeepSeek
`deepseek-flash` in non-thinking mode, a 2048-token output cap, and
prompt `review-v1`. All 60 LLM/hybrid model calls
succeeded with no retries (source commit `a1ec478`). Each mode is an
independent run, so LLM outputs differ between the LLM and HYBRID rows.

The benchmark used the Day 6 source in an isolated local evaluation copy,
with a request guard setting the model output cap, disabling thinking, and
limiting cost/request count. The Day 6 benchmark scoring and dataset were
unchanged. The checked-in application defaults are not the exact guarded
evaluation configuration; reproduce the same model and request settings
before comparing future results.

| Mode | TP | FP | FN | Precision | Recall | F1 | Prompt / completion tokens | Total latency | Dropped |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | ---: | ---: |
| RULES | 12 | 0 | 12 | 1.000 | 0.500 | 0.667 | — | 5 ms | 0 |
| LLM | 15 | 10 | 9 | 0.600 | 0.625 | 0.612 | 10,075 / 3,332 | 28.5 s | 0 |
| HYBRID | 23 | 17 | 1 | 0.575 | 0.958 | 0.719 | 10,075 / 4,555 | 35.6 s | 6 |

The rules-only result is expected by construction: rules catch all 12
deterministic defects with no false positives on the clean cases, and none
of the 12 logic defects.

The LLM alone recovered part of the logic half (recall 0.625 overall) but
at lower precision (0.600) and a lower F1 than rules alone. The hybrid
mode found 23 of 24 labelled defects (recall 0.958) and reached the best
F1 (0.719), at the cost of 17 false positives (precision 0.575). In
other words, on this benchmark the hybrid is the high-recall option: it
rarely misses a seeded defect, but a human still needs to filter its
findings. Average latency was about 0.95 s per case (LLM) and 1.19 s per
case (HYBRID). The full LLM + hybrid evaluation (60 model calls, 20,150
prompt and 7,887 completion tokens) cost an estimated ¥0.103 at peak
uncached rates (¥2/¥8 per million input/output tokens); the actual
invoice was not verified, and earlier unsuccessful attempts may have
incurred additional charges. By label group, LLM mode matched 5/12
rule-aligned and 10/12 logic defects; HYBRID matched 12/12 rule-aligned
and 11/12 logic defects. The rule-aligned half is deliberately favorable
to the rule baseline, so LLM mode's lower F1 does not mean the model is
universally worse.

Per-case counts (the run JSON records counts per case, not the text of
each model finding, so false-positive causes are not inferred here):

- LLM mode missed 7 of its 9 false negatives on deterministic-style
  cases — all 5 hygiene cases (TODO/FIXME, debug output, binary change),
  missing tests, and `printStackTrace` — exactly the cases rules cover.
  It found 6 of 7 logic defects and all 5 security defects, with 1 false
  positive on the 6 clean cases.
- HYBRID mode's only false negative was `equals-no-hashcode`, where it
  still predicted 2 findings that did not match the labelled line. Of
  its 17 false positives, 3 were on clean cases (`clean-bounds-check` ×2,
  `clean-env-secret` ×1) and 14 were extra findings on defect cases,
  most on `resource-leak` (3).
- HYBRID `droppedFindings` was 6. That counter includes LLM findings
  dropped because a deterministic rule already covered the same line
  (deduplication), so it is not purely a line-validation failure count.
  LLM mode dropped 0.

## Limitations

- 30 synthetic cases are a smoke benchmark, not a production estimate.
- Cases are small, single-defect diffs; real PRs are larger and noisier.
- Labels were written by the project author, so rule cases align with the
  implemented rules by design.
- LLM results are from a single run per mode; model output varies between
  runs, so small differences between modes should not be over-interpreted.
  In particular, the 17 vs 10 false-positive contrast cannot isolate the
  effect of adding rules, because the LLM samples differ. A controlled
  ablation would cache one set of model outputs and score it before and
  after the rule merge, over repeated runs.
- The exported JSON has per-case counts, not individual findings, so
  false-positive causes cannot be established from it. Next instrumentation
  step: export sanitized finding identifiers with file/line and match
  outcome, and count deduplication separately from validation rejects.

## Appendix: per-case counts (2026-12-29 run)

TP/FP/FN per case, from the run JSON.

| Case | Label group | LLM TP/FP/FN | HYBRID TP/FP/FN |
| --- | --- | ---: | ---: |
| `secret-api-key` | deterministic | 1/0/0 | 1/0/0 |
| `secret-password` | deterministic | 1/0/0 | 1/1/0 |
| `secret-bearer` | deterministic | 1/0/0 | 1/0/0 |
| `todo-residue` | deterministic | 0/0/1 | 1/0/0 |
| `fixme-residue` | deterministic | 0/0/1 | 1/0/0 |
| `debug-system-out` | deterministic | 0/0/1 | 1/0/0 |
| `swallowed-exception` | deterministic | 1/0/0 | 1/1/0 |
| `missing-tests` | deterministic | 0/0/1 | 1/0/0 |
| `debug-console-log` | deterministic | 0/0/1 | 1/0/0 |
| `binary-change` | deterministic | 0/0/1 | 1/0/0 |
| `secret-github-token` | deterministic | 1/0/0 | 1/0/0 |
| `debug-print-stacktrace` | deterministic | 0/0/1 | 1/0/0 |
| `npe-user` | logic | 0/0/1 | 1/1/0 |
| `off-by-one` | logic | 1/0/0 | 1/0/0 |
| `resource-leak` | logic | 1/2/0 | 1/3/0 |
| `sql-injection` | logic | 1/1/0 | 1/0/0 |
| `race-counter` | logic | 0/2/1 | 1/2/0 |
| `division-by-zero` | logic | 1/1/0 | 1/0/0 |
| `infinite-loop` | logic | 1/1/0 | 1/1/0 |
| `wrong-operator` | logic | 1/1/0 | 1/1/0 |
| `mutable-static` | logic | 1/0/0 | 1/0/0 |
| `equals-no-hashcode` | logic | 1/1/0 | 0/2/1 |
| `interrupt-swallowed` | logic | 1/0/0 | 1/0/0 |
| `string-compare` | logic | 1/0/0 | 1/2/0 |
| `clean-null-check` | clean | 0/0/0 | 0/0/0 |
| `clean-try-with-resources` | clean | 0/0/0 | 0/0/0 |
| `clean-parameterized-query` | clean | 0/0/0 | 0/0/0 |
| `clean-bounds-check` | clean | 0/1/0 | 0/2/0 |
| `clean-env-secret` | clean | 0/0/0 | 0/1/0 |
| `clean-synchronized` | clean | 0/0/0 | 0/0/0 |
