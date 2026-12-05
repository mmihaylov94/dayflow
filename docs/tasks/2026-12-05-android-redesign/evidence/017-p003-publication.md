# 017 Prompt 003 publication and CI observation

Observed by the coordinator at 2026-12-05T17:27Z (UTC).

- **PR:** https://github.com/mmihaylov94/dayflow/pull/17. It was already a draft before the push and stays a draft (TalkBack is pending). Base `main`.
- **Pushed head:** `43a456ba411d30ea829549e0deb41dc1c79d910e` ("Add a test-only device harness and record emulator acceptance"), pushed with `git push -u origin HEAD:refs/heads/feat/2026-12-05-android-redesign` (8d9b8ea..43a456b). The PR `headRefOid` matched.
- **Committed content:** fingerprint `c535a9d6b327c82b7783a5cf95e10dbfb4e8a094c09b0df421413d43b5c8e8b4` (evidence/016-content.json), the same content as the staged tree.

## Required checks on 43a456b (pull_request event)

| Check | Result | Link |
| --- | --- | --- |
| Android checks (Dayflow CI) | SUCCESS | https://github.com/mmihaylov94/dayflow/actions/runs/47547499254/job/145759335770 |
| Workflow tooling checks (Linux) | SUCCESS | https://github.com/mmihaylov94/dayflow/actions/runs/47547499656/job/145759337486 |
| Workflow tooling checks (Windows) | SUCCESS | https://github.com/mmihaylov94/dayflow/actions/runs/47547499656/job/145759337165 |

CI does not run the device tests. The Android job compiled the device-test APK through `build`. The device results are in evidence 012 and 015.

## Gates

- **Closed by evidence 012 and 015:** Retry on a device (CR-4); right-to-left layout (P-15 C8, confirmed LTR); Category and Notes error display on a device at 200% landscape with Gboard.
- **Open:**
  - Spoken TalkBack walkthrough (owner, manual).
  - Owner review of P-16 and P-13.
  - Owner interpretation of the Category keyboard-closed end state (P3-5, P3-12, P3-16).
  - Owner item: the editor's failure banner can be off screen (P3-10).
  - CI for the audit closure commit: see PR #17, which is authoritative for the final head.
