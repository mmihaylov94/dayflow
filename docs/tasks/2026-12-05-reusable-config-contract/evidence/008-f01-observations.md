# F-01 observations: live bounded feature planning/critique run

Roadmap follow-up F-01 (docs/WORKFLOW_PLATFORM_ROADMAP.md, "Step 2 follow-up acceptance") asks for a live feature run of the latest bounded planning/critique workflow. This task is that run. Below are the coordinator's observations from the immutable records (records/, agents/execution.md) and the provisional metrics export. **Owner acceptance of F-01 is pending.** This report does not claim controlled token savings: there is no comparable control run.

## Planning, clarification and critique

- **Draft.** One planner call (D001) returned a complete draft with one material question.
- **Clarification.** One AskUserQuestion batch with one question (Q1). The user chose the recommended option. No other questions were asked; routine choices were recorded as agent decisions (D-03).
- **Unchanged-plan shortcut.** It was used: no finalization pass was dispatched after Q1, because the answer matched the recommendation (D-02).
- **Critique.** One independent critique pass (D002) stayed within its budget (12 of 12 read/search calls). It returned 1 blocker, 3 major, 6 minor and 1 optional finding, and all were accepted with dispositions (D-04).
  - The blocker was real: the draft's merge rules could not enforce the user's "narrow only" answer.
  - No disputed blocker, so no targeted critic continuation.
- **Plan correction.** It went to the same planner (D003, resume) as a delta. The final plan is draft plus delta (plans/002-final.md), not a re-sent full plan.

## Reuse and parallel work

13 dispatches went to 6 logical workers. 6 of those dispatches were resumes; no replacements.

| Worker | Dispatches |
| --- | --- |
| planner | D001, D003 (resume) |
| critic | D002 |
| implementer | D004, D007 (resume), D011 (resume) |
| test writer | D005, D006 (resume), D008 (resume), D012 (resume) |
| reviewer | D009, D013 (resume) |
| docs updater | D010 |

Parallel groups:
- **G4: implementer and test writer.** They had disjoint ownership against the frozen interface, and the test writer was PREPARE ONLY.
- **G8: independent reviewer and read-only docs draft.** Both ran on the frozen snapshot S1.
- **Active subagents:** at most three at once (observed maximum: two).

## Verification

- **Implementation join.** It took two reconciliation rounds before the stable wave:
  - D006 found 13 design gaps, which the coordinator settled in D-05 and the implementer fixed in D007.
  - D008 then reconciled the cases and ran the checks.
- **One check route per snapshot.** The test writer's scratch run was reused as each snapshot's verification check. Its manifest was unchanged before and after the run, and the coordinator re-compared it.
  - S1: 164 pass, 0 fail, 8 note.
  - S2: 170 pass, 0 fail, 8 note.
- **No repeated suites.** No tooling test suite or Android build ran, because no tooling, instruction or app file changed. Required CI runs on the PR head.
- **Repair rounds.** One of the two allowed. Review 001 (2 major, no blocker) was followed by a targeted re-review by the same reviewer (D013), which came back clean. Two optional nits were deferred (D-08).
- **Docs.** The read-only draft was applied verbatim once the wave joined (D-07) and was reviewed inside D013. There was no separate docs pass.
- **Case-file scope.** The test writer's first case file had 310 rows. On the coordinator's proportionality instruction it was consolidated to about 140 rows plus 15 step 5 acceptance tests.

## Coordinator process defects observed

- **Missing evidence file.** A coordinator shell chain failed silently: a `sed` error short-circuited the write of evidence/004 while the next `echo` still printed "ok". The S1 checkpoint therefore referred to a file that did not exist. The independent reviewer caught it (R3), and the file was written late with a recording note.
- **Unquoted heredoc.** Backticks in an unquoted heredoc corrupted one decision line, and it was corrected immediately.
- **Escaped notification text.** Harness-escaped `<`, `>` and `&` in notification text had to be decoded when saving reports. Each saved report says so in a header note.

## Provisional tokens and timing

Source: [metrics/summary.md](../metrics/summary.md), report `f8b626d0-e16a-4fc1-bf0e-a6b76c1b5e65`, generated 2026-12-05T07:30:32.967Z. It is **provisional**.
- **After the cutoff:** writing this file, the verification index, commit, push, PR creation and CI observation. That work is not included.
- **Missing data:** 3 lifecycle-only stop rows have no token data, and 3 unbound event records are excluded.

The token figures below are sums of the observed per-request input, output, cache-read and cache-write fields.

| Role | Requests | Input | Output | Cache read | Cache write | Total |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| coordinator | 82 | 194 | 108,366 | 13,691,373 | 239,475 | 14,039,408 |
| test writer | 63 | 132 | 207,968 | 13,973,006 | 643,206 | 14,824,312 |
| code reviewer | 46 | 94 | 50,875 | 6,184,556 | 419,284 | 6,654,809 |
| implementer | 39 | 82 | 70,267 | 3,493,596 | 380,583 | 3,944,528 |
| planner | 19 | 40 | 36,498 | 821,279 | 158,406 | 1,016,223 |
| plan critic | 5 | 10 | 25,441 | 103,478 | 51,253 | 180,182 |
| docs updater | 3 | 6 | 2,264 | 25,047 | 18,406 | 45,723 |
| unattributed (title/suggestion) | 5 | 4,225 | 217 | 440,603 | 132 | 445,177 |
| **All observed** | 262 | | 501,896 | | | 41,150,362 |

**Coordinator share:**
- About 34% of observed total tokens (14.04M of 41.15M), almost all of it cache reads.
- About 22% of output tokens (108,366 of 501,896).

**Largest worker cost:** the test writer, at about 36% of total. It had four assignments (including the 310-row draft and its rewrite) and cumulative cache reads from a long resumed context.

**Timing:** the observed event span was 4,997,429 ms and API-request time was 4,185,221 ms. These are different measures from task wall time, and per-agent active times overlap in parallel groups, so they are not summed. The span includes the user's clarification wait.

## Assessment for the owner (not acceptance)

The F-01 evidence items are present in this audit:
- actual planner and critic calls;
- reuse;
- critique dispositions;
- independent review;
- verification records;
- partial telemetry, coordinator share and repeated checks.

Owner decision: accept F-01 on this evidence, or ask for more. Points for that decision:
- **Coordinator share:** still about a third of tokens.
- **Test-writer context:** grew large across resumes.
- **Extra pre-verification round:** the join needed a reconciliation round before the stable wave, in addition to the one repair round.
