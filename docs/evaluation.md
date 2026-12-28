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
  on a line already covered by a rule is dropped).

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

## Results

Measured on the seeded set above. LLM and hybrid rows are filled in only
after a real run with a configured model; they are never estimated.

| Mode | TP | FP | FN | Precision | Recall | F1 | Tokens |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| RULES | 12 | 0 | 12 | 1.000 | 0.500 | 0.667 | — |
| LLM | — | — | — | — | — | — | pending real run |
| HYBRID | — | — | — | — | — | — | pending real run |

The rules-only result is expected by construction: rules catch all 12
deterministic defects with no false positives on the clean cases, and none
of the 12 logic defects. The interesting question the LLM/hybrid runs
answer is how much of the logic half the model recovers, and at what
precision and token cost.

## Limitations

- 30 synthetic cases are a smoke benchmark, not a production estimate.
- Cases are small, single-defect diffs; real PRs are larger and noisier.
- Labels were written by the project author, so rule cases align with the
  implemented rules by design.
