# Does adding the rules improve this review?

**Protocol only. No paired results have been measured.** The [published benchmark](evaluation.md#results) ran LLM and HYBRID separately. HYBRID reported 17 false positives and LLM reported 10, but the two runs saw different model responses. Subtracting the rows cannot tell us what the rules changed.

## 1. Freeze the inputs

Use the 30 synthetic cases and 24 labels in [cases.json](../src/main/resources/evaluation/cases.json). Record the Git commit (including the parser, rules and scorer), dataset version and checksum. On the reference revision, dataset v1's SHA-256 is `e84a33d769154e5dd899be33a3e9e48f2938b26c84e57be96af63c6d500d3657`. To check a checkout, run `git rev-parse HEAD` and `shasum -a 256 src/main/resources/evaluation/cases.json` from the repository root.

Record the prompt version, requested and returned model, credential-free provider origin, thinking mode, sampling settings, diff and output caps, timeout, retry policy and request/spend ceilings. A changed prompt, model or dataset starts a new batch. Rule-aligned, logic and clean cases must stay in the same groups across arms.

## 2. Capture once, score twice

A future real capture requires a separately approved budget. Request one usable response per case, not one per arm. Count **every** attempt (including retries) against the limits; stop if the remaining allowance cannot cover the next request. Run the diff validator before making a sanitized cache:

| Record | Keep |
| --- | --- |
| Batch | Batch ID, source/dataset fingerprints, model and request settings |
| Case | Case ID, hash of the effective diff sent to the reviewer, status, attempt count, input/output tokens and capture latency |
| Model output | An ordered list of accepted findings: case-scoped ID, repository-relative file, new-file line and severity; separate count of validator rejections |

Only cache the fields needed for scoring; do not export raw responses, prompts, diff text, evidence strings, credentials or private PRs. Keep accepted duplicates distinct by ID. An explicitly successful empty output is valid; missing, failed, repeated or mismatched case records invalidate a complete 30-case comparison. The existing evaluation JSON has case-level counts, not finding locations, so it cannot rebuild this cache.

Then disconnect model access and score these arms on the **same** cases and capture:

| Arm | Findings to score |
| --- | --- |
| RULES | Deterministic rule findings only. |
| LLM | The validated model list from the cache, unchanged. |
| HYBRID | All rule findings, followed by the same cached model findings **except** those whose file and non-null new-file line already appeared in the rules. This is not a blanket deduplication of model findings. |

Use the one-to-one, exact file/line matcher in [EvaluationRunner](../src/main/java/com/yumu/reviewpilot/evaluation/EvaluationRunner.java), including null-to-null for file-level labels. An extra prediction at an already matched location counts as a false positive. A prediction one line away counts as a false positive and leaves the label unmatched.

## 3. Report and check the result

- Show per-case TP/FP/FN, then pool counts to compute precision, recall and F1. Break out the three case groups; list which labelled misses were recovered and where extra findings appeared. Report validator rejects and rule/model overlaps removed as **separate** counters.
- Charge tokens and model latency to capture **once**. Report replay time separately; an offline replay must make zero model calls. A matched pair isolates the merge for this sample, not variability across model runs; repeat with fresh, identified batches before generalizing.
- Before publishing any paired numbers, test with synthetic fixtures: valid empty output vs. missing case; the same line in both arms; two model findings on one labelled line; wrong-line and file-level findings. Replay twice with no credentials or network and require identical counts and zero model calls. Publish the batch fingerprint, case coverage and paired counts together.

The current live evaluation endpoint samples the model separately for each LLM/HYBRID request. It is **not** the offline replay described above.
