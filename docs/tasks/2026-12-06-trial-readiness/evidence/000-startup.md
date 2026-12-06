# Startup evidence (coordinator, 2026-12-06)

Working directory: `C:\Users\mmiha\Programming\Dayflow` (Git Bash on Windows 11).

## Sync and branch cleanup

1. `git fetch --prune origin`: no change. `git merge --ff-only origin/main` on `main`: "Already up to date" at `0185fac` (merge of PR #18).
2. Worktrees: the main checkout and an unrelated detached worktree `.dayflow/step2-closeout` at `53f6178`. That worktree was left alone; neither branch below was checked out anywhere else.
3. Reachability from `origin/main` (`git merge-base --is-ancestor <tip> origin/main`), checked immediately before deletion:

| Ref | Tip | Reachable from origin/main |
| --- | --- | --- |
| local `feat/2026-12-05-android-redesign` | a1d9334 | yes (it was 2 behind its remote) |
| `origin/feat/2026-12-05-android-redesign` | 29844ce (PR #17 head, merged as 776bda4) | yes |
| local `feat/2026-12-05-deadlines-recurrence` | 51d7b5b | yes |
| `origin/feat/2026-12-05-deadlines-recurrence` | 51d7b5b (PR #18 head, merged as 0185fac) | yes |

Neither branch had gained unique work, so nothing needed preserving.

4. Local deletion: `git branch -d` removed both branches (a1d9334, 51d7b5b).
5. Remote deletion: **not done.** Both `git push origin --delete ...` attempts (with and without `--force-with-lease`) were denied by the session's permission settings. The coordinator did not work around the denial. Both remote branches still exist on origin; their tips are reachable from origin/main, so deleting them later loses nothing. Open item for the owner.

## Approved assets

The four untracked files in `docs/branding/` would make the launcher refuse a dirty tree (`git status --porcelain=v1 -uall`). They were copied to ignored `.dayflow/branding-preserve/` and to the session scratchpad, the SHA-256 of all three copies matched, the originals were removed, the launcher ran, and the files were copied back on the new branch with identical hashes:

| File | SHA-256 |
| --- | --- |
| dayflow-launcher.svg | 3d58e773b87d8dbd82dbad118d3011acddb9d19e1ef4621392175aebd7d11544 |
| dayflow-splash.svg | 7d8bd65097770f861396c43030959660aa66287b9b5cddf60699cde7696c304f |
| dayflow_launcher_foreground.xml | d8041b700726fc22935850e37db6bdccb3368ef35fd3b2d79d7e3d8e004e01b3 |
| dayflow_splash_mark.xml | 0c2ab72feb833f21b4ddc88a646c5759948021370ed35d71affbe92bff48bdf7 |

## Launcher and binding

- `node tools/workflow/start-task.mjs trial-readiness --prompt-file .dayflow/trial-readiness-prompt.md --no-launch` → task `docs/tasks/2026-12-06-trial-readiness`, branch `feat/2026-12-06-trial-readiness` from `origin/main` at `0185fac`, workflow feature. The prompt file holds the owner's request verbatim (saved as prompts/001.md by the launcher).
- `node tools/workflow/agent-audit.mjs bind ... --session c7f0aa2c-463e-443f-be67-afcdfe9ddcf3` → bound at 2026-12-06T07:08:33.744Z.

## Devices seen

AVDs: Dayflow_API_26, Dayflow_API_32, Medium_Phone_API_36.1, Pixel_8 (API 36). `adb devices` also listed a physical device over wireless debugging; it is not used for this task (it may hold real data and was not authorized).
