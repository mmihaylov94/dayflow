# Review dispositions, round 1 (coordinator, after D012)

Source: [agents/012-reviewer-result.md](../agents/012-reviewer-result.md). Configured checks on the frozen content
(fingerprint c5dc27a6…): host tests 1819/0 (forced rerun), shared check, assembleDebug and full `build` (lint, release,
device-test APK) all passed.

| Finding | Disposition | Owner / action |
| --- | --- | --- |
| Missing 1: full build | Resolved | `build` passed (BUILD SUCCESSFUL, 5m 45s). |
| Missing 2: rest of device suite | Accept | Coordinator runs the whole androidDeviceTest suite on Pixel_8 API 36 after repairs. |
| Missing 3: calendar on API 26 / locales | Accept | Coordinator runs `DateCalendarAcceptanceTest` on Dayflow_API_26 (en-US/en-GB are inside the suite) and checks bg-BG manually on API 36. |
| Missing 4: manual acceptance | Accept | Coordinator runs the plan's step 6 walk through normal entry points with screenshots. |
| Missing 5: docs | Accept | Docs phase applies the reviewed draft (agents/011) after repairs. |
| Minor 1: trailing Next may land on Undo | Accept | Implementer keeps the trailing field's default Next behaving as before (Undo/trash must not be reached by IME Next); test writer adds the device test the reviewer describes. |
| Minor 2: drag direction cue missing | Accept | The prototype is the design source (D-59): implementer tints the chevron in the drag direction on the Weekly header and the picker/chooser arrows while a horizontal drag is claimed, cleared on release/cancel. |
| Minor 3: repeated announcements | Accept | Implementer makes each announcement distinct so a second removal / repeated Undo is announced. |
| Minor 4: double announcement on details tap | Defer | Part of the outstanding spoken TalkBack check; recorded as an open item. |
| Nit: EditorDraftDao KDoc | Accept | Implementer. |
| Nit: two very long lines | Accept | Implementer wraps them. |
| Nit: 1 dp announcement box | Defer | Cosmetic; keep unless the implementer can remove it without losing the live region. |
| Nit: `composed {}` | Reject | Works and is not in a hot path; no behaviour change needed. |
