# F001 GREEN and host check

- **Snapshot:** `evidence/002-freeze-manifest.json`, fingerprint `885ed5f4ae141705cbc39b9026919e0a0a4df1bbe63fc902ae1e424ffb4a2ac6`. The coordinator ran `fingerprint.mjs --compare` after the run: unchanged, with nothing added, removed or changed.
- **Runner:** W-tests (D032), the sole Gradle runner, from `apps/mobile`. Exact report: `agents/032-test-writer-result.md`.

| Command | Exit | Result |
| --- | --- | --- |
| `./gradlew :composeApp:testAndroidHostTest --tests 'app.dayflow.data.TaskSplitContentUnitTest' --tests 'app.dayflow.data.TaskChecklistRecurrenceTest.aChecklistOnlySplitUpdatesTemplateAndLaterOccurrences'` | 0 | 7 tests, 0 failures |
| `./gradlew checkSharedSources build assembleAndroidDeviceTest --rerun-tasks --continue` | 0 | `BUILD SUCCESSFUL in 6m 24s`; 1408 host tests in 85 classes, 0 failures, 0 errors, 0 skipped (D026: 1402, plus the 6 new); lint tasks succeeded |

| Plan ID | Test | RED (D030) | GREEN (D032) |
| --- | --- | --- | --- |
| R1 | `TaskSplitContentUnitTest.aTitleOnlySplitOfAChecklistOccurrenceKeepsTheNotesSeriesNotes` | FAIL | PASS |
| R2 | `TaskSplitContentUnitTest.aTitleOnlySplitOfANotesOccurrenceKeepsTheChecklistSeriesContent` | FAIL | PASS |
| R4 | `TaskSplitContentUnitTest.aTitleOnlySplitAfterAnIndividualNotesEditKeepsTheSeriesNotes` | FAIL | PASS |
| R3d | `TaskSplitContentUnitTest.newNotesOnANotesOccurrenceOfAChecklistSeriesTurnTheFollowingOnesToNotes` | FAIL | PASS |
| R3a | `TaskSplitContentUnitTest.changingTheNotesOfANotesSeriesPropagatesToTheFollowingOccurrences` | PASS | PASS |
| R3b | `TaskSplitContentUnitTest.switchingANotesSeriesToAChecklistPropagatesItsItemsAndNoNotes` | PASS | PASS |
| R3c | `TaskChecklistRecurrenceTest.aChecklistOnlySplitUpdatesTemplateAndLaterOccurrences` (existing) | not rerun | PASS |

The runner saw the `git diff` hash change during the build. The cause was the coordinator's audit recorder rewriting `agents/execution.md` and `status.md` (`records/000072`–`000075`). The fingerprint compare above shows that no source file changed.
