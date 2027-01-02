# Activation of the everyday app

> **Current staging (31 December 2026).** [Shared EC2 setup](../infrastructure/shared-staging/README.md) supersedes the dedicated AWS deployment and separate activation gate. GitHub Packages, Compose, local `.env` and shared PostgreSQL are the deployment path. Everyday now connects over HTTPS. Earlier rollout steps below are historical wherever they differ.

> **3.1.0.** The sections on signing in later, planning without an account, choosing what to upload and Sync now describe 3.0.0. [V3_1_SPEC](V3_1_SPEC.md) replaces them. The release steps are in the [staging runbook](STAGING_RUNBOOK.md#310).

The plan for the one change that connects the installed Dayflow (`app.dayflow`) to private staging.

**This is a plan. It is not approved and not implemented.** Today the everyday app has no accounts, no
synchronization and no network permission, and the build refuses an everyday APK that has them. That guard
stays active until this change is made, and nothing in the code switches it off.

The change belongs to [V3-19](V3_TASKS.md#v3-19--end-to-end-verification-and-activation-gate). It needs the
evidence of [step E1](STAGING_RUNBOOK.md#e1-review-the-evidence) and then your separate go-ahead (D-203). The
steps around it, from the decision to your phone, are in the [staging runbook](STAGING_RUNBOOK.md#stage-e-everyday-activation).

Names below are those of the code of 2026-12-30. Read the files again before you make the change: V3-17 was
still being finished then.

## Summary

| Topic | Today | After activation |
| --- | --- | --- |
| Application ID, name, icon | `app.dayflow`, Dayflow | The same |
| Signing key | The debug keystore of your computer | The same |
| Version code | 1 | 2 |
| Accounts and synchronization | Not in the app | The code that Dayflow Dev already uses |
| Server | None | `https://dayflow-api.mihaylov.io`, fixed in the code |
| `INTERNET` | Refused by the build | Required by the build |
| Android cloud backup and device transfer | Android's default: allowed | Everything excluded |
| Existing planner | On the phone | On the phone, unchanged, until you confirm an upload |

## What must stay the same

**Application ID.** `defaultConfig` in `apps/mobile/androidApp/build.gradle.kts` keeps `applicationId = "app.dayflow"`.
Another ID would be another app, with an empty planner.

**Signing certificate.** There is no signing configuration in the project, so debug builds use the debug
keystore of the computer that builds them. Android accepts an update only
[with the same certificate](https://developer.android.com/google/play/app-updates). Therefore:

- build the APK on the computer that built the installed one, never in CI or on another computer;
- save the keystore first ([step E4](STAGING_RUNBOOK.md#e4-the-signing-key));
- do not introduce release signing in this change. A new key cannot update the installed app.

**The everyday app stays a debug build.** This matters twice: Android Studio and `adb` can reach a debug
app's private files, and the test stand-in for Google (below) is compiled only into a debug build of Dayflow Dev.

## The change, file by file

One pull request with nothing else in it. All paths are below `apps/mobile/androidApp`.

### Code

| File | Change |
| --- | --- |
| `src/dev/kotlin/app/dayflow/Accounts.kt`, `CredentialManagerGoogle.kt`, `Sync.kt`, `SyncWorker.kt` | Move to `src/main/kotlin/app/dayflow/`, without changing what they do. Their comments say "dev": correct them |
| `src/everyday/kotlin/app/dayflow/Accounts.kt`, `Sync.kt` | Delete. They only return "none" |
| `src/everyday/kotlin/app/dayflow/GoogleIdentity.kt` | New: `googleIdentity(…)` returns the real Google provider, exactly like the file in `src/devRelease` |
| `src/devDebug/…/GoogleIdentity.kt`, `src/devRelease/…/GoogleIdentity.kt` | Stay where they are |
| `AccountsHost.kt`, `BuildChannelConfig.kt`, `DayflowApplication.kt` in `src/main` | Comments only. The code already decides by the configuration |

**Never move the `devDebug` file.** It holds a stand-in for Google that a file on the device can switch on. The
everyday app on your phone is a debug build, so it must have a version of its own that cannot do that.

Account wiring needs nothing more. `createAccounts`, `createSync` and `createConflicts` become active when
accounts are enabled and a server address is set. The marker of an unfinished logout follows the same rule.

### Build file

In `build.gradle.kts`:

| Place | Change |
| --- | --- |
| `defaultConfig` | `versionCode = 2` ([why](#the-version-code)) |
| Flavor `everyday` | `ACCOUNTS_ENABLED` is `true`; `BACKEND_BASE_URL` is the literal `https://dayflow-api.mihaylov.io` |
| `androidComponents.onVariants` | `GOOGLE_SERVER_CLIENT_ID` also for `everyday`, from a new Gradle property, for example `dayflow.everyday.googleServerClientId`, with the same format check as dev's |
| `dependencies` | From `devImplementation` to `implementation`: `ktor.client.android`, `androidx.credentials`, `androidx.credentials.play.services`, `googleid`, `androidx.work.runtime`, and the constraint on `androidx.fragment` |
| `CheckMergedManifest` | [The guard](#the-guard-after-activation) |

- The server address is a literal, not a property, so that no build can point your real planner at another
  server by accident.
- The Google web client ID is a public identifier, not a secret. It is still not committed, like dev's. An empty
  value builds an app without Google sign-in, which is what CI does. You pass the real one when you build.

### Manifest and resources

| File | Change |
| --- | --- |
| `src/main/AndroidManifest.xml` | Add the permission `android.permission.INTERNET` and, on `application`, `android:dataExtractionRules`, `android:fullBackupContent` and `android:networkSecurityConfig`. Correct the comment "stays offline" |
| `src/dev/AndroidManifest.xml` | Delete: it holds only these entries |
| `src/dev/res/xml/data_extraction_rules.xml`, `full_backup_content.xml` | Move to `src/main/res/xml/`, rules unchanged |
| `src/everyday/res/xml/network_security_config.xml` | New: HTTPS only, with the system's certificate authorities |
| `src/dev/res/xml/network_security_config.xml` | Stays: only Dayflow Dev may use plain HTTP, and only to an emulator's host |

Do not put a network file into `src/main` as well. The guard reads every version of a resource and would find
the wrong rules for one of the two apps.

### Backup and extraction rules

Both files exclude the same seven places. `data_extraction_rules.xml` (Android 12 and later) lists them twice, for
the cloud backup and for the transfer to another device. `full_backup_content.xml` is for older versions.

| Domain | Path | Why |
| --- | --- | --- |
| `database` | `.` | The planner and its synchronization state |
| `sharedpref` | `.` | Reminder records and settings |
| `file` | `.` | All private files |
| `file` | `sync/` | The upload copy and the backup made before sync |
| `root` | `no_backup/` | Everything that must never leave the device |
| `root` | `no_backup/account/` | The session and the installation's ID |
| `root` | `no_backup/restore/` | The private copy of a restore |

- **What you lose:** from then on Android no longer keeps its own copy of the planner. A new phone gets it from
  your account. Before you have set up sync, an exported file is the only copy.
- An older copy that Android made of the offline app may still exist in your Google account. Whether Android
  removes it is not confirmed. It holds no account data.

### Google

Add an Android client for `app.dayflow` with the SHA-1 of your existing debug key, in the **staging** project,
next to the Web client whose ID the server uses ([Staging clients](GOOGLE_SETUP.md#staging-clients)). Read the
SHA-1 as in [GOOGLE_SETUP](GOOGLE_SETUP.md#windows-command-prompt).

Three things must fit together: the application ID, the SHA-1 of the certificate that signed the APK, and the
Web client ID, which is the same in the app and on the server. If one does not fit, only Google sign-in fails.
Email and password still work.

### Tests and documents

| File | Change |
| --- | --- |
| `composeApp/…/account/wipe/WipeInventoryTest.kt` (below `apps/mobile`) | `everydayNeverMeetsTheMigration` and `everydayNeverMeetsTheWipe` prove the isolation by folder names. Replace them: the calls are in `src/main`, once each, and only `src/devDebug` contains the stand-in for Google |
| `apps/mobile/AGENTS.md`, `README.md` (build channels), `docs/CI.md` | The rules for everyday |
| `V3_SPEC.md` section 8, AC-DS1, AC-DS5; `AUTHENTICATION.md` section 8; `ARCHITECTURE.md` | "Until V3-19" ends |
| `STAGING_RUNBOOK.md` | E5: add the property with the client ID to the build command. G3: the version code is no longer the same |
| `V3_ACCEPTANCE.md` | Rows AC-AU2, AC-SY6, AC-DS1, AC-DS2, AC-DS4 and AC-DS5 name files or tests that move, change or go. Name the new ones |

Search for `everyday` and `D-166` once more, so that no comment promises an offline app.

**Before merging run `pnpm run infra:staging:validate`.** It checks every file and test that `V3_ACCEPTANCE.md` names. A pull
request that changes only `apps/mobile` and `docs` does not start that check on GitHub: it would fail on `main` after the merge, and
*Deploy staging* would then refuse the revision.

## The guard after activation

Today `checkMergedManifests` fails when everyday can connect. After activation it must fail when everyday connects
**in any other way than approved**. It keeps running before every APK is packaged, and it keeps literal
values. There is no property, environment variable or flavor that skips it.

| Check in `CheckMergedManifest` | Today, everyday | After activation, everyday |
| --- | --- | --- |
| `identityViolations` | ID `app.dayflow`, name and icon | The same, plus: the version code is at least 2 |
| `permissionViolations` | `INTERNET` is refused | Exactly the old list plus the [new permissions](#new-permissions-and-components); a missing one fails too |
| `componentViolations` | Exactly the old list | Exactly the old list plus the new components, each with its exported state, permission and filters |
| `connectedAttributeViolations` | Network and backup attributes are refused | Removed; `connectedResourceViolations` takes its place |
| `connectedResourceViolations` | Dev only | Everyday too: the seven exclusions exactly, and for the network only `base-config cleartextTrafficPermitted=false …`, without the emulator's host |
| `dependencyViolations` | Connected libraries are refused | The five approved libraries must be there; any other HTTP engine is refused |
| `namespaceViolations` | Dev only | Unchanged: Dayflow Dev must not take everyday's names |
| `buildConfigViolations` | Accounts off, no address, no client ID | Accounts `true`, the address **equal to** `https://dayflow-api.mihaylov.io`, the client ID empty or of the right form |

`APPROVED_PERMISSIONS`, `APPROVED_COMPONENTS` and `APPROVED_INITIALIZERS` are the approved list. Extending it needs your
approval, and approving this change is that approval. So look at this list in the pull request.

Prove the new checks before merging: break each one once, locally, and see the build fail. For example another
address, a missing exclusion, plain HTTP allowed, a removed permission.

### New permissions and components

Read from the merged manifest of the current Dayflow Dev debug build. **Read them again from the everyday
manifest at activation**, for debug and release: a library update can change them.

Permissions: `INTERNET`, `ACCESS_NETWORK_STATE`, `WAKE_LOCK`, `FOREGROUND_SERVICE`, `USE_BIOMETRIC` and `USE_FINGERPRINT`, all
`android.permission.…`. Android grants all six without asking. The last five come from the libraries.

| Component | Exported | Protected by |
| --- | --- | --- |
| activity `androidx.credentials.playservices.controllers.identityauth.HiddenActivity` | No | |
| activity `androidx.credentials.playservices.controllers.identitycredentials.IdentityCredentialApiHiddenActivity` | No | |
| service `androidx.credentials.playservices.CredentialProviderMetadataHolder` | No | |
| activity `com.google.android.gms.auth.api.signin.internal.SignInHubActivity` | No | |
| activity `com.google.android.gms.common.api.GoogleApiActivity` | No | |
| service `com.google.android.gms.auth.api.signin.RevocationBoundService` | Yes | `com.google.android.gms.auth.api.signin.permission.REVOCATION_NOTIFICATION` |
| service `androidx.work.impl.background.systemjob.SystemJobService` | Yes | `android.permission.BIND_JOB_SERVICE` |
| service `androidx.work.impl.foreground.SystemForegroundService` | No | |
| receiver `androidx.work.impl.utils.ForceStopRunnable$BroadcastReceiver` | No | |
| receiver `androidx.work.impl.background.systemalarm.RescheduleReceiver`, filter `BOOT_COMPLETED` | No | |
| receiver `androidx.work.impl.diagnostics.DiagnosticsReceiver`, filter `androidx.work.diagnostics.REQUEST_DIAGNOSTICS` | Yes | `android.permission.DUMP` |
| startup initializer `androidx.work.WorkManagerInitializer` | | |

## The version code

**Finding.** Every build so far has version code 1. Android sees no difference between an old and a new APK, so
it would install the old one over the new one without a warning. The old app then cannot open the newer database: it
says *Couldn't load tasks for this week.* The data stays, and the new APK installed over it brings everything back.

**Recommendation.** Use **2** for the activation, and raise it by one for every APK that goes to your phone afterwards.

| It does | It does not |
| --- | --- |
| Make Android [refuse a lower version](https://developer.android.com/studio/publish/versioning) over a higher one, so an old APK cannot replace the new app by accident | Make the old app able to read the new database |
| Tell the two builds apart, on the phone and in the preview of a backup | Stop someone who removes the app first, or who uses `adb install -d`, which [allows a downgrade](https://developer.android.com/tools/adb) |
| | Protect between two builds with the same number |
| | Replace the export before an update |

If a tool refuses because of the version, it may offer to uninstall. **Say no.** Uninstalling deletes the planner.

Dayflow Dev gets the same number, because both apps take it from `defaultConfig`. That does no harm.

## The upgrade from the offline app

What happens on the phone, in this order:

1. **Installing** replaces the program and keeps all data.
2. **The first opening** brings the database to the current version. This works in the background of the first screen
   and removes nothing. The old app cannot open the database afterwards.
3. **Nothing is sent.** Without a session the app has nothing that it could connect with. Changes are not
   recorded for synchronization yet either.
4. **You sign in** when you want to. This alone uploads nothing.
5. **You set up sync**, and confirm whose data it is.

### When existing data is found

The app looks at its own database at every start, after every sign-in and before every synchronization. "Data" is
anything apart from the six default categories in their original form. One task, one list, one renamed
category is enough.

| This phone | What you see | What happens by itself |
| --- | --- | --- |
| Has data, nobody signed in | Your planner, as before. *Profile* says *Not signed in*, *You can keep planning without an account.* and *The tasks on this device stay only here: nothing is uploaded. After you sign in, you choose whether to add them to your account.* | Nothing |
| Has data, signed in, sync not set up | Your planner. *Profile* says *This device's data isn't synced yet.* and *Nothing is uploaded until you confirm it.*, with **Set up sync** | Nothing |
| Has no data, nobody signed in | *Welcome to Dayflow*. The planner opens after the sign-in | Nothing |
| Has no data, signed in | The first download | The account's data arrives |

**Stop** if your phone shows *Welcome to Dayflow* instead of your tasks: then the app did not find your data. Do not
sign in. Export is not possible there either, so leave the app installed and go to [recovery](#recovery).

### Whose data it is

**Set up sync** first asks the server whether the account is empty. Then it shows the counts of this phone and
asks *Upload this device's data to … ?* with your email address, and *Only continue if this data belongs in that
account.* After that it offers *Export a backup first*. You can skip that, but do not.

If the account already has data, there is no upload question. You choose *Use account data on this device* or *Add
this device's data*. For the first phone and a new account this must not happen: stop and find out why.

You can cancel until the account has accepted the upload. An interrupted upload continues by itself. The app
keeps its own backup from before the upload until you log out. The reasons for these rules are P-101 in
[DECISIONS](DECISIONS.md#proposed-defaults-for-review), approved as D-213.

### Your planner before you sign in

This is decided (D-209), and the code already does it:

- A phone **without** data needs an account (D-159). There is no guest mode.
- A phone that **already has a planner** keeps it usable without signing in until its data is moved. You can check the
  upgraded app before anything leaves it, and a problem of the server or the sign-in does not lock you out.
- *Profile* offers signing in and then moving the data. Nothing is uploaded before you confirm whose data it is.
- Once the phone belongs to an account, it also works offline. When a session ends, the data stays; logging out
  removes the planner from the phone after you confirm it.

## Checks before the phone

### The signer

[Step F1](STAGING_RUNBOOK.md#f1-a-fresh-export-away-from-the-phone) copies the installed APK from the phone, and
[step F3](STAGING_RUNBOOK.md#f3-compare-identity-and-signature) compares the certificates. Both only read, so you can do
them at any time before stage F.

- **Expect:** the same *certificate SHA-256 digest* for the installed and the new APK, and one signer each.
- **Stop** if they differ. No setting repairs that; only the right keystore does.

### The update on an emulator

Do this **twice**, each time in a **new, empty** emulator with Google Play and, if you can, the Android version of your
phone:

| Run | New APK | When | Steps |
| --- | --- | --- | --- |
| 1 | Today's offline everyday app, built from `main` | Before your go-ahead: it is part of the evidence of [step E1](STAGING_RUNBOOK.md#e1-review-the-evidence) | 1 to 4, 7 and 8 |
| 2 | The activated everyday app | [Step E6](STAGING_RUNBOOK.md#e6-the-new-apk-on-an-emulator), after the build and before the phone | All |

Run 1 proves the key, the update and the database upgrade without connecting anything. Set `BUILD_TOOLS` and
`NEW_APK` as in step E5, and copy the installed APK from the phone as in step F1.

1. Install the old app and look at it. Windows Command Prompt:

```bat
adb devices
adb -s <emulator-serial> install "<backup-folder>\dayflow-installed.apk"
adb -s <emulator-serial> shell dumpsys package app.dayflow | findstr "versionCode firstInstallTime"
```

   If the installation fails with `INSTALL_FAILED_TEST_ONLY`, *Run* in Android Studio made the installed app, as a
   [test APK](https://developer.android.com/tools/adb). Then use `install -t`, here and in steps 5 and 7: only in the emulator,
   and only for this old file. In step 5 this message is not yet the expected refusal: repeat with `-t`.
2. In the old app create invented data: tasks in two weeks, one in the Backlog, one with subtasks, a repeating
   task, a list, a goal, a category of your own and a reminder in about 20 minutes. Collapse one category. Then
   export a backup and write down what you see.
3. Turn on flight mode in the emulator. `adb` keeps working. Install the new app over the old one:

```bat
adb -s <emulator-serial> install -r "%NEW_APK%"
adb -s <emulator-serial> shell dumpsys package app.dayflow | findstr "versionCode firstInstallTime"
```

   - **Expect:** `Success` and the **same** first install time as before. In run 2 also version code 2.
4. Open it. **Expect:** everything from step 2, the category still collapsed. In run 2 also *Not signed in* under
   *Profile*. Wait for the reminder: it comes.
5. Run 2 only. Try to go back:

```bat
adb -s <emulator-serial> install -r "<backup-folder>\dayflow-installed.apk"
```

   - **Expect:** a failure that names a version downgrade, and the new app still opens with its data.
6. Run 2 only. Turn flight mode off. Sign in with **Google**, with the account that [step B5](STAGING_RUNBOOK.md#b5-secrets) keeps for this
   run. Set up sync. **Expect:** the same counts, *Sync is set up*. This is the first real test of the Google client
   for `app.dayflow` (AC-AU17). If it says *Your account already has data*, the account was used before: this is no fault of the
   app. Invite another one (B5) and repeat the run in a new emulator.
   - Optional: delete this test account in the app now. After step 7 no app is left that knows it.
7. Rehearse the last resort (AC-MG12), on this emulator only: remove the app, install the old APK, restore the export
   of step 2. **Expect:** everything from step 2.
8. Wipe the emulator.

- **Stop** at any difference in steps 3, 4 or 7. Your phone is not ready for this APK.

Record the date, the two SHA-256 of the APKs, the certificate, and the result of each step.

## Recovery

| What happened | What to do |
| --- | --- |
| The installation fails | Nothing changed. The old app is still there. Do not uninstall |
| The app opens, but something is missing | Do not sign in. Turn on flight mode and export. Compare with the export of F1 |
| The app shows *Welcome to Dayflow* or does not open | Leave it installed; the database is still there. Build a corrected app with the same key and a higher version code, and install it over this one |
| The upload does not finish | Wait, or cancel. The planner stays usable. It continues at the next connection |
| *Couldn't set up sync*, or the account refused the data | Your tasks are still on the phone. Export, then look at the server |
| Wrong account | Before the upload is accepted: cancel. After it: stop, export and do not repeat it with another account. Removing data from the wrong account is a decision of its own |

The export of [step F1](STAGING_RUNBOOK.md#f1-a-fresh-export-away-from-the-phone) can always be restored by the **old** app.
The new app can restore it without an account only where it already has data. An **empty** new app opens at *Welcome to
Dayflow* and has no *Backup and restore* before you sign in. There, restore in the old app first and install the new one
over it, as in [step F2](STAGING_RUNBOOK.md#f2-prove-that-the-export-can-be-restored).

## Rollback

There is no switch that turns the connected app into the offline one. In this order:

1. **Flight mode.** The app is then an offline planner. Unsent changes wait.
2. **A corrected everyday app**, same key, higher version code, installed over the current one. This also works for
   going back to an app without network: revert the activation in Git, but **keep the current database version and
   use version code 3**. An offline build of the current code can open the database.
3. **The old APK** only as a last resort: remove the app, install the copy, restore an export. This deletes the phone's
   data first. See [step G3](STAGING_RUNBOOK.md#g3-the-app-on-the-phone).

Way 2 without network is not tested. Two things need care: the guard must be the offline one again, and changes
recorded while the phone was connected stay recorded, unsent. Try it on an emulator that has set up sync
before you use it on the phone.

## What is proven, and what is not

| Statement | Evidence today |
| --- | --- |
| The everyday app cannot connect | `checkMergedManifests` in every build |
| Accounts, sync and migration code works | Dayflow Dev: host tests, emulators, a disposable local server |
| A database upgrade keeps the data | Migration tests, and one trial in an emulator: v2.1, then the new **offline** everyday app, invented data ([record 1](V3_ACCEPTANCE.md#records-of-this-task)) |
| The everyday app with these changes builds and works | **Nothing.** It does not exist yet |
| The update of the APK on your phone, and the activated app, keep your data | **Nothing** until the emulator check above and [step F2](STAGING_RUNBOOK.md#f2-prove-that-the-export-can-be-restored) |
| Google sign-in for `app.dayflow`, the staging server, a physical phone | **Nothing** until the release stage |
