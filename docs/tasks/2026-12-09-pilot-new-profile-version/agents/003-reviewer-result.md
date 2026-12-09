# D003 result — kordrun:code-reviewer resume (runtime a44db2e88bfa2a961), outcome completed

Verbatim final report:

I recommend **approve**. Nothing blocks the change, and every acceptance criterion is met. There is one should-fix, a stale doc status line, plus three nits. All four are documentation or test-quality points, and none affects behaviour.

I had no shell, so I could not run `git diff HEAD`. I reviewed the current contents of every listed file against the implementer's report and the coordinator defaults C1–C9.

**Checks confirmed from the evidence**
- **Verify run 001** (on the current fingerprint `30e5cc46…`): all four configured commands exited 0.
  - `02-android-build.stdout.txt:153`: `testAndroidHostTest` actually ran rather than being skipped as up to date, and the build ended `BUILD SUCCESSFUL` (line 214).
  - Release assemble, lint and `assembleAndroidDeviceTest` also ran in that build.
- **Verify run 002** (`evidence/002-verification.json`): all four commands passed, the manual `android-ui` check is `satisfied`, and device run R001 has 3 of 3 cases passed (`:319-384`).
- **R001 output**:
  - `ProfileSemanticsAcceptanceTest` reports `OK (7 tests)`, including `theVersionCaptionIsPlainTextBelowLogOut` (R001 text, lines 91–104). `NavigationSemanticsAcceptanceTest` reports OK (5 tests).
  - The screenshots show "Version 0.1.0" centered, small and grey below Log out, in light and dark themes. At 360 dp with 200% text the caption is still whole.

## Findings

### Blocker
None.

### Should-fix
1. **Stale status line in the spec.**
   - `docs/V1_SPEC.md:258` reads "Status: implemented (D-59 to D-74, …)" for AC-TF1 to AC-TF63.
   - But AC-TF11 at `docs/V1_SPEC.md:272` now depends on D-75. Readers use this status line to tell delivered behaviour from planned, so it should cover D-75.
   - **Fix:** change it to "D-59 to D-75", or add "AC-TF11 gains the version caption (D-75; task audit 2026-12-09-pilot-new-profile-version)".

### Nits
2. **DESIGN.md never says the caption is implemented.**
   - `docs/DESIGN.md:14` adds the caption under a heading that still reads "Status as of 7 December 2026. The flows below are approved for implementation" (`:7`).
   - None of the implementation-status paragraphs mention D-75 (`:43`, `:57`, `:201`, `:203`). AGENTS.md asks readers to check that status, and today they can only learn the caption shipped by following D-75 into DECISIONS.md.
   - **Fix:** update the status date and add one sentence such as "Version caption (D-75) implemented; checked on emulator-5554 (task audit …)".
3. **One host test adds nothing.**
   - `ProfileVersionCaptionTest.kt:20-33` (`theCaptionDiffersFromEveryProfileRowLabel`) compares a fixed string against fixed labels, so it can never catch a regression.
   - D-75 and C4 promise that the value is "not trimmed or rewritten", and no test pins that.
   - **Fix:** replace it with a test of that promise, for example `versionCaption(" 1.0 ")` returns `"Version  1.0 "`, or `versionCaption("")` returns `"Version "`.
4. **D-75 sits in the Confirmed table but bundles agent defaults.**
   - `docs/DECISIONS.md:83` includes the `bodySmall` style, the 8 dp gap, the BuildConfig source and the required parameter.
   - The project's convention puts agent defaults awaiting owner review in P-entries (compare P-34). The reason column does say they are agent defaults, but it does not link the task audit as D-70 and D-74 do.
   - **Fix:** add the audit link, or move the style and plumbing details into a new P-37 entry.

## Checks the brief asked for

- **Missed call sites:** none.
  - `App(` is called only at `MainActivity.kt:100` (named `versionName = BuildConfig.VERSION_NAME`, line 105) and `AcceptanceSupport.kt:59` (`TEST_VERSION_NAME`, line 64).
  - `ProfileScreen(` is called only at `App.kt:400-401`.
  - The positional `PlannerRoot(...)` call at `App.kt:121` matches the parameter order at `App.kt:131-142`.
  - There are no previews or other source-set callers.
- **Caption semantics (merge behaviour):** correct. The caption is a separate accessibility node with no role and no click action.
  - The caption `Text` (`ProfileScreen.kt:103-109`) is a sibling of the Log out row, not inside it. The row merges only its own content (`ProfileScreen.kt:157-160`).
  - `verticalScroll` adds scroll semantics without merging.
  - `ListScreen` uses a Scaffold and a non-clickable Material3 `Surface` (`ListScreen.kt:53-83`); neither merges its children.
  - The uiautomator dump confirms a separate, non-clickable text view, and tapping the caption did nothing.
- **Device test assertions** (`ProfileSemanticsAcceptanceTest.kt:119-138`, `:172-174`) are meaningful:
  - exactly one caption node, displayed;
  - no click action and no role;
  - the node's text is exactly the caption, so a merge into Log out would fail;
  - Log out's text does not contain the caption;
  - the caption starts at or below Log out's bottom edge;
  - at 360 dp with 200% text it can be scrolled into view and is whole.

  They do not assert centering, colour or size; the screenshots and manual walkthrough cover those.
- **Shared code:** `ProfileScreen.kt`, `App.kt` and `PlannerText.kt` import no `android.*`, `java.*` or Android-only `androidx` APIs. BuildConfig is used only in `androidApp`, enabled at `build.gradle.kts:23-26`.
- **Prototype:** `task-flow-prototype.html:40` and `:428-435` match the app: 12 px, muted colour, 8 px top margin, centered, a plain `<p>` below Log out.

## Per-criterion assessment

1. **"Version 0.1.0" centered below Log out, small, secondary colour: met.** `ProfileScreen.kt:101-109` uses `bodySmall`, the `secondaryText` colour, centered and full width, 8 dp below Log out. The value comes from `build.gradle.kts:20`. Confirmed in `manual-profile-light.png` and `manual-profile-dark.png`.
2. **Version passed as a `String`, no Android API in shared code: met.** The parameter is at `App.kt:104` and `:136` and `ProfileScreen.kt:60`, required with no default. `checkSharedSources` was part of the passing build.
3. **Text in `PlannerText.versionCaption` with a host test: met.** The function is at `PlannerText.kt:64`. `ProfileVersionCaptionTest` covers the formatting and ran in verify run 001. Its third test is weak (nit 3).
4. **Read once as plain text, no button role, no click action, not merged: met, as far as can be checked.** The Compose semantics device test passes, and the uiautomator dump and tap test agree. Remaining risk: TalkBack is not installed on the emulator image, so nobody heard the spoken output. This is recorded in `001-device-acceptance.md:39-41` and matches the project's existing outstanding TalkBack pass.
5. **Docs updated consistently, nothing undelivered claimed: met, apart from the stale status lines.** AC-TF11, the DESIGN Profile bullet, D-75, ARCHITECTURE (`:89`, `:96`), README (`:128`) and the prototype all match the implementation, and none claims behaviour that was not delivered. The status lines at `V1_SPEC.md:258` and `DESIGN.md:7` lag behind (findings 1 and 2).

## Tests and docs
- **Tests:** the device test is meaningful and passed on the emulator. The host test covers the formatting, but one of its three cases is filler.
- **Docs:** accurate, with the two status-line gaps above.

## Verdict
**Approve.** I recommend applying should-fix 1, a one-line doc edit, before opening the PR. The nits are optional. Docs are not build inputs, so these edits do not change what the builds verify. They do change the content fingerprint, though, so the verification records will need refreshing on the new snapshot.

(Files referenced list omitted by the coordinator: it repeated absolute local paths of files already named above.)
