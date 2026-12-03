# Decisions

These are implementation decisions, not invented user answers.

| ID | Choice | Reason / evidence |
| --- | --- | --- |
| W-01 | Repository-local Claude agents and skills; no Worca dependency | User requested replacing orchestration with a Dayflow workflow. |
| W-02 | Separate worktree, based on main at 312bd11 | Existing weekly UI PR is unmerged; avoid mixing changes. |
| W-03 | Node standard library, no npm packages | Node is already installed on Windows and the Mint VM; keeps setup small. |
| W-04 | Fresh session UUID for each new task; auto-memory disabled | Session history is not a reliable audit; repository records are the source of continuity. User/global instructions still apply. |
| W-05 | Six narrow agents; selected model inherited | Avoid extra model configuration and nested orchestration. |
| W-06 | One critique pass; two targeted repair rounds | Bound latency while surfacing unresolved blockers honestly. |
| W-07 | Feature branch before edits, draft PR before remote CI, no merge | Isolates work; remote CI cannot validate an unpushed commit. |
| W-08 | No hosted CI added by this tooling task | Main has no tracked GitHub workflow; CI skill detects configured checks on future tasks. |

## Critique dispositions

- C1 accepted: verification skill records command/cwd/scope/exit and fingerprints before and after each
  check. Commit gate compares current content and staged/worktree differences; audit-only changes are
  the documented fingerprint exclusion. A hash is evidence freshness, not proof of test quality.
- C2 accepted: CI skill checks repository configuration and remote results for the current PR head;
  inaccessible, missing or delayed expected checks remain unverified, never a pass.
- C3 accepted: every new user instruction and Q/A is appended; revisions and agent reports remain
  immutable; recovery starts from checkpoint and revalidates the working tree.
- C4 accepted: launcher checks workflow entrypoints on the chosen base before branch creation. Guide
  includes same-task recovery and pre-merge testing from the workflow branch.

## Implementation review decisions

- R1 accepted: required automated local checks gate commits; pending manual/device checks may be carried only on a draft PR. Confirmed failures block delivery.
- R2 accepted: CI that requires a ready PR needs a recorded trigger-policy decision; it is never silently reported as passed.
- W-09: fingerprint covers working content independently of staging/committing. Review index-only differences separately. This avoids invalidating tests merely by staging identical files.
