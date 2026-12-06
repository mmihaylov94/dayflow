I applied the corrected D010 patch to all eleven assigned files:
- `README.md`, `AGENTS.md`, `CLAUDE.md`
- `docs/ROADMAP.md`, `PRODUCT_SPEC.md`, `V1_SPEC.md`, `DATA_MODEL.md`
- `docs/DECISIONS.md`, `DESIGN.md`, `ARCHITECTURE.md`, `IMPLEMENTATION_PLAN.md`

A grep for `pending]` and `DELIVERY_RESULT` across `README.md`, `AGENTS.md`, `CLAUDE.md` and `docs/*.md` found nothing.

**Corrections, by item**
1. Passed reminders that may still fire stay in the scheduled record with their alarm untouched, and `pending` is used in ARCHITECTURE.
2. Background generation to today + 14 now covers only series with a reminder template. It is marked as a U-1 relaxation for owner review in P-18, P-24, DATA_MODEL, V1_SPEC and ARCHITECTURE.
3. Restart takes the draft's reminder as the template. C-2 applies to splits only.
4. The C-5 side effect text is kept and marked for owner review.
5. A group of reminders at the same instant is never cut at the cap.
6. The exported VIEW filter is removed from P-28 and the explicit-intent note is added (R2-2).
7. The "Moved N" count and the R2-3 limit are in V1_SPEC, DESIGN and P-26.
8. The splash 0.92 scale is described as applied, with the "D" corner clipped before and square after on both API levels.
9. The listed limitations are published in P-24, P-28 and V1_SPEC, with the TalkBack deferral kept.
10. Remote branch deletion is not in ROADMAP.
11. Numbering and owner-review labels are as D010.

**Reboot:** described only as "alarm re-registered after boot". V1_SPEC AC-49 reads "post-boot delivery not recorded in the docs", and I'll update that row when you send the outcome.

**Left out**
- **DESIGN screens:** the new screens at 200% text and in landscape are marked "not run", because the evidence doesn't show them.
- **V1_SPEC wording:** the existing "first part of milestone v1.1" phrase stays as historical status. The IMPLEMENTATION_PLAN and V1_SPEC intro paragraphs weren't otherwise rewritten.

I did not touch code, tests, `docs/branding/`, `docs/tasks/` or workflow files.
