---
name: dayflow-test
description: Select and run the smallest meaningful Dayflow checks and record which exact content they verified. Use during implementation, after fixes and before committing.
---

# Verify current changes

The coordinator assigns one check runner for a stable snapshot. Stop non-audit writers before
recording the starting fingerprint. Read-only code review and doc drafting may run alongside checks;
doc application, test edits and product fixes wait until all readers/checks join. Follow
docs/WORKFLOW_EXECUTION.md. Preliminary checks on moving files are not delivery evidence.

Read the task's acceptance criteria and diff. Choose checks based on behavior and risk; never run the
entire suite repeatedly without a reason. Do not invent coverage thresholds or install a framework
just for a trivial change.

| Change | Minimum useful check |
| --- | --- |
| Pure shared Kotlin behavior | Relevant host-test classes and shared-code check |
| Repository/schema/storage | Relevant Room/Robolectric tests, including reopen/migration preservation |
| Shared UI/state | Relevant state tests, debug build, and the affected real UI flow |
| Gradle/dependencies/source-set configuration | Full host tests and build, including lint |
| Claude helpers | Node workflow tests and tooling validator |
| Prose only | Diff/link/factual review; no Android build for prose |

Commands from apps/mobile (PowerShell; Linux/Git Bash replace .\gradlew.bat with ./gradlew):

~~~powershell
.\gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.task.*'
.\gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.data.*'
.\gradlew.bat :composeApp:checkSharedSources
.\gradlew.bat :androidApp:assembleDebug
.\gradlew.bat build
~~~

Discover actual test class names; these filters are examples, not proof they cover every task.
A no-tests-found result is not a pass. Host results live under
composeApp/build/test-results/testAndroidHostTest/. The full suite is
:composeApp:testAndroidHostTest. Do not run Gradle concurrently in the same checkout.

From repository root, workflow tooling checks:

~~~text
node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs tools/workflow/collector.test.mjs
node tools/workflow/validate.mjs
node tools/workflow/fingerprint.mjs
~~~

For each check, record in the task's verification.md:
- timestamp, OS/JDK/SDK or Node as relevant; command and working directory;
- acceptance criteria/scope covered, exit status, counts and artifact paths;
- fingerprint immediately before and after the check;
- limitations, skipped/not-run checks and why.

The fingerprint covers versioned and nonignored new repository files except docs/tasks/ audit records.
Do not place executable code or test fixtures in that exclusion. A changed fingerprint during a check
invalidates that evidence; serialize writers and rerun. Before committing compare the current fingerprint
with the verified one. If it differs, inspect the delta: rerun affected checks; for an unrelated prose
change record the reviewed delta and why the earlier behavior evidence remains applicable. Do not merely
replace the old hash. Ignored build output/environment are outside the hash, so record the tool versions.

Use dayflow-ui-review for UI work. Unit tests/builds do not establish that controls are visible, usable
or accessible. A required unavailable check is BLOCKED/NOT RUN, never PASS. Fix failures, not assertions.
