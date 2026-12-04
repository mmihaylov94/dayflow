D009: **No blocking documentation findings.** The guides preserve diagnosis/review/CI gates, distinguish recording time from runtime, and describe verification reuse conservatively.

Recommend one small prose correction to complete the recorder’s actual contract:

--- a/docs/WORKFLOW_AUDIT_RECORDS.md
+++ b/docs/WORKFLOW_AUDIT_RECORDS.md
@@
 new prompt/result pair, including partial, failed and cancelled assignments.
+
+For replacement, include a nonempty reason, retain the logical worker ID and role, and use the new
+runtime ID or null until known. A resume must supply the previously recorded runtime ID when known.
@@
 authorization and an observed merge. The helper itself grants neither permission.
+
+Join all recorded workers before delivery. Record published before ready, and ready before merged,
+using the same PR URL and source-head SHA. head_sha is the PR source head, not the merge commit.
+Update the checkpoint's open items to reflect actual remaining gates; delivery does not clear them.
@@
-For a task with handwritten views, explicitly pass --adopt-legacy once. Existing material is
+On first use with handwritten views—including a new task's launcher-created status—explicitly pass
+--adopt-legacy. Existing material is
@@
 An entry can be saved even if later view generation is interrupted. Inspect records/ and use --render;
+if an interrupted adoption left a handwritten view, repeat --adopt-legacy with --render. A matching
+existing backup is retained.

These are documentation clarifications of existing behavior, not new requirements or a redesign. No files changed and no tests executed.
