D029 — W-impl-A (RESUME). Repair round for external finding X1. READ-ONLY design phase: do not edit any file yet. A failing regression is being written in parallel by W-tests (collector.test.mjs); you will be resumed to implement once it fails.

Read: docs/tasks/2026-12-04-background-token-collector/reviews/006-external-settings-update.md, tools/workflow/claude-settings.mjs (you wrote it), the telemetry paragraph in docs/AGENT_AUDIT.md (~L100–125).

Problem: applySetup writes the record (beforeRename) and then renames settings. If the rename fails or the process stops between the two, the record holds only the new `written` values; the old setup-owned values still in settings become a conflict on retry and "drifted" on revert.

Design the smallest fix in claude-settings.mjs that keeps enough previous state for both a failed and an interrupted settings replacement (a catch-only record restore does not cover interruption). Requirements: retry succeeds; revert removes setup-owned values (old or new) and preserves unrelated settings; successful update and no-op behavior unchanged (a repeat setup on the same port still writes nothing); record remains schema 1 and readable by existing records (backward compatible), never stores foreign values; existing tests' expectations about the final record after a successful setup should hold if reasonably possible (e.g. collector.test.mjs ~L1186 expects keys[k] deepEqual { before, written } after a clean setup).

Ownership when resumed: tools/workflow/claude-settings.mjs only.

Return (compact, ≤25 lines): proposed change (record fields, where written/cleaned, planSetup/planRevert/telemetryStatus effects), failure/interruption walk-through, compatibility notes, risks. Then stop and wait.
