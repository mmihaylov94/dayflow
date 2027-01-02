# V3 acceptance

What is proven for each acceptance criterion of [V3_SPEC](V3_SPEC.md#9-acceptance-criteria), by which test, and what the
release stage still has to show. For the owner and for a later reviewer.

**Nothing is deployed, and the everyday app is not connected.** No row says that staging or a phone was checked.

## How to read it

A row can have several words. They describe **where** the evidence comes from:

| Word | Means here |
| --- | --- |
| Verified automatically | Tests without a server or a device, and jobs of the CI |
| Verified with a real isolated backend | The real backend with a real PostgreSQL 18 in a schema that is deleted afterwards: the integration tests, and the live tests with two simulated Android devices |
| Verified through simulation | A moved clock instead of waiting, or the CI rehearsal of staging with a fake AWS |
| Verified on disposable emulators | An Android emulator. Results are records of a run, by hand or with the device tests, not part of the CI |
| Deferred to private staging | Only the private staging server can show it |
| Deferred to physical-device testing | Only your phone can show it, at the release |
| Unresolved or blocked | No check covers it, or a decision is open |

- **"Verified" covers the named evidence only.** Other parts of a requirement are in the last column or in the note.
- **Not in the CI:** the live tests (`*LiveTest`) and the device tests (`*AcceptanceTest`, `*DeviceTest`). The CI
  skips the first and only builds the second. The result of a run belongs to the task's record, and CI results to the
  pull request.
- **References.** A Kotlin test is written as class and method. Everything else is a file name, a › and a text of
  that file: a test title, a CI step, a heading or a shared test case. The cases of `sync-push.json` run against the real
  backend and in the Android tests.
- **Records of development run 2** are in [V3_SPEC](V3_SPEC.md#ac-sy-synchronization), under "Android coverage". They are
  older than the migration and restore of this task.
- **3.1.0.** The records and their results are of 3.0.0 and stay as they were run. Where [3.1.0](V3_1_SPEC.md) replaced
  a behavior, the row says so and names the criterion. Tests are named as they are today. These rows claim no run of a
  new or renamed test against the live backend or on a device.

**The check.** `pnpm run infra:staging:validate` reads this file. It fails when an ID is missing, doubled or unknown, when a
status is another word, or when a named test, step or file does not exist. It cannot see whether a test is good or when it
ran. Rows that wait for a run of this task have a marker. The last check before a release commit refuses them:

```bash
node tools/infra/check-acceptance.ts --final
```

## Runs that close this task

| Run | Test or other evidence | Verification status | Outstanding release-stage requirement |
| --- | --- | --- | --- |
| The complete live suite: two simulated devices against the real backend | `LiveScene.kt › The base of the tests that need the live backend`, [record 3](#records-of-this-task): 87 tests passed, none failed or skipped | Verified with a real isolated backend | None |
| The device tests on Android 16 (API 36) | `HarnessSmokeTest.showsSeededTaskFromFake`, [record 6](#records-of-this-task): 466 of 467 passed. The remaining one was corrected and passes since then, [record 7](#records-of-this-task) | Verified on disposable emulators | None |
| The device tests on Android 8 (API 26) | `EditorFocusAcceptanceTest.titleIsFocusedWithTheKeyboardAfterTheAddButtonAndACategory`, [record 6](#records-of-this-task): all 467 passed | Verified on disposable emulators | None |
| The new screens of this task: *Set up sync*, *Restore for your whole account?*, logout during a restore. 3.1.0 replaced *Set up sync* (V3_1 AS5, AS6) | `InitializationTest.unclaimedDataIsAskedAboutAlsoForAnEmptyAccount`, `RestoreScreensTest.aFileIsPreparedShownConfirmedAndStarted`, [record 4](#records-of-this-task) | Verified automatically; Verified on disposable emulators | None |
| An installed version 2 app updated in place, and the way back | `TaskMigrationV16Test.v15RowsKept`, [record 1](#records-of-this-task) | Verified automatically; Verified on disposable emulators | None |

## Acceptance matrix

### AC-MR Monorepo and CI

| Acceptance ID | Requirement | Implementation reference | Test or other evidence | Verification status | Outstanding release-stage requirement |
| --- | --- | --- | --- | --- | --- |
| AC-MR1 | Mobile builds with Gradle alone | `.github/workflows/android-ci.yml` | `android-ci.yml › run: ./gradlew --no-daemon --stacktrace --continue --max-workers=2 '-Dorg.gradle.jvmargs=-Xmx4g -Dfile.encoding=UTF-8' build` | Verified automatically | None |
| AC-MR2 | pnpm workspace; no Nx or Turborepo | `pnpm-workspace.yaml` | `backend-ci.yml › Install the workspace from the lockfile`, `pnpm-workspace.yaml › apps/mobile is a Gradle project and never a workspace member`, no check looks for Nx or Turborepo; neither is in the lockfile | Verified automatically | None |
| AC-MR3 | No imports between applications, checked in CI | `tools/boundaries/check.ts`, `.github/ci/mobile-boundary.sh` | `check.test.ts › 'relative-escape': 'violation'`, `backend-ci.yml › Check application boundaries`, `android-ci.yml › Check that apps/mobile references no other application` | Verified automatically | None |
| AC-MR4 | Only the backend has PostgreSQL drivers or credentials | `tools/boundaries/check.ts` | `check.test.ts › a PostgreSQL URL in another application is flagged`, `check.test.ts › every listed driver or ORM is flagged` | Verified automatically | None |
| AC-MR5 | One OpenAPI document; backend tests fail on a difference | `packages/contracts/openapi/openapi.yaml` | `contract.test.ts › every documented operation is served and answers as documented`, `contract.test.ts › every registered route is documented, and every documented operation is registered` | Verified automatically | None |
| AC-MR6 | Every required check reports on every pull request | `.github/ci/gate.sh` | `run.sh › S1 gate passes: not selected, all skipped`, `run.sh › S8 gate fails: selected job` | Verified automatically | None |
| AC-MR7 | A contract change runs both sides | `.github/ci/changes.sh` | `run.sh › row true true 'S4 shared contracts'`, `PlannerConformanceTest.everyCaseGivesTheServersAnswer` | Verified automatically | None |
| AC-MR8 | One Kordrun configuration; the contracts rule runs the Android tests | `kordrun.config.json`, `apps/mobile/AGENTS.md`, `apps/backend/AGENTS.md`, `packages/contracts/AGENTS.md` | `kordrun.config.json › "commands": ["contracts-lint", "android-host-tests"]`, the check of this table finds this line; nothing else tests it | Verified automatically | None |
| AC-MR9 | Independent versions and tags | `apps/backend/package.json`, `androidApp/build.gradle.kts` | `package.json › "version": "0.1.0"`, `build.gradle.kts › versionName = "3.1.0"`, two separate version fields, `MONOREPO.md › v3.0.0-rc.1` is the approved form of a release tag (D-211); no tag exists yet | Deferred to private staging | The first tag when you approve the first staging candidate ([Runbook B1](STAGING_RUNBOOK.md#b1-choose-the-revision)); `v3.0.0` after [stage F](STAGING_RUNBOOK.md#stage-f-phone-upgrade) |
| AC-MR10 | Android checks follows the changed paths | `.github/ci/changes.sh` | `run.sh › 'S1 docs only'`, `run.sh › 'S2 Android only'`, `run.sh › 'S5 .gitattributes'`, `android-ci.yml › force=true ;;` | Verified automatically | None |
| AC-MR11 | Workflows never cancel each other; Backend checks is required | `.github/workflows/android-ci.yml`, `.github/workflows/backend-ci.yml` | `android-ci.yml › group: ${{ github.workflow }}-`, `backend-ci.yml › group: ${{ github.workflow }}-`, the ruleset is the record of the owner in the specification | Verified automatically | None |

### AC-BE Backend platform

| Acceptance ID | Requirement | Implementation reference | Test or other evidence | Verification status | Outstanding release-stage requirement |
| --- | --- | --- | --- | --- | --- |
| AC-BE1 | One NestJS service, REST under `/v1` | `apps/backend/src/configure-app.ts` | `routes.test.ts › every route except the two probes starts with /v1/` | Verified automatically | None |
| AC-BE2 | The local stack starts with the documented commands | `infrastructure/local/compose.yaml` | `backend-ci.yml › Run the documented local stack commands (infrastructure/local/README.md)` | Verified automatically | None |
| AC-BE3 | Forward-only migrations; fresh equals migrated | `prisma/schema.prisma` | `suite.ts › a fresh schema built from schema.prisma and PostgreSQL planner properties equals the migrated schema`, `migrations.test.ts › no recorded migration has changed (forward-only)`, `backend-ci.yml › Protect migration history against the merge base` | Verified automatically; Verified with a real isolated backend | None |
| AC-BE4 | Fails fast on bad settings; no secret in code, logs or CI | `config/config.ts`, `common/logger.ts` | `main.test.ts › invalid configuration stops the process and names the variables, never their values`, `env-example.test.ts › no other line holds a connection URL or a server address`, `auth-scenarios.ts › HTTP logs contain no credentials, codes or private addresses`, `staging-lib.sh › Redaction: no secret in any log` | Verified automatically; Verified with a real isolated backend; Verified through simulation | None |
| AC-BE5 | Errors are problem documents with stable codes | `common/problem.ts` | `problem.test.ts › field errors are reported in errors[]`, `contract.test.ts › every problem the application emits matches the Problem schema and RequestId` | Verified automatically | None |
| AC-BE6 | Health endpoints; JSON logs with request IDs | `health/health.controller.ts`, `common/http-logger.ts` | `suite.ts › GET /health/ready answers 200, then 503 while the connection is cut, then 200 again after recovery`, `logging.test.ts › every line is JSON; request lines carry requestId and hide headers, query and body` | Verified automatically; Verified with a real isolated backend | None |
| AC-BE7 | CI tests against a real PostgreSQL | `test/integration/suite.ts` | `backend-ci.yml › Run the integration tests (Testcontainers, PostgreSQL 18)` | Verified automatically; Verified with a real isolated backend | None |
| AC-BE8 | Every writer takes the account lock; no pull misses a revision | `database/account-lock.ts` | `sync-concurrency.ts › smoke: a revision > cursor poller during 50 pushes never sees a gap`, `sync-pull-scenarios.ts › AC-BE8: a pull while a writer holds an uncommitted revision`, `sync-pull-scenarios.ts › AC-BE8: pushes interleaved with paged pulls` | Verified with a real isolated backend | None |
| AC-BE9 | The database and Kotlin sort keys alike | `planner/ordering.ts`, `task/SortKeys.kt` | `OrderingConformanceTest.kotlinSortsTheRowsByKeyThenId`, `OrderingConformanceTest.sqliteSortsTheRowsAsKotlinDoes`, `sync-pull-scenarios.ts › snapshot-c-collation-order` | Verified automatically; Verified with a real isolated backend | None |
| AC-BE10 | The shared rule cases pass in TypeScript and Kotlin | `planner/validation.ts`, `sync/rules/InvariantCatalog.kt` | `planner.test.ts › each catalog rule has a rejection or adjustment example`, `PlannerConformanceTest.everyCaseGivesTheServersAnswer`, `PlannerConformanceTest.everyRuleHasACaseThatRuns` | Verified automatically | None |

### AC-AU Accounts and authentication

| Acceptance ID | Requirement | Implementation reference | Test or other evidence | Verification status | Outstanding release-stage requirement |
| --- | --- | --- | --- | --- | --- |
| AC-AU1 | A fresh installation needs an online sign-in; no guest mode. Since 3.1.0 so does a planner from before accounts (V3_1 AC1, D-225) | `account/AccountController.kt`, `sync/bootstrap/BindingCoordinator.kt` | `FirstRunTest.aNewInstallationSignsInAndGetsTheAccount`, `PlannerGateTest.row7UnclaimedTasksJoinWhoeverSignsInAfterReadingSo`, `PlannerGateTest.rows8And9WithoutTheLineNobodyHasAgreedToAnything`, `PlannerGateTest.rows15And16TheOwnersPlannerIsOpenWithoutAnyRequest`, `BootstrapLiveTest.anEmptyAccountGetsTheDefaultCategoriesOnce`, `V3_SPEC.md › Emulators with API 36 and API 26 against a disposable local backend`; an existing planner is kept and opens after the sign-in: `FirstRunTest.anInstallationWithDataStaysAsItIsAndOpensForWhoeverSignsIn` | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [Runbook C5](STAGING_RUNBOOK.md#c5-accounts-mail-and-google) with a real server |
| AC-AU2 | One Google flow registers and signs in; a mailbox challenge grants nothing | `auth/google.ts`, `androidApp/src/main/kotlin/app/dayflow/CredentialManagerGoogle.kt` | `google-scenarios.ts › verified Gmail and Workspace accounts register directly, third-party addresses must prove current ownership`, Google is replaced by a key of the test run | Verified with a real isolated backend; Deferred to private staging | [Runbook C5](STAGING_RUNBOOK.md#c5-accounts-mail-and-google): real Google sign-in |
| AC-AU3 | After sign-in the planner works offline, also after restarts. Since 3.1.0 it closes when the session has ended (V3_1 AC5, AC6) | `sync/SyncEngine.kt` | `FirstRunTest.aBoundInstallationOpensOfflineButNotWithoutItsSession`, `ConnectionLiveTest.anOutageLeavesThePlannerUsableAndEndsByItself`, `V3_SPEC.md › offline use across restarts` | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to physical-device testing | [Smoke test](V3_SMOKE_TEST.md), part 5 |
| AC-AU4 | One account on two devices at once | `auth/sessions.ts` | `auth-scenarios.ts › installation replacement, account isolation, password change, remote and current logout`, `BootstrapLiveTest.aNewDeviceShowsTheAccountAndNothingElse`, `BootstrapLiveTest.twoNewDevicesAtOnceMakeSixCategories` | Verified with a real isolated backend; Deferred to private staging | [D2](#d2-two-devices) |
| AC-AU5 | A password registration waits for its code | `auth/challenges.ts` | `auth-scenarios.ts › invitation, normalization, password boundaries and verification before binding`, `AccountControllerTest.registrationSignsInOnlyWithTheVerifiedCode` | Verified automatically; Verified with a real isolated backend; Deferred to private staging | [Runbook C5](STAGING_RUNBOOK.md#c5-accounts-mail-and-google): real mail |
| AC-AU6 | A password reset ends the other sessions | `auth/auth.service.ts` | `auth-scenarios.ts › password reset is single-use, time-bound, and revokes sessions including concurrent sign-ins` | Verified with a real isolated backend; Deferred to private staging | [Runbook C5](STAGING_RUNBOOK.md#c5-accounts-mail-and-google) |
| AC-AU7 | Rules for new Google accounts, mailbox proof and linking | `auth/google.ts`, `auth/registration-policy.ts` | `google-scenarios.ts › verified Gmail and Workspace accounts register directly, third-party addresses must prove current ownership`, `google-scenarios.ts › authoritative addresses link to a verified account and replace a pending registration safely`, `google-scenarios.ts › password-first link requires matching email, proof and session` | Verified with a real isolated backend; Deferred to private staging | [Runbook C5](STAGING_RUNBOOK.md#c5-accounts-mail-and-google): real Google sign-in |
| AC-AU8 | No takeover before registration; a discarded pending account touches no bound device | `auth/auth.service.ts` | `google-scenarios.ts › concurrent password registration cannot transfer a mailbox proof to a password identity`, `google-scenarios.ts › a newer account or a pending deletion cannot be overwritten by an outstanding Google proof`, `google-scenarios.ts › authoritative addresses link to a verified account and replace a pending registration safely` | Verified with a real isolated backend | None |
| AC-AU9 | Opaque sessions: renewed by use, at most one year, revocable | `auth/sessions.ts` | `auth-scenarios.ts › sessions renew once per day under concurrency, expire when idle and stop at one year`, `sync-scenarios.ts › sessions: unknown, revoked and expired tokens are 401 session_revoked` | Verified with a real isolated backend; Verified through simulation | None |
| AC-AU10 | The token is encrypted by the Keystore and never logged | `account/AndroidCredentialStore.kt`, `account/KeystoreTokenCipher.kt` | `AndroidCredentialStoreTest.aSavedSessionReturnsAfterARestartAndIsNotReadableOnDisk`, `CredentialStoreDeviceTest.aSavedSessionIsReadBackByAnotherProcessAndIsNotReadableInTheFiles`, `CredentialStoreDeviceTest.theKeyCannotBeExportedAndEveryWriteHasItsOwnIv`, `KtorAccountOperationsTest.noTextShowsACredential` | Verified automatically; Verified on disposable emulators | None |
| AC-AU11 | A revoked session pauses sync; the same account resumes | `sync/SyncEngine.kt` | `SessionLiveTest.workWaitsForTheSameAccountOnly`, `ConnectionLiveTest.workWaitsThroughAnExpiredAndARevokedSession`, `V3_SPEC.md › Emulators with API 36 and API 26 against a disposable local backend` | Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D2](#d2-two-devices) |
| AC-AU12 | Logout warns, then removes everything of the account | `account/AndroidAccountWipe.kt`, `sync/ui/LogoutSheet.kt` | `LogoutTest.itSyncsAsksAndThenRemoves`, `LogoutSheetTest.offlineItAsksWithTheReasonAndCanTryAgain`, `AccountWipeTest.afterwardsTheDeviceIsAsNew`, `AccountWipeTest.anExportedFileStaysAndCanBeRestored`, `LogoutDuringRestoreTest.theAccountIsAskedAboutAnOpenCommit`, `AccountLiveTest.aLogoutWithWaitingWorkAsksFirst`, `AccountLiveTest.theNextAccountSeesNothingOfTheFirst`, `RestoreLiveTest.aLogoutEndsTheRestoreFirst`, [record 4](#records-of-this-task): logout during an upload and during a restore | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D2](#d2-two-devices) |
| AC-AU13 | Another account needs a logout first | `account/AccountController.kt` | `AccountControllerTest.anotherAccountIsRefusedByItsIdUntilSignOut`, `SecondAccountTest.aLogoutAndASignInToAnotherAccount`, `SessionLiveTest.workWaitsForTheSameAccountOnly` | Verified automatically; Verified with a real isolated backend | None |
| AC-AU14 | Deletion: proof, all sessions end, purge after 30 days, export first | `auth/purge.ts`, `account/ui/AccountPages.kt` | `AccountPagesTest.nothingIsRequestedBeforeWhatWaitsWasShown`, `AccountPagesTest.aConfirmedDeletionRemovesTheData`, `google-scenarios.ts › at 30 days purge wins`, `SessionLiveTest.aDeletionIsRequestedHereAndTakenBackThere`, `SessionLiveTest.aRevokedSessionADeletionAndAPurgeAreNotTheSame`, `V3_SPEC.md › Emulators with API 36 and API 26 against a disposable local backend` | Verified automatically; Verified with a real isolated backend; Verified through simulation; Verified on disposable emulators; Deferred to private staging | [D2](#d2-two-devices) |
| AC-AU15 | Without an invitation nobody registers | `auth/registration-policy.ts` | `auth-scenarios.ts › invitation, normalization, password boundaries and verification before binding`, `google-scenarios.ts › verified Gmail and Workspace accounts register directly, third-party addresses must prove current ownership` | Verified with a real isolated backend; Deferred to private staging | [Runbook C5](STAGING_RUNBOOK.md#c5-accounts-mail-and-google) |
| AC-AU16 | Limits for codes, attempts and addresses | `auth/challenges.ts`, `auth/rate.guard.ts` | `auth-scenarios.ts › concurrent registration and resend share rolling hourly and daily budgets`, `auth-scenarios.ts › five wrong attempts exhaust one code, fifteen lock the flow with one notice for a full day`, `auth-scenarios.ts › socket IP limits ignore forged forwarding headers and reset after one minute` | Verified with a real isolated backend; Verified through simulation | None |
| AC-AU17 | Google sign-in works in `app.dayflow.dev`, later in `app.dayflow` | `devRelease/kotlin/app/dayflow/GoogleIdentity.kt` | none: the tests use a stand-in for Google | Deferred to private staging; Deferred to physical-device testing | [Runbook C5](STAGING_RUNBOOK.md#c5-accounts-mail-and-google) for the development app; [Runbook E6](STAGING_RUNBOOK.md#e6-the-new-apk-on-an-emulator) (run 2 of the emulator check) and [Smoke test](V3_SMOKE_TEST.md), check 23, for the everyday app |
| AC-AU18 | The library spike has a result for each of six criteria | `auth/auth.module.ts` | `AUTHENTICATION.md › 1. Hash at rest`, `AUTHENTICATION.md › 6. Prisma ESM`, recorded once, on 2026-12-19; four criteria failed, so the exit path was taken | Verified with a real isolated backend | None |

### AC-SY Synchronization

| Acceptance ID | Requirement | Implementation reference | Test or other evidence | Verification status | Outstanding release-stage requirement |
| --- | --- | --- | --- | --- | --- |
| AC-SY1 | The planner uses Room only; a broken sync blocks nothing | `data/TaskRepository.kt`, `sync/SyncEngine.kt` | `FirstRunTest.aBoundInstallationOpensOfflineButNotWithoutItsSession`, `ConnectionLiveTest.anOutageLeavesThePlannerUsableAndEndsByItself`, `V3_SPEC.md › offline use across restarts` | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators | None |
| AC-SY2 | A change, its entries and images commit together or not at all | `data/PlannerWriter.kt`, `data/SyncSchema.kt` | `SyncCaptureTest.theChangeAndItsEntriesRollBackTogether`, `DataEpochWriteCheckTest.everyRepositoryRejectsAStaleWriteAndWritesNothing` | Verified automatically | None |
| AC-SY3 | A repeated push changes nothing and answers the same for 180 days | `sync/idempotency.ts` | `sync-scenarios.ts › F002: a lost acknowledgement is answered by a byte-identical replay`, `sync-scenarios.ts › AC-SY3: idempotency expires after exactly the retention period`, `sync-push.json › A lost acknowledgement: the same batch replays the original response and changes nothing` | Verified with a real isolated backend; Verified through simulation | None |
| AC-SY4 | Interrupted pushes and pulls go on; a crash loses nothing | `sync/SyncRun.kt`, `sync/pull/PullStager.kt` | `ConnectionLiveTest.aLostAnswerIsAskedForAgainWithTheSameBytes`, `ConnectionLiveTest.aRestartDuringAPushSendsTheSameBatchAgain`, `ConnectionLiveTest.aRestartDuringAPullGoesOnWithTheNextPage`, `BootstrapLiveTest.aRestartAnywhereInTheDownloadGoesOn` | Verified with a real isolated backend; Deferred to physical-device testing | [Smoke test](V3_SMOKE_TEST.md), check 40 |
| AC-SY5 | Deletes arrive; a device past the retention resets and keeps its work | `sync/retention.service.ts`, `sync/bootstrap/Bootstrapper.kt` | `ResetLiveTest.aDeviceThatWasAwayTooLongStartsAgainAndKeepsItsWork`, `sync-retention-scenarios.ts › retention boundary: one ms before and exactly at the cutoff keep everything`, `sync-retention-scenarios.ts › retention removed batch: a replay after removal is 409 resetRequired` | Verified with a real isolated backend; Verified through simulation; Deferred to private staging | [Past the retention](#past-the-retention), on a disposable backend, never on staging |
| AC-SY6 | Background sync, *Sync now*, and a status with counts and errors. 3.1.0 removed *Sync now* and the status; sync runs by itself (V3_1 AS1, AS2) | `androidApp/src/main/kotlin/app/dayflow/SyncWorker.kt`, `sync/SyncStatus.kt` | `SyncEngineTest.syncNowFollowsAnAutomaticRun`, `SyncStatusTest.theCountsAreShownWithEveryStatus`, `AttentionTest.onlyAnUpdateIsWorthABannerOfAllThatCanKeepADeviceBehind`, `VisibleTextTest.noTextSpeaksOfTheMachinery`, `V3_SPEC.md › the scheduled WorkManager jobs`, the hourly job was started by hand, never seen by itself | Verified automatically; Verified on disposable emulators; Deferred to physical-device testing | [Smoke test](V3_SMOKE_TEST.md), check 41 |
| AC-SY7 | An old app works offline and harms nothing | `sync/RetryPolicy.kt`, `sync/protocol.ts` | `ConnectionLiveTest.anOldProtocolKeepsTheQueueAndAsksAgainAfterSixHours`, `SyncRetryTest.anUnsupportedProtocolIsCheckedAgainOnEveryChance`, `sync-push.json › A protocol below the supported range is 426 and nothing is written` | Verified automatically; Verified with a real isolated backend; Verified through simulation | None |
| AC-SY8 | No device clock decides; a conflict shows both values | `sync/merge.ts`, `sync/ui/ConflictsScreen.kt` | `sync-merge.test.ts › AC-SY8: no clock input exists`, `OperationResultTest.aConflictKeepsBothValuesOfItsUnit`, `PlannedDayLiveTest.theDeviceThatClearsTheDaySyncsFirst` | Verified automatically; Verified with a real isolated backend | None |
| AC-SY9 | Two devices that generate a day make one row | `data/OccurrenceIds.kt` | `SeriesLiveTest.bothDevicesGenerateTheSameDays`, `GeneratedIdsTest.twoFilesFromOneSnapshotGenerateTheSameRows`, `sync-push.json › The same generated occurrence from two devices is created once and its items are a noop` | Verified automatically; Verified with a real isolated backend | None |
| AC-SY10 | A deleted day never returns untouched | `data/OccurrenceIds.kt`, `planner/domain.ts` | `sync-push.json › A deleted generated occurrence does not reappear`, `DeleteLiveTest.aDeletedOccurrenceAgainstAnEdit`, `TaskOccurrenceGenerationTest.deletedOccurrenceIsNeverGeneratedAgain`, `OutboxCutoffTest.untouchedOccurrencesAreGeneratedFromTheRestoredSeries`, `BatchLiveTest.aDayDeletedBeforeTheRetentionDoesNotComeBack` | Verified automatically; Verified with a real isolated backend; Verified through simulation; Deferred to private staging | [Past the retention](#past-the-retention) |
| AC-SY11 | Default categories never overwrite the account; an empty account gets them | `sync/bootstrap/Bootstrapper.kt`, `data/CategorySeed.kt` | `BootstrapLiveTest.anEmptyAccountGetsTheDefaultCategoriesOnce`, `BootstrapLiveTest.aNewDeviceShowsTheAccountAndNothingElse`, `FirstBootstrapTest.anAccountWithDataReplacesTheDefaults` | Verified automatically; Verified with a real isolated backend | None |
| AC-SY12 | An editor writes only what changed, and asks when both changed it | `task/EditorMerge.kt`, `planner/EditorConflictPrompt.kt` | `EditorMergeRepositoryTest.everyUnitChangedElsewhereSurvivesASaveOfAnyOther`, `EditorMergeRepositoryTest.everyUnitChangedOnBothSidesAsksAndTakesTheAnswerWhole`, `WeeklyPlannerEditorConflictTest.aDeletedTaskOffersTheKeptDraftAsANewTask`, `EditorConflictAcceptanceTest.aSubtaskAddedElsewhereStays`, `EditorConflictAcceptanceTest.aTaskDeletedElsewhereIsSavedAsANewOne` | Verified automatically; Verified on disposable emulators | None |
| AC-SY13 | Moves of different rows converge; the same row asks; a move writes one row | `task/SortKeys.kt` | `SubtaskLiveTest.differentRowsThatMoveConvergeWithoutAQuestion`, `SubtaskLiveTest.theSameRowMovedTwiceAsksOnTheSecondDevice`, `SortKeyWritesTest.aSubtaskMoveWritesTheRowTheUserMoved`, `SortKeyWritesTest.aListItemMoveWritesOneRowAndADeleteOnlyItsOwn` | Verified automatically; Verified with a real isolated backend | None |
| AC-SY14 | A change of a series applies whole or offers *Apply again* | `sync/conflict/ChangeReplay.kt` | `GroupResultTest.aChangedChainTakesTheServersAndKeepsTheIntent`, `SeriesLiveTest.aSeriesThatMovedMeanwhileIsAsked`, `ApplyAgainTest.seriesSplit` | Verified automatically; Verified with a real isolated backend | None |
| AC-SY15 | Tasks of a deleted category move to its replacement, with a notice | `planner/references.ts`, `sync/rules/References.kt` | `DeleteLiveTest.aDeletedCategoryAgainstANewTaskInIt`, `RemovedReferenceTest.rowsMoveToTheEndOfTheChainWithOneNotice`, `RemovedReferenceTest.aChainThatEndsAtNothingEndsAtTheFirstCategory`, `sync-push.json › A category delete with a replacement leaves no task or series pointing at the deleted category` | Verified automatically; Verified with a real isolated backend | None |
| AC-SY16 | A link to a deleted goal is cleared, with a notice | `planner/references.ts` | `DeleteLiveTest.aDeletedGoalAgainstANewLink`, `RemovedReferenceTest.aRemovedGoalLeavesItsTasksUnlinked`, `sync-push.json › M16: a goal delete group clears the links of tasks the device never saw` | Verified automatically; Verified with a real isolated backend | None |
| AC-SY17 | A list item planned twice: one link, one task without | `sync/push/AnswerPlan.kt` | `sync-push.json › M17: a schedule group whose list item is linked to another live task saves the task and answers link_taken`, `OperationResultTest.aTakenLinkStaysWithTheFirst`, `GroupResultTest.aScheduledItemThatIsTakenLeavesATaskWithoutLink` | Verified automatically; Verified with a real isolated backend | None |
| AC-SY18 | Completion stays consistent; *Complete all* is one change | `data/TaskCompletionWriter.kt` | `CompletionLiveTest.aCompletionOnBothDevicesIsOne`, `CompletionLiveTest.aCompletionAgainstAReopenIsANoticeWithTheOppositeAction`, `sync-push.json › Complete all is one group` | Verified automatically; Verified with a real isolated backend | None |
| AC-SY19 | Reminders use local time; a completion elsewhere cancels them | `reminder/ReminderReconciler.kt` | `CompletionLiveTest.aReminderKeepsItsLocalTimeInAnotherZone`, `CompletionLiveTest.aCompletionElsewhereEndsTheReminder`, `ReminderReconcilerTest.aTimeZoneChangeReschedulesToTheSameWallClockTime`, `V3_SPEC.md › a reminder in another time zone and its cancellation by a completion elsewhere` | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to physical-device testing | [Smoke test](V3_SMOKE_TEST.md), checks 22 and 43 |
| AC-SY20 | Device-local data is never sent | `sync/SyncModel.kt`, `migration/document.ts` | `SyncStatementsTest.theDefinitionListEqualsTheContract`, `OutboxReplayTest.tablesOfThisDeviceStay`, `migration-document.test.ts › AC-MG18: a device-local section is device_local_section` | Verified automatically | None |
| AC-SY21 | Replaced data resets the screens; a reset of the same account keeps them | `data/DataEpoch.kt` | `PlannerDuringResetTest.aSavedEditIsRepeatedOnceOnTheCurrentRow`, `PlannerDuringResetTest.aSecondRefusalSaysSoAndRetryWorks`, `PlannerDuringResetTest.afterAWipeTheScreensStartAgainAndARefusedWriteStaysRefused`, `PlannerDuringResetTest.afterAFirstDownloadTheScreensStartAgain`, `UnsavedWorkTest.formsWithChangesStayOverTheFirstDownload` | Verified automatically | None |
| AC-SY22 | A write without context fails while capture is on | `data/PlannerWriter.kt` | `SyncCaptureTest.aWriteWithoutAContextAbortsItsTransaction`, `WriteHelperGateTest.noRepositoryWritesOutsideAHelperLambda`, `WriteHelperGateTest.theScanFlagsOnlyAnUnguardedWrite` | Verified automatically | None |
| AC-SY23 | No REPLACE on synchronized tables; only SQLite 3.18 features | `data/SyncSchema.kt` | `SyncStatementsTest.noStatementOnASynchronizedTableHasAConflictClause`, `SyncStatementsTest.everyStatementRunsOnSqlite318`, `SyncCaptureDeviceTest.aVersion15FileUpgradesAndCaptures` | Verified automatically; Verified on disposable emulators | None |
| AC-SY24 | Triggers, columns and units match the protocol on every database | `data/SyncSchema.kt` | `SyncStatementsTest.theDefinitionListEqualsTheContract`, `TaskMigrationV16Test.sameTriggers`, `SyncCaptureTest.imagesHoldEveryCapturedAndCreateOnlyColumn` | Verified automatically | None |
| AC-SY25 | After an account replace, old devices reset and replay | `sync/bootstrap/OutboxReplay.kt`, `migration/modes.ts` | `ResetLiveTest.anotherDataGenerationStartsAgainAndKeepsTheWork`, `OutboxReplayTest.childrenCreatedUnderAMissingParentJoinItsEntry`, `OutboxReplayTest.occurrencesOfAMissingSeriesJoinItsEntryAsSingleTasks`, `OutboxReplayTest.aDeleteOfAGeneratedIdIsStillSent`, `migration-scenarios.ts › replace: replaced tombstones, restored IDs`, `sync-scenarios.ts › F002: a record of another data generation is answered 409 resetRequired, not replayed`, `RestoreLiveTest.twoDevicesKeepTheirWorkAroundARestore` | Verified automatically; Verified with a real isolated backend; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) |
| AC-SY26 | A partial pull is never visible; local writes meanwhile survive | `sync/pull/PullApplier.kt` | `PullApplierTest.anIncompletePullIsNotApplied`, `PullApplierTest.aGroupMemberThatChangedAgainArrivesWithTheNextRun`, `PulledConflictTest.editsMadeBetweenTwoPagesSurvive`, `ConnectionLiveTest.aRestartDuringAPullGoesOnWithTheNextPage` | Verified automatically; Verified with a real isolated backend | None |
| AC-SY27 | A delete against an edit, in both directions (M26, M27) | `sync/push/ResultApplier.kt`, `sync/rows/ServerRowWriter.kt` | `OperationResultTest.aDeleteOfAChangedRowBringsItBack`, `PulledConflictTest.anEditOfADeletedRowBecomesAnEntry`, `RowChoicesTest.aDeletedTaskComesBackWithNewIds`, `DeleteLiveTest.aDeletedTaskAgainstAChangedSubtask` | Verified automatically; Verified with a real isolated backend | None |
| AC-SY28 | Two rows for one day, or one category name twice (M28, M29) | `sync/rows/ServerRowWriter.kt` | `UniqueValueTest.aTouchedOccurrenceIsDetachedAsTheUsersOwnChange`, `OperationResultTest.aTouchedOccurrenceWithATakenDateBecomesATaskOfItsOwn`, `OperationResultTest.aTakenCategoryNameIsNumbered`, `sync-push.json › Two recurring occurrences with one natural key` | Verified automatically; Verified with a real isolated backend | None |
| AC-SY29 | `generated_through` only advances | `planner/domain.ts` | `sync-push.json › Concurrent generated_through advances merge by max and a lower value is a noop`, `PulledConflictTest.generatedThroughOnlyAdvances`, `GeneratedIdsTest.theHighWaterMarkNeverMovesBack` | Verified automatically; Verified with a real isolated backend | None |
| AC-SY30 | Images are stored with the write; no push reads the live tables | `sync/push/RoomBatchBuilder.kt` | `WorkedExamplesTest.example1CreateUpdateAndDeleteAcrossThreeBatches`, `WorkedExamplesTest.example2TheRowIsGoneBeforeTheFirstBuild`, `WorkedExamplesTest.example3TheCreateHasNoValuesOfLaterBatches`, `BatchBuilderTest.noStatementOfTheBuilderReadsAPlannerTable` | Verified automatically | None |
| AC-SY31 | Groups and frozen batches stay whole; one open batch; retries are identical | `sync/push/BatchCoalescer.kt`, `sync/push/BatchBuilder.kt` | `BatchCoalescerTest.aGroupIsNeverFoldedAndNothingFoldsAcrossIt`, `BatchCoalescerTest.aBatchIsCutBeforeADeleteOfACreateItCannotFoldWith`, `BatchBuilderTest.aFrozenBatchStaysTheSameAfterLaterWritesAndARestart`, `WorkedExamplesTest.example6NothingIsBuiltWhileABatchIsUnanswered`, `OutboxReplayTest.aPendingDeleteKeepsItsBase`, `BatchBuilderTest.aPullDoesNotMoveTheBaseOfADelete`, `ConnectionLiveTest.aLostAnswerIsAskedForAgainWithTheSameBytes`, `BatchLiveTest.aRowCreatedAndDeletedInDifferentBatchesStaysAway` | Verified automatically; Verified with a real isolated backend | None |
| AC-SY32 | Generated IDs across batches: a deleted day stays deleted | `sync/push/BatchCoalescer.kt` | `WorkedExamplesTest.example5ADeletedOccurrenceFollowsTheAnswerToItsCreate`, `WorkedExamplesTest.example8AnOccurrenceIsCutTooButItsCopiedItemIsNot`, `OperationResultTest.anOccurrenceTheServerIsPastButTheUserChangedSinceIsKept`, `sync-push.json › A null-base delete of an unknown ID writes a tombstone and a later create of that ID is rejected deleted` | Verified automatically; Verified with a real isolated backend | None |
| AC-SY33 | Columns of one unit travel and merge as one value | `sync/rules/MergeUnits.kt`, `sync/merge.ts` | `SyncMergeConformanceTest.theUnitsAreTheCatalogs`, `SyncStatementsTest.theDefinitionListEqualsTheContract`, `sync-push.json › One op with a conflicting unit and a free unit applies the free one`, `sync-push.json › Different fields of one task from two devices both apply` | Verified automatically; Verified with a real isolated backend | None |
| AC-SY34 | The server refuses a merge that breaks a rule; the planned-day example in both orders | `planner/validation.ts`, `sync/conflict/ConflictDetails.kt` | `PlannedDayLiveTest.theDeviceThatClearsTheDaySyncsFirst`, `PlannedDayLiveTest.theDeviceThatChangesTheTimeSyncsFirst`, `sync-push.json › Monday 10:00: a cleared day then a moved time conflicts and applies no part of the unit`, `sync-push.json › An unrelated edit beside an untouched legacy planned day applies`, `TwoVersionsTest.keepMineMakesTheWholeChangeAgainWhenItFitsNow`, `V3_SPEC.md › the planned-day conflict in both orders` | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D2](#d2-two-devices) |

### AC-MG Migration and backup

What the specification left open was chosen as P-101 (moving existing data) and P-102 (restoring into an account) in
[DECISIONS](DECISIONS.md#proposed-defaults-for-review), approved as D-213 and D-214.

| Acceptance ID | Requirement | Implementation reference | Test or other evidence | Verification status | Outstanding release-stage requirement |
| --- | --- | --- | --- | --- | --- |
| AC-MG1 | Schema 14 to 15 keeps rows, IDs and order | `data/Migration14To15.kt` | `TaskMigrationV15Test.v14RowsKept`, `TaskMigrationV15Test.orderKept`, `TaskMigrationV15Test.sameSchemaAsFresh`, `DATA_MODEL.md › an installed v14 everyday build with 43 tasks, 47 subtasks, 9 categories, 3 series and an unsaved draft was upgraded in place` | Verified automatically; Verified on disposable emulators | None |
| AC-MG2 | The first upload is one consistent moment with the same IDs | `sync/migration/RoomMigrations.kt`, `migration/upload.service.ts` | `SnapshotTransactionTest.bothFilesAreThePlannerOfTheMoment`, `SnapshotTransactionTest.nothingFallsBetweenTheFilesAndTheOutbox`, `migration-scenarios.ts › initial: an empty account gets every row with unchanged IDs at one revision`, `MigrationLiveTest.anEmptyAccountGetsThePlannerAndWhatIsDoneMeanwhile`, [record 4](#records-of-this-task) | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) |
| AC-MG3 | An account with data needs a choice; neither loses data without a backup. Since 3.1.0 tasks whose owner is clear are combined without a choice, and otherwise one question asks whose they are (V3_1 AS6) | `account/ui/OwnerPages.kt`, `sync/migration/MergeEntries.kt` | `InitializationTest.theOwnersDataIsAddedToAUsedAccount`, `InitializationTest.unclaimedDataIsAskedAboutAlsoForAnEmptyAccount`, `InitializationTest.theAccountsDataTakesThePlaceOfUnclaimedData`, `MigrationRunnerTest.accountDataReplacesThisDevicesData`, `MigrationRunnerTest.anAccountThatIsNotEmptyAnyMoreIsMergedWith`, `MergeEntriesTest.eachDifferenceIsAskedOnce`, `migration-scenarios.ts › merge: same ID equal or different, Deleted conflict with children`, `MigrationLiveTest.aUsedAccountAndThisPlannerAreCombined`, `MigrationLiveTest.theAccountsDataTakesThePlaceOfThisDevices`, [record 4](#records-of-this-task) | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) |
| AC-MG4 | An interrupted upload goes on without duplicates | `sync/migration/MigrationRunner.kt`, `sync/migration/UploadSession.kt` | `MigrationRunnerTest.anUploadGoesOnAfterAnyInterruption`, `MigrationRunnerTest.anExpiredSessionIsOpenedAgain`, `migration-scenarios.ts › chunks: interrupted, resumed, duplicated and replaced chunks`, `MigrationLiveTest.everyLostAnswerIsAskedForAgain`, [record 4](#records-of-this-task): the app was killed at the last step | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) |
| AC-MG5 | You confirm the account and the counts before the upload. 3.1.0 replaced the confirmation: tasks whose owner is clear are added by themselves, and otherwise one question is asked first (V3_1 AS5) | `account/ui/OwnerPages.kt`, `sync/migration/MigrationRunner.kt` | `InitializationTest.theOwnersDataGoesIntoAnEmptyAccount`, `InitializationTest.unclaimedDataIsAskedAboutAlsoForAnEmptyAccount`, `BindingCoordinatorTest.whoeverAgreedAtTheSignInIsTheOwner`, [record 4](#records-of-this-task) | Verified automatically; Verified on disposable emulators; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) |
| AC-MG6 | A format 3 backup is written, and exported or skipped, before the upload. Since 3.1.0 a private backup, format 4, is written first and no export is asked for; it can be exported under *Backup and restore* (V3_1 AS5) | `sync/migration/MigrationFiles.kt` | `MigrationRunnerTest.anEmptyAccountGetsEverything`, `MigrationRunnerTest.aFailedExportChangesNothing`, `AccountDataViewModelTest.theSavedCopyCanBeExportedFromTheBackupPage`, `MigrationLiveTest.theAccountsDataTakesThePlaceOfThisDevices`, [record 4](#records-of-this-task): export left, skipped and saved | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) |
| AC-MG7 | Formats 1 to 3 restore; the fixtures are unchanged. 3.1.0 adds format 4 | `backup/BackupUpgrade.kt`, `backup/BackupCodec.kt` | `BackupV4FixtureTest.theCommittedFixtureDecodesValidatesAndRestoresLosslessly`, `LegacyV1FixtureCompatibilityTest.theCommittedFixtureBytesArePinned`, `BackupV2FixtureTest.theCommittedFixtureDecodesValidatesAndRestoresRowForRow`, `BackupV3FixtureTest.theCommittedFixtureDecodesValidatesAndRestoresLosslessly`, `RestoreRunnerTest.filesOfEveryFormatCanBeRestored`, [record 4](#records-of-this-task): a file of format 3 on a device; formats 1 and 2 only in tests | Verified automatically; Verified on disposable emulators; Deferred to physical-device testing | [Runbook F2](STAGING_RUNBOOK.md#f2-prove-that-the-export-can-be-restored): your own export |
| AC-MG8 | Account replace with a journal: resumes, commits once, drops earlier changes | `sync/restore/ReplaceJournal.kt`, `sync/restore/RestoreRunner.kt` | `RestoreRunnerTest.aBackupReplacesTheAccountAndThisDevice`, `RestoreRunnerTest.aLostAnswerToTheCommitIsAskedForAgain`, `RestoreScreensTest.aFileIsPreparedShownConfirmedAndStarted`, `migration-scenarios.ts › replace: replaced tombstones, restored IDs`, `RestoreLiveTest.twoDevicesKeepTheirWorkAroundARestore`, `RestoreLiveTest.aRestartAnywhereInARestoreGoesOn`, [record 4](#records-of-this-task) | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) |
| AC-MG9 | An export while signed in is unchanged and holds nothing of the account | `data/RoomBackupStore.kt` | `AccountRestoreGuardTest.exportWorksAndRestoreIsExplainedWhileCaptureIsOn`, `BackupInventoryTest.aBackupIgnoresTheSyncTablesAndARestoreClearsTheDraftBaseline`, `SyncRuntimeStoreTest.aBackupDoesNotHoldIt` | Verified automatically | None |
| AC-MG10 | Schema 15 to 16 keeps rows and leaves capture off | `data/SyncSchema.kt` | `TaskMigrationV16Test.v15RowsKept`, `TaskMigrationV16Test.captureIsOff`, `TaskMigrationV16Test.sameTriggers`, `SyncCaptureDeviceTest.aVersion15FileUpgradesAndCaptures`, [record 1](#records-of-this-task): from 14 to 16 in one step | Verified automatically; Verified on disposable emulators | None |
| AC-MG11 | A device without data of its own starts without questions | `sync/bootstrap/BindingCoordinator.kt` | `BindingCoordinatorTest.aSessionBindsAnInstallationWithoutData`, `BindingCoordinatorTest.anyRowOfTheUserAloneMakesAnInstallationNotFresh`, `FirstRunTest.anEmptyAccountGetsTheDefaults`, `BootstrapLiveTest.anEmptyAccountGetsTheDefaultCategoriesOnce` | Verified automatically; Verified with a real isolated backend | None |
| AC-MG12 | The way back to v2 is documented and rehearsed once | `docs/STAGING_RUNBOOK.md`, `docs/V3_ACTIVATION.md` | `STAGING_RUNBOOK.md › ### G3. The app on the phone`, `V3_ACTIVATION.md › ## Rollback`, [record 1](#records-of-this-task): rehearsed with the offline build | Verified on disposable emulators; Deferred to private staging | [Runbook E6](STAGING_RUNBOOK.md#e6-the-new-apk-on-an-emulator): run 2 of the emulator check, with the activated build |
| AC-MG13 | Changes during the upload follow it; a cancel before the commit changes nothing. 3.1.0 has no button to cancel a set-up; *Log out* leaves it (V3_1 AS1) | `sync/migration/MigrationRunner.kt` | `MigrationRunnerTest.changesDuringTheUploadAreSentAfterIt`, `SignOutDuringMigrationTest.beforeTheCommitNothingIsInTheAccount`, `MigrationRunnerTest.aCancelledOpenCommitAsksTheServer`, `MigrationLiveTest.anEmptyAccountGetsThePlannerAndWhatIsDoneMeanwhile`, `MigrationLiveTest.theServerDecidesAboutALateCancellation`, [record 4](#records-of-this-task) | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) |
| AC-MG14 | Changes after a restore was confirmed come on top; earlier ones go | `sync/bootstrap/RestoreCutoff.kt`, `sync/bootstrap/OutboxReplay.kt` | `RestoreRunnerTest.changesAfterTheConfirmationComeOnTop`, `RestoreRunnerTest.aChangeOfAGivenUpValueIsAsked`, `OutboxCutoffTest.anOccurrenceThatTheRestoredSeriesDoesNotHaveBecomesOneEntry`, `OutboxCutoffTest.untouchedOccurrencesAreGeneratedFromTheRestoredSeries`, `OutboxCutoffTest.aDeleteAfterTheConfirmationAppliesToTheRestoredRow`, `RestoreLiveTest.twoDevicesKeepTheirWorkAroundARestore`, [record 4](#records-of-this-task): one added task | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) |
| AC-MG15 | The planner stays usable; every phase resumes; the account settles a late cancel | `sync/restore/RestoreRunner.kt` | `RestoreRunnerTest.aRestartWithoutAConnectionLeavesThePlannerUsableInEveryPhase`, `RestoreRunnerTest.beforeTheCommitTheUserCancelsHere`, `RestoreRunnerTest.afterTheCommitTheAccountDecidesAboutACancel`, `RestoreRunnerTest.aRefusedBackupChangesNothing`, `migration-scenarios.ts › concurrency: commit and abort queued on the account lock resolve in arrival order, both ways`, `RestoreLiveTest.aRestartAnywhereInARestoreGoesOn`, `RestoreLiveTest.theAccountDecidesAboutALateCancellation`, [record 4](#records-of-this-task) | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) |
| AC-MG16 | The local phase is one transaction, replaces nothing that is not stored and keeps what you changed meanwhile | `sync/restore/LocalPhase.kt`, `sync/restore/DeviceSections.kt`, `backup/UnsavedWork.kt` | `RestoreRunnerTest.partsOfThisDeviceThatChangedSinceStay`, `RestoreRunnerTest.aWriteThatTheRestoreRefusesIsReported`, `AccountRestoreDraftTest.theRestoredDraftReopens`; nothing is replaced while text or a write is not stored: `UnsavedWorkTest.whatWasTypedJustBeforeIsStoredAndStays`, `UnsavedWorkTest.aDraftThatCannotBeStoredIsNotReplaced`, `UnsavedWorkTest.aDraftThatTakesTooLongIsNotReplaced`, `UnsavedWorkTest.aWriteThatTakesTooLongIsWaitedFor`, `UnsavedWorkTest.whatIsTypedJustBeforeTheTransactionStopsIt`, `UnsavedWorkTest.aRestartGoesOnWithWhatWasStored`, `UnsavedWorkTest.aLostAnswerAndAFailingDraftNeverSendTheBackupTwice`, `UnsavedWorkTest.accountDataDoesNotReplaceADraftThatCannotBeStored`, `UnsavedWorkTest.aFormWithChangesHoldsTheRestoreBackUntilItIsClosed`, `LogoutDuringRestoreTest.aRestoreThatWaitsForTheLastChangeCanBeLeft`, `BackupRestoreAcceptanceTest.aRestoreThatClosesAnOpenTaskShowsItsResult`, `BackupRestoreAcceptanceTest.aRestoreThatReplacesNothingKeepsAFormWithChanges`, [record 7](#records-of-this-task); no test names the delivered reminder marks, [record 4](#records-of-this-task): a delivered reminder was not shown again | Verified automatically; Verified on disposable emulators | None |
| AC-MG17 | Killed after the server replace, original file gone: the restore completes | `sync/restore/RestorePayload.kt` | `RestoreLiveTest.aRestartAnywhereInARestoreGoesOn`, `RestoreRunnerTest.partsOfThisDeviceThatChangedSinceStay`, [record 4](#records-of-this-task): file deleted, app killed twice, the live test compares only synchronized data; that the draft, the collapsed categories and *Show completed* come from the private copy is shown by the host test, with a simulated server and without a kill | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore), and look at those three after the kill |
| AC-MG18 | The private copy: whole, verified, with a check of the space, and cleaned up | `sync/restore/RestorePayload.kt`, `backup/AndroidPrivateDirectory.kt` | `AndroidPrivateDirectoryTest.aDirectoryIsPublishedWholeAndOnce`, `RestoreRunnerTest.preparingChangesNothingAndNeedsAFreeAccount`, `RestoreRunnerTest.aDamagedCopyIsNeverUploaded`, `RestoreRunnerTest.aDamagedUploadIsMadeAgainFromTheCopy`, `RestoreRunnerTest.aDamagedCopyDuringTheCommitIsSettledByTheAccount`, `RestoreRunnerTest.theSweepKeepsTheCopyOfARestore`, `migration-document.test.ts › AC-MG18: a device-local section is device_local_section` | Verified automatically | None |

### AC-DS Development safety

| Acceptance ID | Requirement | Implementation reference | Test or other evidence | Verification status | Outstanding release-stage requirement |
| --- | --- | --- | --- | --- | --- |
| AC-DS1 | Everyday uses shared migration and wipe code | `androidApp/src/main/kotlin/app/dayflow/Accounts.kt`, `androidApp/src/main/kotlin/app/dayflow/Sync.kt` | `WipeInventoryTest.sharedMigrationWiringIsUnique`, `WipeInventoryTest.sharedWipeWiringIsUnique`, `CaptureOffParityTest.writesAndRowsEqualPhaseOne`, `build.gradle.kts › https://dayflow-api.mihaylov.io` | Verified automatically | None |
| AC-DS2 | Everyday connects to the approved staging endpoint | `androidApp/build.gradle.kts` | `build.gradle.kts › https://dayflow-api.mihaylov.io` | Verified automatically | None |
| AC-DS3 | The development app installs beside everyday | `androidApp/build.gradle.kts` | `build.gradle.kts › applicationIdSuffix = ".dev"`, `build.gradle.kts › addAll(namespaceViolations(manifest, application))`, [record 2](#records-of-this-task): both apps side by side | Verified automatically; Verified on disposable emulators | None |
| AC-DS4 | Backup exclusions; a database restored by Android is noticed | `androidApp/src/main/res/xml/data_extraction_rules.xml`, `sync/bootstrap/BindingCoordinator.kt` | `data_extraction_rules.xml › path="no_backup/restore/"`, `build.gradle.kts › "dataExtractionRules" to setOf`, `BindingCoordinatorTest.aRestoredDatabaseKeepsItsDataAndItsOwnerAndForgetsTheBinding` | Verified automatically; Deferred to private staging | [Runbook E3](STAGING_RUNBOOK.md#e3-the-change): the same rules in the everyday app |
| AC-DS5 | Everyday requires HTTPS and approved connected components | `androidApp/build.gradle.kts` | `build.gradle.kts › val checkMergedManifests = tasks.register`, `android-ci.yml › Test, lint and build the app` | Verified automatically | None |
| AC-DS6 | Schemas 15 and 16 reach everyday without visible change | `data/DayflowDatabase.kt` | `TaskMigrationV15Test.v14RowsKept`, `TaskMigrationV16Test.v15RowsKept`, `CaptureOffParityTest.writesAndRowsEqualPhaseOne`, `CaptureOffParityTest.captureChangesNoRow`, `DATA_MODEL.md › an installed v14 everyday build with 43 tasks`, [record 1](#records-of-this-task): from 14 to 16 | Verified automatically; Verified on disposable emulators; Deferred to physical-device testing | [Runbook F4](STAGING_RUNBOOK.md#f4-install-over-it): the update of your phone |

### AC-OP Production and end-to-end

The choices for staging are P-103, for a restored server database P-104 and for AC-OP5 P-105 in
[DECISIONS](DECISIONS.md#proposed-defaults-for-review), approved as D-215 to D-217.

| Acceptance ID | Requirement | Implementation reference | Test or other evidence | Verification status | Outstanding release-stage requirement |
| --- | --- | --- | --- | --- | --- |
| AC-OP1 | Shared PostgreSQL, Traefik TLS and one API container | `infrastructure/shared-staging/compose.yaml` | `check-shared-staging.test.ts › shared staging owns only the API and one-shot jobs` | Verified automatically | None |
| AC-OP2 | Server-local configuration and separate database roles | `infrastructure/shared-staging/postgres/grants.sql` | `check-shared-staging.test.ts › grants enumerate application tables without schema or migration access` | Verified automatically | None |
| AC-OP3 | Authentication is rate-limited | `auth/rate.guard.ts`, `auth/client-address.ts` | `auth-scenarios.ts › socket IP limits ignore forged forwarding headers and reset after one minute`, `auth-scenarios.ts › V3-18: behind a trusted proxy each forwarded client has its own IP limit` | Verified with a real isolated backend; Verified through simulation; Deferred to private staging | [Runbook C5](STAGING_RUNBOOK.md#c5-accounts-mail-and-google) behind your real proxy |
| AC-OP4 | Local readiness only. External alarms excluded from shared staging by owner request | `infrastructure/shared-staging/compose.yaml` | `check-shared-staging.test.ts › shared staging owns only the API and one-shot jobs` | Verified automatically | None |
| AC-OP5 | A deletion route outside the app, if the distribution requires it | `docs/AUTHENTICATION.md` | `AUTHENTICATION.md › None is needed for the private release.`, a reading of the policy, not a test; no check covers it; that the private app needs none is approved as D-217 | Unresolved or blocked | Nothing for the private app. Before any distribution through Google Play, a closed test included, read the policy again |
| AC-OP6 | Two devices end to end on private staging | `docs/V3_ACCEPTANCE.md` | `PlannedDayLiveTest.theDeviceThatClearsTheDaySyncsFirst`, `ResetLiveTest.aDeviceThatWasAwayTooLongStartsAgainAndKeepsItsWork`, the scenarios below, on a disposable backend only, [record 4](#records-of-this-task) | Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D2](#d2-two-devices), [D3](#d3-migration-and-account-wide-restore) and [past the retention](#past-the-retention) |

## Records of this task

Records 1 to 6 are of 2026-12-30, record 7 is of the next day. All with invented data. The emulators were made for these runs.

1. **Version 2 and back (Android 16).** The everyday app of v2.1 (`dffa2aa`, database version 14) held tasks, a repeating
   task, subtasks, a list, categories and a goal.
   - The new everyday app (`eb73da1`, offline, database version 16), installed over it, showed all of it, without a
     sign-in.
   - v2.1 installed over the new app opened with *Couldn't load tasks for this week.* and did not crash. The database
     stayed intact. The new app, installed again, showed everything.
   - After removing the app, v2.1 restored an export of the **new** app. Every row had the same values in the columns
     that both versions have.
   - **Not shown:** the activated app, which does not exist, and the APK that is on your phone.
2. **Data without an account in the development app (Android 8).** The development app of V3-10 (`3f8c5ff`) restored an
   export of v2.1. The current one (`eb73da1`), installed over it, opened with the planner and said *Not signed in*.
   Every row was equal in the columns that both have.
   - The everyday app was then installed beside it. Each kept its own data, and only the development app had the
     permission for the network.
   - **Not shown:** an export of the new everyday app read by the V3-10 app.
3. **The live tests.** Two or more simulated devices, the real backend and a real PostgreSQL. A "restart" there ends the
   objects of the app, not a process.
   - **Final run:** `af6ad31`, 87 tests passed. The app changed afterwards, record 7.
4. **Moving data and restoring, on two emulators** (Android 16 and 8), with the development app and the
   disposable live backend. Their databases were compared row by row.
   - **Commit:** `8221fc4`. Later changes were looked at on Android 16 only: the logout during a set-up and during a restore
     (`996eea4`, `b668736`), and the dialogs, an ended session and a service that asks for an update (`e340667`).
   - **Moving:** the planner of record 1 went into an empty account; into a used one by *Add this device's data*, with one
     conflict; and it was replaced by *Use account data on this device*. The export was left, skipped and saved. The app
     was killed, a commit was refused and an answer was lost: nothing was doubled. A cancelled set-up and a logout during
     the upload left the planner unchanged.
   - **Restoring:** the source file was deleted, an answer was lost and the app was killed twice. The restore completed from
     the private copy, kept a task added meanwhile, and the other device followed. A future reminder was set on both
     devices, and a delivered one was not shown again. After a logout during a restore no planner data was left in the
     app, and the exported file stayed.
   - **Screens:** light, dark, 200% text and landscape were looked at, not in every combination.
   - **Found:** two notices stayed after their statement was no longer true. This concerned only the text, and it was corrected
     later, with host tests. In the first server run, three
     requests also ended with a server error: the remote test database was too slow to start a transaction. A repeated tap
     worked, and it did not happen in the next two runs.
   - **Not shown:** spoken TalkBack, a full disk, Google sign-in, a phone, and a kill at the exact moment of the local
     replacement.
5. **GitHub.** All checks of pull request #51 passed at `2db94da`. Backend CI was run 52793294340, with both staging
   rehearsals and all their steps.
   - **Not covered:** a failed migration that drops something. The rehearsed ones only create tables.
6. **The device tests** at `af6ad31`: 467 tests in 35 classes, and the two of
   `EditorValidationAcceptanceTest` in landscape with 200% text.
   - **Android 8:** all passed. The emulator's own system crashed before the last two classes; they were run again.
   - **Android 16:** all but one passed. `AccountScreensAcceptanceTest.theCodeSurvivesRecreationAndSignsInOnlyWhenItIsSubmitted`
     failed here and in about a third of the repetitions. *Verify email* with an incomplete code hides the keyboard and
     shows it again at once, and on a slow device Android can then keep it hidden. The sign-in page is from run 2 and only
     in the development app. Corrected afterwards, record 7.
7. **After the review of the pull request** (2026-12-31): the draft before a replacement, and the keyboard of the sign-in page.
   Two new emulators, app code of `45703b7`.
   - **Keyboard:** the page asked for the keyboard while it was still closing, and Android then probably lost the request (read
     from the code and the log, not proven). Now the page waits for the end of the closing. On the old code the test failed in
     its first valid run. With the final code it passed 5 of 5 times on Android 16 and 3 of 3 on Android 8, there each time right
     after an installation.
   - **The test was changed once:** with the first correction it failed one time on Android 8, probably because its tap met
     the page moving with the keyboard. It now waits for the open keyboard first. No assertion was removed.
   - **Device tests:** the 13 classes whose screens or data the corrections touch, 144 tests, all passed on both. Lists has
     no device test here; host tests cover its forms. The other classes were not run again.
   - **Live tests:** the complete live suite of record 3 again, 87 tests, all passed.
   - **By hand (Android 8):** a goal form with typed text was open while the server accepted a restore. The form and its
     text stayed. After the goal was saved, the restore finished by itself. The server had accepted one replacement, and the
     goal was on the device and on the server.
   - **Not shown:** spoken TalkBack and a phone.

## Decided points

The owner decided these on 2026-12-31. The [decision log](DECISIONS.md) has the full text.

1. **An existing planner before sign-in (AC-AU1, AC-DS2), D-209.** A device **without** data needs an account. A device with a
   planner from before accounts keeps it usable until its data is moved. There is no guest mode. **3.1.0 replaced the
   exception** (V3_1 AC1, D-225): such a planner is kept and opens after the sign-in
   (`FirstRunTest.anInstallationWithDataStaysAsItIsAndOpensForWhoeverSignsIn`).
2. **Release tags (AC-MR9), D-211.** `v3.0.0-rc.1` and so on for staging, `v3.0.0` after the accepted activation. No tag exists yet.
   Staging identifies a version by its revision and image digest.
3. **Deletion outside the app (AC-OP5), D-217.** Not needed for the private app. Read the rule again before Google Play.
4. **The metadata service of the server, D-210.** Only root may reach it. The [preflight](../infrastructure/staging/README.md#adaptation-points)
   stops otherwise. On the real server nothing was looked at or changed yet.
5. **Your real planner on staging, D-212.** Only after everything passed with invented data, and with a go-ahead of its own.

## Two-client scenarios

The list of the task for the end-to-end verification. Clocks are moved, never waited for.

| Scenario | Test or other evidence | Verification status | Outstanding release-stage requirement |
| --- | --- | --- | --- |
| Two independent Android clients | `BootstrapLiveTest.aNewDeviceShowsTheAccountAndNothingElse`, `V3_SPEC.md › Emulators with API 36 and API 26 against a disposable local backend` | Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D2](#d2-two-devices) |
| Initial registration and account binding | `BootstrapLiveTest.anEmptyAccountGetsTheDefaultCategoriesOnce`, `AccountControllerTest.registrationSignsInOnlyWithTheVerifiedCode` | Verified automatically; Verified with a real isolated backend; Deferred to private staging | [Runbook C5](STAGING_RUNBOOK.md#c5-accounts-mail-and-google) |
| Existing offline planner migration | `MigrationRunnerTest.anEmptyAccountGetsEverything`, `SnapshotTransactionTest.bothFilesAreThePlannerOfTheMoment`, `MigrationLiveTest.anEmptyAccountGetsThePlannerAndWhatIsDoneMeanwhile`, [record 4](#records-of-this-task) | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) and [Runbook D6](STAGING_RUNBOOK.md#d6-a-copy-of-your-real-data) |
| Empty and populated server accounts | `InitializationTest.theOwnersDataGoesIntoAnEmptyAccount`, `InitializationTest.theOwnersDataIsAddedToAUsedAccount`, `MergeEntriesTest.eachDifferenceIsAskedOnce`, `migration-scenarios.ts › initial: an account with a live row, or with only a tombstone, is 409 account_not_empty`, `MigrationLiveTest.aUsedAccountAndThisPlannerAreCombined`, `MigrationLiveTest.twoPlannersForOneEmptyAccount`, [record 4](#records-of-this-task) | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) |
| Offline editing and reconnection | `ConnectionLiveTest.anOutageLeavesThePlannerUsableAndEndsByItself`, `V3_SPEC.md › offline use across restarts` | Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D2](#d2-two-devices) |
| Multiple batches of queued changes | `WorkedExamplesTest.example1CreateUpdateAndDeleteAcrossThreeBatches`, `ResynchronizationTest.severalWaitingBatchesAndAFrozenOneSurviveAReset`, `BatchLiveTest.aRowCreatedAndDeletedInDifferentBatchesStaysAway` | Verified automatically; Verified with a real isolated backend; Deferred to private staging | [D2](#d2-two-devices) |
| Create/delete boundaries across batches | `WorkedExamplesTest.example2TheRowIsGoneBeforeTheFirstBuild`, `BatchCoalescerTest.aBatchIsCutBeforeADeleteOfACreateItCannotFoldWith`, `sync-push.json › Create, then delete in a later batch with the acknowledged revision`, `BatchLiveTest.aRowCreatedAndDeletedInDifferentBatchesStaysAway` | Verified automatically; Verified with a real isolated backend | None |
| Lost push acknowledgements | `ConnectionLiveTest.aLostAnswerIsAskedForAgainWithTheSameBytes`, `sync-scenarios.ts › F002: a lost acknowledgement is answered by a byte-identical replay` | Verified with a real isolated backend | None |
| Interrupted pulls | `ConnectionLiveTest.aRestartDuringAPullGoesOnWithTheNextPage`, `BootstrapLiveTest.aRestartAnywhereInTheDownloadGoesOn` | Verified with a real isolated backend | None |
| Duplicate recurring task generation | `SeriesLiveTest.bothDevicesGenerateTheSameDays` | Verified with a real isolated backend | None |
| Grouped subtask replay | `SeriesLiveTest.subtasksUsedBeforeTheFirstPushSurviveALostAnswerAndAReset`, `SeriesLiveTest.aTickTakenBackWithTheCompletionStaysTakenBack` | Verified with a real isolated backend | None |
| Subtask Undo and deletion conflicts | `SubtaskLiveTest.anUndoAfterALostAnswerAndARestartMakesOneSubtask`, `SubtaskLiveTest.anUndoSurvivesALostAnswerAndAReset`, `SubtaskLiveTest.anUndoBeforeTheFirstSyncKeepsTheOtherDevicesTitleInBothOrders`, `DeleteLiveTest.aDeletedTaskAgainstAChangedSubtask` | Verified with a real isolated backend | None |
| Concurrent task completion | `CompletionLiveTest.aCompletionOnBothDevicesIsOne`, `CompletionLiveTest.aCompletionAgainstAReopenIsANoticeWithTheOppositeAction` | Verified with a real isolated backend | None |
| Ordering and reordering | `SubtaskLiveTest.differentRowsThatMoveConvergeWithoutAQuestion`, `SubtaskLiveTest.theSameRowMovedTwiceAsksOnTheSecondDevice` | Verified with a real isolated backend | None |
| Planned-day conflict in both synchronization orders | `PlannedDayLiveTest.theDeviceThatClearsTheDaySyncsFirst`, `PlannedDayLiveTest.theDeviceThatChangesTheTimeSyncsFirst`, `V3_SPEC.md › the planned-day conflict in both orders` | Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D2](#d2-two-devices) |
| M22 and M25 through M28 | M22: `OutboxReplayTest.aRowThatAnAccountReplaceRemovedIsNamedSo`, `RestoreLiveTest.twoDevicesKeepTheirWorkAroundARestore`, M25: `OperationResultTest.anOccurrenceTheServerIsPastGoes`, `OperationResultTest.anOccurrenceTheServerIsPastButTheUserChangedSinceIsKept`, `SeriesLiveTest.aDayGeneratedHereAndDeletedThereGoes`, M26: `OperationResultTest.aDeleteOfAChangedRowBringsItBack`, `DeleteLiveTest.aDeletedOccurrenceAgainstAnEdit`, M27: `PulledConflictTest.anEditOfADeletedRowBecomesAnEntry`, `DeleteLiveTest.aDeletedTaskAgainstAChangedSubtask`, M28: `UniqueValueTest.aTouchedOccurrenceIsDetachedAsTheUsersOwnChange`, `OperationResultTest.anUntouchedOccurrenceWithATakenDateYields`, `SeriesLiveTest.aDayUnderTwoIdsBecomesOneDayAndOneTask` | Verified automatically; Verified with a real isolated backend; Deferred to private staging | [D2](#d2-two-devices) and [D3](#d3-migration-and-account-wide-restore), a sample |
| Stale devices beyond the retention | `ResetLiveTest.aDeviceThatWasAwayTooLongStartsAgainAndKeepsItsWork` | Verified with a real isolated backend; Verified through simulation; Deferred to private staging | [Past the retention](#past-the-retention) |
| Account `dataGeneration` replacement | `ResetLiveTest.anotherDataGenerationStartsAgainAndKeepsTheWork`, `migration-scenarios.ts › replace: replaced tombstones, restored IDs`, `RestoreLiveTest.twoDevicesKeepTheirWorkAroundARestore`, `RestoreLiveTest.anotherReplacementDuringTheDownloadStartsItAgain`, [record 4](#records-of-this-task) | Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) |
| Restoration of an older backup | `RestoreRunnerTest.aBackupReplacesTheAccountAndThisDevice`, `RestoreRunnerTest.filesOfEveryFormatCanBeRestored`, `OutboxCutoffTest.untouchedOccurrencesAreGeneratedFromTheRestoredSeries`, `RestoreLiveTest.twoDevicesKeepTheirWorkAroundARestore`, [record 4](#records-of-this-task) | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) |
| Pending offline edits on another device during an account-wide restore | `OutboxReplayTest.aRowThatAnAccountReplaceRemovedIsNamedSo`, `RestoreLiveTest.twoDevicesKeepTheirWorkAroundARestore`, not tried on the emulators | Verified automatically; Verified with a real isolated backend; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) |
| Outages and restart recovery | `ConnectionLiveTest.anOutageLeavesThePlannerUsableAndEndsByItself`, `ConnectionLiveTest.aRestartDuringAPushSendsTheSameBatchAgain`, `staging-stack.sh › A restart of the Docker daemon with empty /run, as after a reboot` | Verified with a real isolated backend; Verified through simulation; Deferred to private staging | [Runbook C6](STAGING_RUNBOOK.md#c6-backups-restart-and-your-other-applications) |
| Session expiration and revocation | `ConnectionLiveTest.workWaitsThroughAnExpiredAndARevokedSession`, `SessionLiveTest.workWaitsForTheSameAccountOnly`, `V3_SPEC.md › Emulators with API 36 and API 26 against a disposable local backend` | Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D2](#d2-two-devices) |
| Account deletion and cancellation | `SessionLiveTest.aDeletionIsRequestedHereAndTakenBackThere`, `SessionLiveTest.aRevokedSessionADeletionAndAPurgeAreNotTheSame`, `V3_SPEC.md › deletion and its cancellation (AC-AU14)` | Verified with a real isolated backend; Verified through simulation; Verified on disposable emulators; Deferred to private staging | [D2](#d2-two-devices) |
| Logout with pending changes and conflicts | `AccountLiveTest.aLogoutWithWaitingWorkAsksFirst`, `LogoutSheetTest.offlineItAsksWithTheReasonAndCanTryAgain`, `LogoutDuringRestoreTest.withoutAnAnswerTheUserDecides`, `RestoreLiveTest.aLogoutEndsTheRestoreFirst`, [record 4](#records-of-this-task) | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D2](#d2-two-devices) |
| Backup export cancellation | `BackupViewModelTest.aCancelledExportIsOverAtOnceAndItsLateAnswerChangesNothing`, `BackupViewModelTest.anExportEndsAtItsLimitAndCanBeTriedAgain`, `LogoutSheetTest.aRunningExportCanBeCancelledAtOnce`, [record 4](#records-of-this-task): the file picker was left; *Cancel export* during a running export only in tests | Verified automatically; Verified on disposable emulators | None |
| Complete concurrent-write restoration behavior | `RestoreRunnerTest.changesAfterTheConfirmationComeOnTop`, `RestoreRunnerTest.aChangeOfAGivenUpValueIsAsked`, `RestoreRunnerTest.aWriteThatTheRestoreRefusesIsReported`, `RestoreLiveTest.twoDevicesKeepTheirWorkAroundARestore`, [record 4](#records-of-this-task): one added task | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) |
| Process termination across restoration phases | `RestoreRunnerTest.aRestartWithoutAConnectionLeavesThePlannerUsableInEveryPhase`, `RestoreLiveTest.aRestartAnywhereInARestoreGoesOn`, [record 4](#records-of-this-task): the app was killed twice; the moment of the local replacement only in tests | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) |
| Original-URI loss | `RestoreLiveTest.aRestartAnywhereInARestoreGoesOn`, [record 4](#records-of-this-task) | Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) |
| Ambiguous migration and restoration commits | `MigrationRunnerTest.anUploadGoesOnAfterAnyInterruption`, `MigrationRunnerTest.aCancelledOpenCommitAsksTheServer`, `RestoreRunnerTest.aLostAnswerToTheCommitIsAskedForAgain`, `RestoreRunnerTest.afterTheCommitTheAccountDecidesAboutACancel`, `migration-scenarios.ts › concurrency: commit and abort queued on the account lock resolve in arrival order, both ways`, `MigrationLiveTest.everyLostAnswerIsAskedForAgain`, `MigrationLiveTest.theServerDecidesAboutALateCancellation`, `RestoreLiveTest.theAccountDecidesAboutALateCancellation`, [record 4](#records-of-this-task) | Verified automatically; Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D3](#d3-migration-and-account-wide-restore) |

## Regression

What worked before and must still work. The device tests count again only after their run in this task.

| Area | Test or other evidence | Verification status | Outstanding release-stage requirement |
| --- | --- | --- | --- |
| Weekly planner | `CaptureOffParityTest.writesAndRowsEqualPhaseOne`, `PlannerShortcutsAcceptanceTest.aLeftSwipeOnTheHeaderShowsTheNextWeekAndARightSwipeThePreviousOne` | Verified automatically; Verified on disposable emulators | None |
| Task creation and editing | `WeeklyPlannerCreationTest.choosingCategoryOnNextWeekOpensEditorInNextWeekAndSavesThere`, `WeeklyPlannerEditorTest.validCreateStoresTaskInEditorWeekAndCategoryAndCloses`, `WeeklyPlannerEditorTest.editUpdatesSameTaskWithoutDuplicate` | Verified automatically | None |
| Subtask creation and reordering | `SubtaskReorderAcceptanceTest.aHandleDragReordersTheRows`, `SubtaskReorderAcceptanceTest.saveWritesTheNewOrderAndNothingElse`, `SubtaskImeAcceptanceTest.focusAndTheCaretStayInTheTypedRowWhileTheTextContinues`, `SortKeyWritesTest.aSubtaskMoveWritesTheRowTheUserMoved` | Verified automatically; Verified on disposable emulators | None |
| Swipe actions | `SwipeFeedbackAcceptanceTest.aReleaseBelowTheThresholdDoesNothingAndSpringsBack`, `SwipeFeedbackAcceptanceTest.aReleasePastTheThresholdActsOnceEachWayWithOneHaptic` | Verified on disposable emulators | None |
| Recurrence | `TaskOccurrenceGenerationTest.generatedOccurrencesAreSeparateTasksCopiedFromTheSeries`, `TaskOccurrenceGenerationTest.parallelPreparationCreatesEachOccurrenceOnce`, `TaskOccurrenceGenerationTest.deletedOccurrenceIsNeverGeneratedAgain` | Verified automatically | None |
| Reminders | `ReminderReconcilerTest.exactAccessSetsOneExactWakeUpAlarmPerTaskAtTheLocalTime`, `ReminderReconcilerTest.completingCancelsTheAlarmAndTheRecordAndAReopenedPassedReminderNeverFires`, `ReminderReconcilerTest.dailyMinusOneOffsetDeliversEveryDayForTenDaysAcrossReboot` | Verified automatically; Deferred to physical-device testing | [Smoke test](V3_SMOKE_TEST.md), checks 22 and 42 |
| Categories | `CategoryManagementAcceptanceTest.deletingAUsedCategoryNeedsAReplacementAndMovesItsTasks`, `CategoryManagementAcceptanceTest.draggingTheHandleDownReordersTheCategory`, `SortKeyWritesTest.aCategoryMoveWritesOneRowAndADeleteOnlyItsOwn` | Verified automatically; Verified on disposable emulators | None |
| Priorities | `PriorityMarkerAcceptanceTest.aHighRowHasOneHighGlyphAndALowRowOneLowGlyphSpokenByTheirLabels` | Verified on disposable emulators | None |
| Lists | `ListsViewModelTest.moveUpAndDownReorderTheItems`, `ListsViewModelTest.scheduleAsTaskGoesCategoryThenWeekAndCreatesOneTask` | Verified automatically | None |
| Existing goals | `GoalsAcceptanceTest.createLinkThroughSearchSeeProgressUnlinkAndDeleteKeepingTheTask` | Verified on disposable emulators | None |
| Search and filtering | `TaskSearchRepositoryTest.aTextMatchesTheTitleTheNotesOrASubtaskTitle`, `TaskSearchRepositoryTest.filtersCombineWithAndAcrossGroupsAndWithTheText`, `SearchFilterAcceptanceTest.typingShowsMatchingResultsFromEveryWeekAndTheBacklog`, `SearchFilterAcceptanceTest.aCategoryFilterBadgesTheButtonAndNarrowsTheResults` | Verified automatically; Verified on disposable emulators | None |
| Backup export and import | `BackupV3FixtureTest.theCommittedFixtureDecodesValidatesAndRestoresLosslessly`, `RestoreScreensTest.withoutAnAccountTheFileIsRestoredOnThisDevice`, `BackupRestoreAcceptanceTest.aRestoreInFlightSurvivesRecreationIgnoresBackAndFinishesWithTheRestoredDataAndDraftOnce` | Verified automatically; Verified on disposable emulators; Deferred to physical-device testing | [Runbook F2](STAGING_RUNBOOK.md#f2-prove-that-the-export-can-be-restored) |
| Week picker and today's indicator | `WeekPickerSemanticsAcceptanceTest.todayIsOutlinedInTheSelectedWeekAndInAnotherWeekInLightAndDark`, `WeekPickerSemanticsAcceptanceTest.theWeekThatHoldsTodayIsOneButtonWhoseNameEndsWithTheFullDate` | Verified on disposable emulators; Deferred to physical-device testing | [Smoke test](V3_SMOKE_TEST.md), check 9 |
| Android 8 keyboard behavior | `EditorFocusAcceptanceTest.titleIsFocusedWithTheKeyboardAfterTheAddButtonAndACategory`, `EditorFocusAcceptanceTest.aRefusedSaveThatNeedsAWeekFocusesTheWeekControl`, counts only from the run on API 26 | Verified on disposable emulators | None |
| Accessibility announcements | `PlannerShortcutsAcceptanceTest.aStoredTickIsAnnouncedPolitelyForASwipeAndForATap`, `TaskDetailSemanticsAcceptanceTest.undoAnnouncesASubtaskThatComesBackUnderANewId`, `SyncProfileAcceptanceTest.anUpdateIsAnnouncedPolitelyAndAMissingConnectionIsNot`, the tests read what the app hands to TalkBack, not what it says | Verified on disposable emulators; Deferred to physical-device testing | [Smoke test](V3_SMOKE_TEST.md), check 44 |
| Account isolation | `SecondAccountTest.aLogoutAndASignInToAnotherAccount`, `AccountLiveTest.theNextAccountSeesNothingOfTheFirst`, `sync-scenarios.ts › cross-account isolation: the same row IDs and batch ID in two accounts never meet`, `sync-pull-scenarios.ts › read-cross-account-isolation` | Verified automatically; Verified with a real isolated backend | None |
| Existing synchronization behavior | `SyncPushConformanceTest.everyMergeAndRuleCaseGivesTheServersResult`, `SnapshotConformanceTest.aDeviceShowsTheAccountAfterEveryCase`, `suite.ts › POST /v1/sync/push through the Dayflow HTTP contract`, and the live classes of the first table, [record 3](#records-of-this-task) | Verified automatically; Verified with a real isolated backend | None |

## Earlier gaps

What development runs 1 and 2 left open, with its state now. The daily behavior behind D-206 to D-208 and P-100 is
explained in the [smoke test](V3_SMOKE_TEST.md#known-limits).

| Gap | Test or other evidence | Verification status | Outstanding release-stage requirement |
| --- | --- | --- | --- |
| An app killed while it sends a change | `ConnectionLiveTest.aRestartDuringAPushSendsTheSameBatchAgain`, a restart in a test, on the emulators the app was killed during a set-up and a restore ([record 4](#records-of-this-task)), not during an ordinary change | Verified with a real isolated backend; Deferred to physical-device testing | [Smoke test](V3_SMOKE_TEST.md), check 40 |
| The hourly synchronization by itself | `V3_SPEC.md › the scheduled WorkManager jobs`, started by hand | Verified on disposable emulators; Deferred to physical-device testing | [Smoke test](V3_SMOKE_TEST.md), check 41 |
| The app after the account was purged | `SessionLiveTest.aRevokedSessionADeletionAndAPurgeAreNotTheSame` | Verified with a real isolated backend; Verified through simulation | None |
| An account deletion that stopped halfway | `AccountWipeTest.aCrashAfterEachStepIsFinishedByTheNextStart` | Verified automatically | None |
| Restoring an exported file on a device | `RestoreRunnerTest.filesOfEveryFormatCanBeRestored`, `AccountWipeTest.anExportedFileStaysAndCanBeRestored`, [record 2](#records-of-this-task): without an account, in an older build, [record 4](#records-of-this-task): into an account | Verified automatically; Verified on disposable emulators; Deferred to physical-device testing | [Runbook F2](STAGING_RUNBOOK.md#f2-prove-that-the-export-can-be-restored) |
| *Back* during a slow export, and the message after leaving it | `AccountScreensAcceptanceTest.backWaitsForTheResultOfARunningExport` | Verified on disposable emulators | None |
| *Cancel export* and the time limit of an export | `BackupViewModelTest.aCancelledExportIsOverAtOnceAndItsLateAnswerChangesNothing`, `BackupViewModelTest.anExportEndsAtItsLimitAndCanBeTriedAgain`, no check on a device | Verified automatically | None |
| What TalkBack says | `SyncProfileAcceptanceTest.anUpdateIsAnnouncedPolitelyAndAMissingConnectionIsNot` | Verified on disposable emulators; Deferred to physical-device testing | [Smoke test](V3_SMOKE_TEST.md), check 44 |
| Most kinds of conflicts and notices from real synchronization on a device | `SeriesLiveTest.aSeriesThatMovedMeanwhileIsAsked`, `DeleteLiveTest.aDeletedCategoryAgainstANewTaskInIt`, `ConflictsAcceptanceTest.theListSpeaksItsCardsAndNoticesAndFocusesItsTop`, the first two without a screen, the last with sample data | Verified with a real isolated backend; Verified on disposable emulators; Deferred to private staging | [D2](#d2-two-devices), a sample |
| Five device tests that failed now and then on Android 8 (API 26), cause not known | `V3_SPEC.md › their cause is not known` | Unresolved or blocked | Look at them in every run on API 26 |
| D-206: one Undo brings a subtask back exactly once | `SubtaskLiveTest.aRemovedSubtaskThatIsRestoredStaysOneHoweverFarTheRemovalWasSent`, `SubtaskUndoSyncTest.anUndoSurvivesARestart`, `SubtaskUndoSyncTest.anUndoSurvivesAReset` | Verified automatically; Verified with a real isolated backend; Deferred to physical-device testing | [Smoke test](V3_SMOKE_TEST.md), checks 14 and 31 |
| D-207: today in the week picker | `WeekPickerSemanticsAcceptanceTest.todayIsOutlinedInTheSelectedWeekAndInAnotherWeekInLightAndDark` | Verified on disposable emulators; Deferred to physical-device testing | [Smoke test](V3_SMOKE_TEST.md), check 9 |
| P-100: the chosen limits | `LogoutTest.theLastSyncIsWaitedForTenSecondsAtMost`, `LogoutTest.theRevocationIsWaitedForFiveSecondsAtMost`, `SyncRetryTest.fiveServerErrorsShowAsAnErrorWhileTheRetriesGoOn`, `SyncRetryTest.threeTimeoutsHalveTheBatchUnderANewId` | Verified automatically | None |
| P-97 and P-98: very large categories and checklists | `LargeWriteLiveTest.aTaskWithMoreThanFourHundredSubtasks`, `SyncRetryTest.aSingleTransactionThatTimesOutIsSetAside`, deferred beyond v3 by D-201; the change stays on the device | Verified automatically; Verified with a real isolated backend | None |
| A pull request with documents only, seen live | `run.sh › 'S1 docs only'`, planned by V3-02; no such run is recorded here | Verified automatically | None |
| Real Google sign-in, real mail, staging, a physical phone | none | Deferred to private staging; Deferred to physical-device testing | [Runbook C5](STAGING_RUNBOOK.md#c5-accounts-mail-and-google) and [Smoke test](V3_SMOKE_TEST.md) |
| A backend whose address changes behind a proxy in a container | `staging-stack.sh › Proxy in a container: a backend with another address is found after a reload of nginx`, until the reload it answers 502 | Verified through simulation; Deferred to private staging | Only with such a proxy: after a deployment open the health address ([Runbook C3](STAGING_RUNBOOK.md#c3-reachable-and-only-where-it-should-be)), and reload the proxy if it answers 502 |

## Procedures for the release stage

For steps D2 and D3 of the [staging runbook](STAGING_RUNBOOK.md#stage-d-recovery-and-end-to-end-checks). Its
[rules](STAGING_RUNBOOK.md#how-to-use-it) apply here too.

- Use **two emulators**, A and B, with the development app of
  [Runbook C5](STAGING_RUNBOOK.md#c5-accounts-mail-and-google), and invented accounts only. Never your phone or
  your planner.
- The steps below are for 3.1.0. It has no *Sync now* and no sync status (V3_1 AS1, AS2). "Synchronize" means: with a
  connection, bring the app to the front and wait a few seconds, then check on the other device that the change arrived.
- "Offline" means flight mode on that emulator.
- "Kill" means this command in the Windows Command Prompt, then opening the app again:

```bat
adb -s <emulator-serial> shell am force-stop app.dayflow.dev
```

- **Stop** at the first entry that is lost or doubled. Keep both emulators as they are, and write down what you did.
- Record the date, the revision of the server and the result of each row.

### D2. Two devices

Sign in on both with the same account.

| # | Do | Expect |
| --- | --- | --- |
| 1 | A: add a task with three subtasks, one repeating task, a list and a goal. Synchronize A, then B | Everything on B once, in the same order |
| 2 | B: change the title. A: change the note of the same task. Synchronize B, A, B | Both changes on both, no conflict |
| 3 | A task planned for Monday at 10:00. Both offline. A: remove the day and time. B: set 14:00. Connect and synchronize A first, then B | One entry under *Conflicting changes* on B only. Decide it, synchronize both: the same on both |
| 4 | The same with a new task, but synchronize B first | One entry on A only |
| 5 | Both offline: delete the task on A, rename one of its subtasks on B. Synchronize A, then B | One entry on B, *Deleted on another device, changed here*. *Restore* brings the task back once |
| 6 | Both offline: rename the task on A, delete it on B. Synchronize A, then B | The task stays, and B says that it was changed on another device |
| 7 | Both offline: complete the same task with *Complete all*. Synchronize both | Completed once, no entry |
| 8 | Both offline: open the next week, so that the repeating task makes its days. Synchronize both | Each day once |
| 9 | A offline: add a task, rename it, add five others, delete the first. Connect, open the app and kill A at once. Open it, synchronize both. Do it three times | The five others once, the first nowhere, on both |
| 10 | A: delete a subtask and tap *Undo*. Synchronize both | Exactly one such subtask |
| 11 | A offline: change a task. B: *Profile settings → Signed-in devices*, sign out the other device. Connect A and open it | A shows *Sign in again* instead of the planner. After signing in, the change is there and arrives on B |
| 12 | A offline: change a task, then *Log out* | It names the change that would be lost. *Cancel*, connect, log out again: nothing is lost, and A shows *Welcome to Dayflow* |
| 13 | A: sign in with a **second** invented account | Nothing of the first account, also not in search or notifications |
| 14 | B: delete the account with an export first. Sign in again and cancel the deletion | The account and its tasks are back on B |

- Row 9 cannot promise that the answer is lost at the right moment. The live tests do that exactly
  (`ConnectionLiveTest.aLostAnswerIsAskedForAgainWithTheSameBytes`). On staging the row shows that nothing doubles.
- Do not wait for the 30 days of a deletion. The purge is covered by tests with a moved clock.

### D3. Migration and account-wide restore

Use a new invented account for each part. Begin with emulators whose app data is cleared.

**A planner without an account.** The development app opens at *Welcome to Dayflow* until you sign in, and shows no
planner and no *Backup and restore* before that. So rows 1, 5 and 7 need a device that already has data. Steps 2 to 5 of
[Runbook D6](STAGING_RUNBOOK.md#d6-a-copy-of-your-real-data) show how: an older development app without
accounts takes the data, and the current one is installed over it. Use invented data here, and wipe the emulator first.
This way was tried in an emulator ([record 2](#records-of-this-task)). Most of the rows below were tried in a similar form
with a disposable backend ([record 4](#records-of-this-task)), and none of them with staging.

**Into an empty account**

| # | Do | Expect |
| --- | --- | --- |
| 1 | A: prepare it as above with every kind of entry. Before the update, export a backup in the old app and write down its counts | After the update, *Welcome to Dayflow* says that the tasks on this device will be saved to the account you use |
| 2 | Sign in | The planner opens with the same entries, without another step |
| 3 | At once: change a task, kill A, open it | What was not sent yet goes on by itself, without a message |
| 4 | Sign in on B with the same account | The same counts, and the change of row 3 |

**Into an account with data**

| # | Do | Expect |
| --- | --- | --- |
| 5 | Prepare A again: restore the file of row 1 in the old app, change two of its tasks and add one, and update. Sign in with the same account | The planner opens with both combined, nothing twice |
| 6 | Open *Conflicting changes* | The two changed tasks are there. Nothing of either side is gone |
| 7 | Prepare A once more, but install a 3.0.0 development app over the old one, sign in and do not set up sync. Install the current one over it. At *Whose tasks are these?* choose *Use only …'s planner* | It warns first. Then only the account's data shows, and the copy can be exported under *Backup and restore* |

**A restore for the whole account**

| # | Do | Expect |
| --- | --- | --- |
| 8 | A: export a backup. On both: change some tasks, add one, delete one, and synchronize | Both the same, and newer than the file |
| 9 | B offline: rename a task that is in the file, rename one that is not, and add a task | The changes wait on B |
| 10 | A: *Restore from backup* with the file, confirm. At once rename a task and add a subtask | The planner stays usable |
| 11 | Kill A, delete the file in *Files*, open A | The restore completes without the file. The changes of row 10 are there |
| 12 | Repeat rows 8 to 11 three times. Kill A during the upload, just after it, and while it replaces the data | Each time completed once |
| 13 | Connect B and synchronize | B has the backup's data, its renamed task and its new task. The task that is not in the file is under *Conflicting changes*. Nothing disappears without a word |
| 14 | Start a restore on A, go offline during the upload and tap *Cancel restore* | Either cancelled with the old data, or a message that it was too late. Never something between |
| 15 | Log out on A during another restore | It asks about the unfinished restore first. Afterwards A is empty, and B shows one complete state |

- Compare the counts of A and B with an export on each at the end of every part.

### Past the retention

Deletions are remembered for 180 days on the server. Afterwards a device that was away has to start again without losing its
own changes. **Never shorten the retention of staging, and never move the clock of its server.** Use the disposable live
backend of [apps/backend](../apps/backend/AGENTS.md#live-backend-for-the-emulator-sign-in-check). It has a clock that can be
moved, invented accounts and a schema that is deleted at the end. It needs the test database described there, and nothing
else may use that database at the same time. Install a development build with the default address.

1. Start it. It ends by itself after 14 minutes, so have both emulators ready. Windows Command Prompt:

   ```bat
   cd /d "%USERPROFILE%\Programming\Dayflow\apps\backend"
   node scripts\integration.ts external --suite live --minutes 14
   ```

2. On A choose *Create an account*, with an invented address of its list, for example
   `user1@example.invalid`. Then sign in on B with it. The code of the mail is in
   `apps\backend\.dayflow\live\codes.json`. Add a daily repeating task and three others on A. Synchronize both.
3. B offline: rename the first task, change the note of the second, add a task.
4. A: delete the first task, the third task and one day of the repeating task. Synchronize A.
5. Move the clock and run the clean-up, in a **second** Command Prompt. Keep it open for step 7:

   ```bat
   cd /d "%USERPROFILE%\Programming\Dayflow\apps\backend"
   curl.exe -s -H "Content-Type: application/json" -d "{\"days\":181}" http://127.0.0.1:3001/clock/advance
   curl.exe -s -H "Content-Type: application/json" -d "{}" http://127.0.0.1:3001/retention/run
   ```

   - **Expect:** the second answer counts at least three `tombstones`.
6. Connect B and synchronize.
   - **Expect:** B loads everything again. The note and the new task are on both devices. The first task is under
     *Conflicting changes* on B. The third task is gone, and the deleted day does not return on either device.
7. Stop it from the second Command Prompt, and wait for `Cleanup finished` in the first:

   ```bat
   type nul > .dayflow\live\stop
   ```

This moves only the clock of the server. The job's own schedule can be seen on another disposable backend with
`SYNC_RETENTION_DAYS=1` and `SYNC_RETENTION_INTERVAL_MINUTES=60`, and a device that stays off for more than a day. That is
optional: the boundary to the millisecond is tested.
