<!-- Two reports from the same D017 run: (1) before the build and device results arrived, (2) after they were delivered by the queued coordinator message. -->

## Report 1

**Outcome:** The round-2 code is correct and I have no code findings, apart from one naming nit. In the docs I found one must-fix: a known-limit sentence claims more than the evidence supports. The other docs findings are minor. I'll close the gate once the D016 build and your device re-check come back and the must-fix prose is corrected. Snapshot `be8c7fc5…`.

### Round-2 code (`TaskEditorScreen.kt`)

- **Action-row padding:** 0 dp in short mode, 12 dp otherwise (line 415). The buttons keep their 48 dp minimum height.
- **Threshold:** `220.dp * fontScale.coerceAtLeast(1f)`, read inside `derivedStateOf`, with `density` as a remember key so a font-size change rebuilds it (lines 172-178). At 200% the threshold is 440 dp. Portrait with the keyboard has about 528 dp, so it stays pinned.
- **What scrolls into view (lines 457-470):** the scroll-into-view handle is attached to exactly one node at a time.
  - Outside short mode it sits on the column, so the label, field and error come into view.
  - In short mode it sits on the field's wrapper `Box`, which bounds the field plus its supporting or error text.
  - The `Box` is always present, so flipping modes changes only a modifier. The field keeps its identity and focus. Outside short mode the extra `Box` does not change the layout.
- **Per-field flag:** all three fields pass `!isShort` (lines 247, 275, 285). `CategoryDropdown` just forwards it to `LabeledField` (lines 503, 512). Its `menuAnchor`, focus handle, hint text, error semantics and menu are unchanged.
- **Unaffected:**
  - The D-29 focus effect (lines 141-161).
  - Validation and error semantics on all three fields.
  - Back, Cancel and system Back: `backHandler(true, …)`, and both top-bar positions and Cancel call `onRequestClose` with `enabled = editable`.
  - There is still one top bar, and non-short windows are as reviewed in D014.

**Nit (optional):** the name `showLabelOnFocus` sounds visual. It only chooses which area the D-29 scroll targets. `includeLabelInFocusScroll` would be clearer; the comment at lines 446-447 already explains it.

### Docs

**1. Must-fix: claim stronger than the evidence.**
- **Where:** `docs/IMPLEMENTATION_PLAN.md:56` says, without conditions, that the editor "shows the focused field and its error above the pinned actions". The known-limit sentence in `docs/DESIGN.md:5` has the same gap.
- **Why it's too strong:**
  - At default text size the fit is on paper only, with about 2 dp to spare. It depends on the keyboard height and is still waiting on your re-check.
  - The implementer's own report (015) says that at 200% text the field and error (about 110 dp) will not fit, and that this should be recorded as a known limit. Neither document mentions it.
- **Fix:** say that at default text size with a standard docked keyboard the field and its error fit. Add that at 200% text, or with a taller keyboard, they may not fit together, and that the label scrolls out of view.

**2. Minor: device evidence predates the editor changes.**
- **Where:** `DESIGN.md:5`, `DECISIONS.md:39` (D-31) and `IMPLEMENTATION_PLAN.md:55` list 200% text, 360 dp width, short landscape, split screen and AC-17 with the keyboard as checked.
- **Problem:** most of those passes come from `4399466f`, before short mode existed.
  - Pinned-mode results still stand. That covers portrait at 200%, which stays pinned, and 360 dp width.
  - Split screen with the keyboard in the lower pane probably switches to short mode now: roughly 440 dp of pane minus about 300 dp of keyboard is under 220 dp. Nobody has checked that.
  - The "short landscape" claim depends on the pending round-2 re-check.
- **Fix:** add split screen (lower pane, keyboard open) to the re-check, or say in the docs that split screen was checked before the short-window change.

**3. Minor: stale build record.** `README.md:89` still says the build "was last verified on 2026-12-04 … (305 host tests)". This task ran full builds on 2026-12-05 (D008: 325 tests; D013 and D016: 326 expected), and `IMPLEMENTATION_PLAN.md:55` already says 326. Update the README to 2026-12-05 and D016's actual count. AGENTS.md asks for the README to match the real build.

**4. Minor, optional: ARCHITECTURE.md not updated.** The source tree at `docs/ARCHITECTURE.md:68-70` doesn't list the new shared `app/dayflow/theme` package (`DayflowTheme`, header colours via `LocalDayflowColors`). The Android wiring note at line 57 doesn't mention the light status-bar icons set in `MainActivity`. AGENTS.md asks for architecture docs to change with the code. One line each would cover it.

**5. Optional: decision log.** The short-window editor behaviour (T-09, R1-D1, R2-1) is an agent choice the user may revisit, like P-13 for the planner header. Right now it appears only as a known limit. A P-16 entry in DECISIONS.md would put it in front of the user's review.

**6. Nit: status lines.**
- `IMPLEMENTATION_PLAN.md:3` (the step-3 status line) doesn't mention the D-31 redesign.
- `V1_SPEC.md:9` says device acceptance "is recorded in the task audit" without saying some checks are still outstanding.

Neither line is false. CLAUDE.md:7, README.md:5 and :23, and the outstanding items listed in DESIGN.md (spoken TalkBack, Retry on a device, right-to-left) are accurate and consistent with each other.

### Not yet verified

- **Device re-check (pending):** short landscape with a validation error should show the field and the whole of "Enter a title." above the pinned row, and portrait should be unchanged.
- **Path worth adding to the re-check:** landscape with the keyboard closed, then Save with an empty title. Focusing Title opens the keyboard, and short mode switches on partway through the keyboard animation, after the D-29 scroll was already aimed at the pinned-mode target. By my reading, Compose keeps the focused field, error included, in view as the space shrinks, but this hasn't been run on a device.
- **Still outstanding:** spoken TalkBack, Retry on a device, right-to-left layout and split screen in short mode.

### Gate

I'll close the gate when all of the following are in:
- **D016:** the full build passes on `be8c7fc5`, with matching fingerprints before and after, 326 host tests with 0 failures and no new lint errors.
- **Device re-check:** it confirms the short-landscape validation case and unchanged portrait. If it fails, docs finding 2's claims must change as well.
- **Must-fix:** the docs finding 1 prose is corrected.

A prose-only fix to README, IMPLEMENTATION_PLAN or DESIGN.md can keep D016 as evidence, as long as you've checked that only those files changed. Findings 2–4 should be fixed or explicitly accepted. Findings 5–6 and the naming nit are optional. With TalkBack and Retry still outstanding, the PR stays in draft unless the user waives them.

## Report 2

**Gate: on hold, for one prose fix.** The code is done: the build passed and the device re-check confirms the round-2 behaviour. My docs must-fix (D017 docs finding 1) is still open, because the fingerprint is still `be8c7fc5`, so the docs haven't changed since I reviewed them.

### Results assessed

- **Build (D016):** passes on `be8c7fc5`, with the same fingerprint before and after. 326 host tests passed with 0 failures, which matches the one new test. Lint has 0 errors and the same two old warnings. `checkSharedSources` was reused from an earlier run, which is fine: the shared code it checks is the same file set and has no new imports.
- **Device check, `evidence/002-ui-review.md` "Re-check after repair round 2":**
  - **Short-landscape validation:** passes. "Enter a title." ends at px 268, exactly where the pinned row starts, so the fit has no spare pixels.
  - **Trash reachable** with the keyboard open: passes.
  - **Discard prompt** on dirty system Back and dirty Cancel in short mode: passes.
  - **Portrait with the keyboard:** unchanged. A clean form closes without a prompt.
- **Conclusion:** this confirms R1-D1 and the round-2 code at default text size. I have no remaining code findings; the `showLabelOnFocus` naming nit is optional.

### Still open

**1. Must-fix, still unresolved: docs finding 1.**
- **Problem:** `docs/IMPLEMENTATION_PLAN.md:56` still says, without conditions, that the editor "shows the focused field and its error above the pinned actions". `docs/DESIGN.md:5` still leaves out the 200% case.
- **Why it matters:**
  - The device evidence itself calls short landscape at 200% text "a recorded known limit (D015 report)". It is recorded only in the task audit, not in these docs.
  - The default-text fit has zero margin, so a taller keyboard can also break it.
- **Smallest fix** (prose only):
  - **IMPLEMENTATION_PLAN.md:56, replace the last clause with:** "on a phone in landscape with the keyboard open, the editor's top bar scrolls with the form and the focused field's label scrolls out of view; at default text size with a standard docked keyboard the field and its error just fit above the pinned actions (checked on a Pixel 8 emulator), but at 200% text or with a taller keyboard they may not fit together."
  - **DESIGN.md:5, append to the known-limit sentence:** "; at 200% text or with a taller keyboard the field and its error may not fit together."

**2. Minor, needs an explicit decision: docs finding 2.**
- **Problem:** the device note's reasoning ("only short-mode branches changed; non-short paths are the same") doesn't show that split screen stays out of short mode.
- **Why:** a lower split-screen pane with the keyboard open probably drops below 220 dp and switches to short mode. The earlier split-screen pass was on `4399466f`, before short mode existed.
- **Options:** add "split screen checked before the short-window adaptation" to the DESIGN.md:5, D-31 and IMPLEMENTATION_PLAN:55 claims, or list it as an unverified open item in the PR.

**3. Minor, should fix: docs finding 3.** `README.md:89` still says the build was "last verified on 2026-12-04 … (305 host tests)". It should say 2026-12-05 with 326 host tests (D016).

Findings 4–6 from D017 (ARCHITECTURE.md theme package, a P-16 entry, the status-line nits) remain optional.

### Closing condition

I'll close once finding 1's text is applied, finding 2 is qualified or accepted, and finding 3 is fixed or accepted, all as prose-only edits to README.md, IMPLEMENTATION_PLAN.md and DESIGN.md (plus DECISIONS.md if the D-31 claim gets the split-screen qualifier). Before I close, I'll do a targeted re-read of the changed lines.

- **Evidence carry-over:** if the manifest shows only those docs changed, the D016 build and the round-2 device results still count. No tests read these files, so no rebuild or device re-run is needed.
- **Still outstanding:** a spoken TalkBack walkthrough, Retry on a device (CR-4), right-to-left layout and split screen in short mode. These keep the PR in draft unless the user waives them.
