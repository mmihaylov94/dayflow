# Publication 006: draft PR and observed CI

- **PR:** https://github.com/mmihaylov94/dayflow/pull/17 (draft, base `main`, head branch `feat/2026-12-05-android-redesign`).
- **Source head:** `88352d0359c20e139f8d4d88be359ef3a0675be4`. Working-tree fingerprint at commit: `b69ffa70e54c615fe09771ddc607294c32eaad6a39c0d71777d4678b4f1ac98d`, matching the reviewer gate (D019).
- **Observed CI on that head**, all from `pull_request` events:

| Check | Workflow | Result | Link |
| --- | --- | --- | --- |
| Android checks | Dayflow CI | SUCCESS | https://github.com/mmihaylov94/dayflow/actions/runs/47523342824/job/145684295603 |
| Workflow tooling checks (Linux) | Workflow tooling CI | SUCCESS | https://github.com/mmihaylov94/dayflow/actions/runs/47523342716/job/145684295514 |
| Workflow tooling checks (Windows) | Workflow tooling CI | SUCCESS | https://github.com/mmihaylov94/dayflow/actions/runs/47523342716/job/145684295812 |

The PR stays in draft. These items were not run and remain outstanding:
- spoken TalkBack walkthrough;
- Retry on a device (CR-4);
- right-to-left layout;
- user review of known limits P-16 and P-13.

An audit-only closure commit follows this record. Its CI, and readiness after that, are tracked on the PR itself; this record cannot contain the closure commit's own hash or results. Merging is left to the owner.
