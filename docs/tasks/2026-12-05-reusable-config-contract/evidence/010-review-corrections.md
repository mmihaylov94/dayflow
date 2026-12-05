# PR #15 review corrections and F-01 addendum

Recorded: 2026-12-05T07:53:23.308Z. Direct Codex follow-up to [prompt 002](../prompts/002.md).

## Contract corrections

- Preserve the existing all-applicable-check readiness gate, including checks found in applicable workflows and external PR-rollup results. Neither project declaration nor GitHub-required status defines the entire set.
- A passing required-but-undeclared check satisfies its gate and emits a drift warning. A missing/unsuccessful one blocks. Declared-but-not-required checks still must pass. Q-01, Q-03 and Q-04 now agree; new cases cover applicable undeclared checks and justified/unjustified skipped or neutral results.
- Include the launcher's case-insensitive HEAD refusal in shared rules, conflicts, mapping and X-04.
- D-08's two deferred nits N1/N2 are resolved by this follow-up. No runtime, schema, examples or permissions change.

## Corrections to the historical F-01 observations

The original [008 observations](008-f01-observations.md), agent reports, plans, records and metrics are preserved unchanged. This addendum supersedes two statements in that historical summary:

1. **Seven resumes, not six.** Records 000001–000033 contain 13 dispatches: six new calls and seven resumes across six workers. Planner: one resume; implementer: two; test writer: three; reviewer: one. There were no replacements or unfinished calls. Peak concurrent recorded calls was two.
2. **The unchanged-plan shortcut was premature.** D-02 treated the draft as final because Q1 matched the recommendation. That was insufficient: the draft still contained a clarification-dependent profile placeholder and did not define the narrowing combine rules. The critic identified the real blocker in D002 and the same planner corrected the plan in D003. This is a recovered process defect, not evidence that the shortcut was correctly applied. Use the existing shortcut only after verifying that the draft is complete and incorporates the actual answer; matching the recommendation alone is not sufficient.

## Acceptance and measurement limits

Codex recommends accepting F-01 as evidence of a live feature run with bounded independent critique/review, worker reuse, parallel work and recorded verification. **Owner acceptance remains pending.** No new demonstration run is needed for this correction; no efficiency gain is claimed.

The original provisional Claude metrics remain unchanged: 262 observed requests, 41,150,362 total tokens including cache fields; coordinator about 34% and test writer about 36%. The initial 310-case validation draft and rewrite are an optimization follow-up, not a new task implemented here. This direct Codex correction is outside that capture; no Claude worker calls, runtime profiles or token totals are fabricated for it.

Active configuration filename remains a step 4 decision. The contract is still design only; real readiness/rendering behavior awaits the step 5 implementation tests. Final correction-head CI/readiness and publication are reported in [PR #15](https://github.com/mmihaylov94/dayflow/pull/15).
