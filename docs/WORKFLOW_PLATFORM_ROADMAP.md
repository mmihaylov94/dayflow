# Workflow platform roadmap

Updated: 2026-12-05.
Status: feature and bug validation reviewed; item 2 improvements in progress. The collector display fix is merged in [PR #13](https://github.com/mmihaylov94/dayflow/pull/13). Required tooling checks are active; the CI trigger change is under review.

This roadmap covers the development workflows, their distribution across projects, and centralized audit logging. It does not change the Dayflow app's release scope. The current foundation is merged through [PR #9](https://github.com/mmihaylov94/dayflow/pull/9): feature and bug workflows, role-specific agents, token capture, coordinator attribution, and the task audit recorder.

## Target

One dedicated repository, a versioned Claude plugin plus npm tooling, small configuration files in each project, and one local collector per computer/VM feeding a central PostgreSQL service.

Plans, prompts, clarification answers and decisions remain in each project's Git history. The database provides centralized measurement and searchable references. Extraction and packaging come before PostgreSQL integration, so central logging is built in its permanent home.

## Ordered work

Items below retain their original order; progress is noted inline. Preserve the numbering when referencing tasks; record completion evidence and update the next step as work finishes.

1. **Validate the latest workflow on real Claude work.**

   Run one bounded feature and one confirmed bug using the merged workflow. Check agent reuse, parallel work, compact handoffs, machine-recorded audit entries and reuse of valid test results. Measure coordinator tokens, repeated verification, elapsed time and repair rounds. The deletion and swipe-toggle feature runs in [PR #11](https://github.com/mmihaylov94/dayflow/pull/11) demonstrated role reuse and parallel work; their saved metrics remain provisional and do not establish controlled token savings. The plain-status bug run ([task record](tasks/2026-12-04-plain-status-pending/diagnosis.md), merged in PR #13) was reviewed: five workers covered nine assignments with four resumes, and verification used focused regression checks followed by one full suite. Its provisional metrics still show substantial coordinator overhead; neither run establishes controlled token savings.

2. **Close the remaining workflow and collector gaps.**

   [This change](tasks/2026-12-05-design-workflow/plans/001.md) bounds critique, reduces repeated coordinator discovery/finalization/checks, adds conditional design acceptance, and reconciles delivery open items while preserving historical records. The bug path has live Claude evidence in PR #13; the bounded feature critique path still needs a live run. The collector recovery, stale-warning and plain-status pending-configuration warning bugs are fixed in the repository. Resolve or explicitly document startup recovery, settings-location and standard-user support gaps. As of 2026-12-05, Dayflow requires Android and both Linux/Windows tooling checks. The [CI trigger change](tasks/2026-12-05-required-ci/plans/001.md) removes description/readiness reruns while retaining checks on every new head; it awaits merge.

3. **Define the reusable configuration contract.**

   Separate common workflow rules from project-specific settings: project identity, repository, default branch, task-record location, build/test commands, documentation paths, required CI checks, manual acceptance requirements, model profiles and concurrency limits. Define precedence between shared defaults, project settings and explicit task instructions.

4. **Create the dedicated repository.**

   Choose its name and visibility, then extract the shared tooling, agents, skills, tests and documentation with their provenance. Establish its own CI and branch protection. Keep historical Dayflow task audits in Dayflow. From this point, shared improvements belong in the new repository.

5. **Generalize the implementation.**

   Remove Dayflow-specific names, paths, environment variables, service names and assumptions from the shared code. Move Kotlin/Gradle/Android requirements into the Dayflow configuration. Support different build systems through explicit project commands. Keep Claude as the first supported agent runtime; other providers can follow later.

6. **Package the Claude workflows.**

   Bundle the agents, skills and lifecycle hooks into a versioned Claude plugin. Enable it explicitly per project, with project-specific guidance remaining in the repository. Verify invocation from both the VS Code extension and terminal, including new-session entry and interrupted-task recovery. Claude supports distributing these components together; see the [plugin documentation](https://code.claude.com/docs/en/plugins/overview).

7. **Package the command-line tools and collector.**

   Produce an installable npm package with commands for initialization, project registration, diagnostics, reporting, service management, updates and removal. Installation must work without a Dayflow checkout. Add version compatibility checks, reproducible version selection and rollback. Updating the package must also update the running service safely.

8. **Package permission profiles and settings management.**

   Provide reviewed permissions for routine repository work and configured checks, with explicit boundaries for publishing and destructive actions. Preserve existing settings, show changes before applying them, and remove only settings owned by the package. Credentials remain machine-local. Test the actual permission behavior in both Windows and Linux; packaged rules cannot guarantee that Claude will never ask for approval. See the [permissions documentation](https://code.claude.com/docs/en/permissions).

9. **Complete supported background-service installation.**

   Retain Windows support and add a supported Linux Mint installation path. Verify startup, restart, upgrade, uninstall, offline operation and multiple registered projects/worktrees. Make diagnostics distinguish "service running," "events arriving," "project attributed" and "central synchronization working."

10. **Pilot the package in Dayflow and one different project.**

    Migrate Dayflow first, then choose a contrasting project such as DueNote or a portfolio repository. Replace duplicated shared files with package/plugin configuration only after the replacement works. Confirm that existing project instructions and skills still work, hooks do not fire twice, and both feature and bug workflows produce complete audits.

11. **Design the central audit database and ownership rules.**

    Define stable identities and relationships for projects, machines, tasks, sessions, workers, dispatches, requests, checks and delivery events. Store configured/requested/observed model and effort separately, along with token fields, timing and coverage. Record workflow/package versions so comparisons are meaningful. Define which audit documents are indexed or uploaded; avoid collecting entire transcripts or source files by default.

12. **Build the central ingestion service and PostgreSQL storage.**

    Local collectors should send authenticated batches to a small service; they should not hold direct database credentials. Add schema migrations, validation, duplicate handling, late-event handling and project separation. Preserve unknown measurements as unknown, and keep recording time distinct from execution time.

13. **Add reliable synchronization and migrate existing history.**

    Persist received events locally before upload, retry safely, resume after outages and expose synchronization progress. An unavailable server must not block development. Import existing Windows/VM captures and saved task audits with provenance and deduplication. Reconcile request counts and token totals before accepting the migration; preserve originals. Events never received by a collector must remain reported as missing.

14. **Build centralized reports and comparisons.**

    Start with useful queries and downloadable reports: tokens by project/task/role/model, coordinator share, cache usage, elapsed time, parallel overlap, repair rounds, repeated checks and capture gaps. Link results back to plans, decisions, commits and PRs. Add a small dashboard once these reports answer the questions used to improve the workflow. No dollar or credit reporting.

15. **Deploy and operate the central service.**

    Choose its hosting location, configure authentication and encrypted connections, and establish backups, restore testing, retention, health monitoring and upgrade procedures. Keep database secrets outside project repositories. Package deployment so rebuilding the service is documented and repeatable.

16. **Roll out to the remaining projects and release the first stable version.**

    Migrate projects individually, verify their commands and permissions, and run representative acceptance tasks. Publish concise installation, configuration, troubleshooting, upgrade and recovery guides. Remove obsolete shared copies only after each migration passes. Finish with supported-platform/version documentation and a repeatable release process.

## Current implementation references

- [Claude workflows](CLAUDE_WORKFLOW.md)
- [Execution protocol](WORKFLOW_EXECUTION.md)
- [Task audit recording and verification reuse](WORKFLOW_AUDIT_RECORDS.md)
- [Agent execution and token audit](AGENT_AUDIT.md)
- [Latest workflow improvement audit](tasks/2026-12-04-workflow-audit-efficiency/verification.md)
