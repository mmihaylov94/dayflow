---
name: dayflow-commit
description: Verify task evidence, stage only reviewed Dayflow changes, commit on a new feature branch, push it and open a draft PR to main when the task authorizes delivery.
---

# Verified feature delivery

This skill is available to the task coordinator; it does not itself grant publication authority.
Read the recorded task scope and delivery instructions. An explicit full dayflow-task workflow
authorizes its feature commit/push/PR. A standalone commit request authorizes only a local commit
unless push/PR was also requested. Respect plan-only, local-only and wait-for-review instructions.

1. Inspect git status --short -uall, git diff, git diff --staged, recent log, current branch and remote.
   Confirm the task's feature branch (never main or detached HEAD), base and expected origin.
   The branch is created before implementation, not by moving completed work onto main.
   Preserve unrelated staged/unstaged changes. If ownership is mixed within a file, isolate safely or
   ask; never include unrelated hunks just because the filename belongs to the task.
2. Check the latest plan, critique dispositions, implementation review and documentation report.
   No unresolved correctness/data/requirement blockers. Preserve pending manual acceptance explicitly.
   Check the audit includes every task prompt, Q/A, plan revision and material decision.
   Read new files, not just git diff. Exclude credentials, device data, scratch/build output.
3. Run dayflow-test or reuse its evidence only if it covers the current content. Compare fingerprints;
   record and justify any docs-only delta. Check staged content matches the tested working-tree content.
   Stale, missing or failed required automated local checks block a commit. Pending manual/device
   acceptance may accompany a draft PR, clearly marked NOT RUN; it blocks readiness. A confirmed
   failure blocks delivery until fixed. No blanket full-suite run for tiny changes.
   Inspect configured CI workflows and run applicable local equivalents; label remote-only checks.
4. Stage explicit paths only; never git add ., -A, -u or git commit -a. Review the staged diff, including
   task records. Match the repository's commit style with a short imperative subject and useful why.
   Write multiline commit text to a temporary file and use git commit -F. Never amend, force, bypass
   hooks or change Git identity. Separate unrelated concerns; do not split the audit from its feature.
5. Verify the commit/tree and working status. For authorized PR delivery, push only this branch with
   an explicit refspec (git push -u origin HEAD:refs/heads/<feature-branch>). Never push to main.
   Create one draft PR to main using gh pr create --draft --base main --head <feature-branch>
   --title <title> --body-file <temporary-file>. First check for an existing PR so recovery is idempotent.
   Include problem/result, validation, limitations and a repository link to the task record.
6. Invoke dayflow-ci. Remote CI cannot precede this first commit/push. Keep the PR draft until its
   current head satisfies applicable checks and required local/manual acceptance. Do not merge.
   Failures return through focused fix/test/review/docs and a new commit; recheck that new head.
7. Record publication and observed check evidence in delivery.md and the PR body. Do not claim a
   commit contains its own hash or its future CI outcome. See the audit closure rule in the workflow
   guide: one audit closure commit is allowed, and its own remote checks must also be verified.

Report commit, branch, PR, checks that actually ran and remaining gaps. If push/auth fails, preserve
the local commit and record recovery; never print tokens, change credential stores or retry blindly.
