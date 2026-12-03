# Implementation plan

2026-12-03. Author: Codex coordinator. This is a standalone implementation request, not a full Claude
workflow invocation. No delegated planner, critic or reviewer is claimed.

1. Start a CI feature branch from merged main in the clean workflow checkout; preserve active UI work.
2. Add pull_request CI for main, checking out the source head SHA on opened/update/reopen/ready/edit.
3. Use current verified action SHA pins, Java 21 and explicit Android SDK packages; keep minimal
   permissions and one bounded job with safe dependency caching and cancellation of superseded runs.
4. Run the existing full Gradle build (tests, shared-source check, lint, debug/release assembly),
   detect uncommitted Room schema drift, and retain reports after failures.
5. Update README/AGENTS/CLAUDE and a concise CI guide. Distinguish running checks from required merge
   rules; do not change GitHub repository settings or publish without authorization.
6. Validate workflow syntax/actions, run the mobile build locally, inspect test results and schema
   output, review the workflow and docs, then record actual results and hosted-run limits.
