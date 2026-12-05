**Gate: closed.** No blocking findings in the reviewed scope (snapshot `b69ffa70…`).

The change since `be8c7fc5` is prose only, in the six listed docs. No product or test file changed, so the D016 build and the round-2 device evidence still apply.

## Changed lines re-read

- **`docs/DESIGN.md:5`:** the known-limit sentence now matches the evidence.
  - At default text size, the field and its error just fit (screen 6A, px 232–268, with the pinned row starting at 268).
  - At 200% text, the error is not visible (screen 6H).
  - A taller keyboard is flagged as a possible risk.
  - My finding 1 is resolved.
- **`docs/IMPLEMENTATION_PLAN.md:3`, `:55`, `:56`:** the step-3 status now mentions the redesign with device checks outstanding. Line 56's known limit is now conditional and cites P-16.
- **Finding 2 (split screen):** the claim in line 55 is now backed by checks on `be8c7fc5`. In both panes the editor stays pinned with the keyboard open (screens 73–76), so no qualifier is needed. I agree with the disposition.
- **`docs/DECISIONS.md:52` (P-16):** matches the code.
  - Threshold: 220 dp × font scale, never below 220 dp.
  - The action row drops to 0 dp vertical padding and keeps its 48 dp buttons.
  - The focus scroll targets the field and its error, not the label.
  - The 200% limit is stated, and it is filed under proposed defaults for the user to review.
- **`README.md:89`:** now says 2026-12-05, 326 host tests and two lint warnings, which matches D016.
- **`docs/ARCHITECTURE.md:57`, `:71`:** the light status-bar icons and the `app/dayflow/theme` package both match the code.
- **`docs/V1_SPEC.md:9`:** the outstanding device checks are now acknowledged.
- **Naming nit:** I accept declining it. Renaming would be a product change, and the comment already explains the parameter.

**Optional nits (not blocking):** two date stamps are stale and could be refreshed at publication.
- `docs/DECISIONS.md:3` still says "Updated 2026-12-04", although P-16 and D-31 changed today.
- `docs/IMPLEMENTATION_PLAN.md:39`, the step-3 "(updated 2026-12-04)" stamp, is also stale.

## Outstanding items for the PR

The PR should stay in draft until items 1–3 are done or the user waives them.

1. **Spoken TalkBack walkthrough**, which needs a person on a device. It should cover:
   - how the fields named by hint text are announced, including the read-only Category dropdown;
   - that visible labels are not read twice;
   - jumping by heading to "New task" / "Edit task";
   - category header speech and the week heading;
   - spoken validation errors, including the 200% short-landscape case, where the error is reported to TalkBack but not shown;
   - where focus lands after the editor, the category sheet and the dialogs.
2. **Retry on a device (CR-4)** for load, save, delete and completion failures. These are host-tested only, and there is no way to inject a failure.
3. **Right-to-left layout** has not been run. Only the mirroring of the Back arrow is unit-tested.
4. **Known limits for the user to review:**
   - P-16, the short-window editor. In landscape with the keyboard open, the label scrolls out of view. At 200% text the error is not visible. A taller keyboard may also break the default-size fit.
   - P-13, the pinned week header in landscape at 200% text.
5. **Accepted as cosmetic (R2-3):** with 3-button navigation in landscape, short mode's plum top bar stops short of the side navigation bar.
6. **Not exercised on a device (optional):**
   - saving into the viewed week while a snackbar is already showing;
   - an interrupted reveal or focus scroll.
7. **Required CI on the PR head:** `Android checks` and `Workflow tooling checks` on Linux and Windows, once the branch is pushed. A passing local build does not replace them.
8. **Environment housekeeping, not part of the PR:** the coordinator still needs to restore the emulator's keyboard setting (`hw.keyboard`).
