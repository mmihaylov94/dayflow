Docs updated for schema v4 `reopened_at`, the removed C-5 side effect and the stale-notification dismissal. I changed no code or `docs/tasks/` files.

**Files changed**
- `docs/DATA_MODEL.md`: status line, a `reopenedAt` row with its set-only-by-reopen rule, the v4 identity hash and a "3 to 4" migration entry.
- `docs/V1_SPEC.md`: status line, the reopen-and-edit row, AC-49, AC-50 and AC-55.
- `docs/DECISIONS.md`: P-24 rewritten, the side effect removed from the owner-review list, and a new P-29 for schema v4.
- `docs/ARCHITECTURE.md`: status line, the migration list and the reconciler row.
- `README.md`, `CLAUDE.md`, `docs/ROADMAP.md`, `docs/IMPLEMENTATION_PLAN.md`: schema version and rollback wording.

**Grep results**
- **"side effect":** the two hits in `docs/DECISIONS.md` (P-24 and P-29) say the side effect was removed.
- **"schema v3":** the remaining hits describe v3 as a step in the history.
  - `docs/ARCHITECTURE.md` line 3, followed by "schema v4 since F001".
  - `docs/ROADMAP.md` line 16 and `docs/IMPLEMENTATION_PLAN.md` line 60: "v3, then v4".
- **"updatedAt":**
  - The hits in `docs/DATA_MODEL.md` and `docs/V1_SPEC.md` are about `updated_at` on moves and the no-op rule.
  - `docs/DECISIONS.md` hits are the P-24 mention of the replaced rule and D-17, the original no-op decision.

**Left out**
- The test counts are untouched; the V1_SPEC status line now says "original final snapshot" until you send the new count.
- I added no device claims for v4. AC-55's device note says the v2-to-v3 upgrade ran before v4 existed.
- The "Owner review of the P-23 to P-28 defaults" wording in `docs/IMPLEMENTATION_PLAN.md` was not extended to P-29.
