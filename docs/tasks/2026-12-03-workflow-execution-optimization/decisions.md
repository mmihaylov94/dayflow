# Decisions

2026-12-03 - User direction: implement the three selected optimizations and retain the full audit.

- Agent choice: use the existing workflow checkout/branch, clean at the recorded base. This is an
  ordinary implementation request, not a full workflow publication invocation.
- Agent choice: change coordination instructions, not introduce a scheduler, dependency or central
  service. Keep role profiles and independent critique/review.
- Agent choice: cap active subagents at three and implementers at two. Parallelize test preparation
  after agreed interfaces, then checks/review/read-only doc drafting on frozen files. Apply docs later
  because they affect the existing all-content fingerprint.
- Agent choice: keep exact handoffs as prompt/result pairs; add one append-only execution ledger for
  IDs, resume/replacement, ownership, parallel groups and outcomes. Only the coordinator edits it.
- Source-based choice: current Claude resumes via SendMessage, so Agent invocations do not count all
  assignments. Keep automatic capture unchanged and explain lifecycle/telemetry coverage.
- Agent choice: require the protocol file before startup mutates the selected branch. Cover refusal
  with a temporary-repository test; avoid tests that merely assert prose wording.

2026-12-03 - Verification conclusion: 63 existing/new checks pass at unchanged content. Retain the
current metrics schema and hook configuration: coordinator dispatch history covers resumed messages,
while automatic observations keep their original coverage semantics. Do not present this instruction
update as a live Claude acceptance test or a measured performance improvement.

2026-12-03T19:14:37.422702+00:00 - User publication authorization in prompts/002.md supersedes the initial local-only delivery scope. Commit and push this change on the existing branch and update PR #5; do not merge.
