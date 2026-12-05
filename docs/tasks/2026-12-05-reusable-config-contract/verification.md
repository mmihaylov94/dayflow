# Verification index

| Snapshot | Fingerprint | Evidence | Result |
| --- | --- | --- | --- |
| S1 (writers joined) | 8e2c28ed…c61e | [004](evidence/004-verification-snapshot.md), [003 run](evidence/003-scratch-run-002.txt), [manifest](evidence/002-content.json) | Scratch validation 164 pass / 0 fail / 8 note; superseded by repair round 1 |
| S2 (after repair round 1 and docs patch) | 0e326358…0a68 | [007](evidence/007-verification-snapshot-s2.md), [006 run](evidence/006-scratch-run-003.txt), [manifest](evidence/005-content-s2.json) | Scratch validation 170 pass / 0 fail / 8 note; coordinator AC4/AC7/AC9 checks pass; review 002 clean |
| S3 (PR review corrections) | 6bfe1433…ffb2 | [011 verification](evidence/011-correction-verification.md), [010 corrections](evidence/010-review-corrections.md) | Independent schema/examples and nine invalid mutations pass; audit/link/diff checks pass; design rules reviewed against current workflow |

Step 2 closeout import: [001](evidence/001-step2-closeout-import.md). F-01 observations: [008 historical report](evidence/008-f01-observations.md), superseded in the identified points by [010 correction addendum](evidence/010-review-corrections.md).

Not run, with reason: workflow tooling node tests/validator and the Android build. No tooling, instruction, settings or app file changed (AC9). The three required CI checks run on the PR head and are observed in delivery. No device/manual acceptance applies (no UI change).

Limitations: the scratch check script is ignored and not committed (plan decision against a partial loader); the run used Node v26.13.1, not CI's Node 22; shell rendering, merge/override behaviour and readiness logic are documented design, verified only for wording, pending step 5 acceptance tests AT-01..AT-15.
