# Google sign-in setup and account deletion operations

V3-05 implements server authentication. The owner creates the OAuth clients. The `dev` build (`app.dayflow.dev`) exists since V3-10; Credential Manager is in it since V3-14 and needs the Web client ID in the Gradle property `dayflow.dev.googleServerClientId`. No changes to the current Android installation are needed for backend tests.

## Configure Google Cloud

1. Open [Google Cloud Console](https://console.cloud.google.com/). In the project selector choose **New project**, name it Dayflow development, select the appropriate organization or location if requested, create it and switch to that project. Keep the Web and Android clients for one environment together. Create a second project for private staging before the release stage (D-202), and a third for public production before a Play Store release.
2. Open **Google Auth Platform**. On Overview or Branding choose **Get started** if prompted. Supply the Dayflow app name, support address, **External** audience for personal accounts, and a monitored developer contact. Review and accept the user data policy, then create the configuration. For public production, complete branding, domain and policy information and any verification Google requests. See [consent configuration](https://developers.google.com/workspace/guides/configure-oauth-consent).
3. Keep development and private staging in **Testing**. In **Data Access** use only basic OpenID Connect identity scopes (`openid`, `email`, `profile`). Under **Audience → Test users → Add users**, enter authorized accounts and save when applicable. [Basic sign-in is exempt from the usual tester restriction](https://support.google.com/cloud/answer/15549945?hl=en). Dayflow still enforces its own registration list. No Gmail API, service account or browser redirect is involved.
4. Under **Clients → Create client**, choose **Web application**, name it for the environment and leave JavaScript origins and redirect URLs empty. Click **Create**. Copy just the Web client ID. This is both the Credential Manager server client ID and the backend's sole expected audience. Do not copy a secret or download a credentials file. See [Google's Android walkthrough](https://codelabs.developers.google.com/sign-in-with-google-android).
5. Obtain the signing SHA-1 below. In **Clients → Create client → Android**, give the client a distinct name, enter the exact application ID and corresponding SHA-1, and create it. Repeat for every signing certificate actually used with that ID. [Android OAuth clients](https://developers.google.com/workspace/guides/create-credentials) register the app and signer pair. Never substitute their IDs for the Web audience.

| Environment | Application ID | Signing certificate |
| --- | --- | --- |
| Development | `app.dayflow.dev` | Owner debug certificate of the `dev` flavor (variant `devDebug` in the signing report). |
| Everyday | `app.dayflow` | Current owner debug certificate for a debug APK. Register the actual release certificate if signing changes. Private activation uses the staging project and waits for V3-19 and the owner's go-ahead (D-203). |

### Windows Command Prompt

The current [Android application module](../apps/mobile/androidApp/build.gradle.kts) declares the `everyday` (`app.dayflow`) and `dev` (`app.dayflow.dev`) flavors without a custom signing configuration, so both debug builds use the same debug certificate. Each application ID still needs its own Android client. Keep a secure backup of the existing debug keystore before upgrades. Do not recreate it. Run on the machine that signed the installed build.

```bat
cd /d "%USERPROFILE%\Programming\Dayflow\apps\mobile"
set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
gradlew.bat :androidApp:signingReport
"%JAVA_HOME%\bin\keytool.exe" -list -v -alias androiddebugkey -keystore "%USERPROFILE%\.android\debug.keystore"
```

Read the **SHA1** for the relevant variant and compare it with the keytool output. If Gradle reports a different store, use that path and alias. For a self-signed release, replace both placeholders in the following command and enter the password only at the prompt.

```bat
"%JAVA_HOME%\bin\keytool.exe" -list -v -alias YOUR_ALIAS -keystore "PATH_TO_RELEASE_KEYSTORE"
```

For Play App Signing use the **app signing** SHA-1 in Play Console's App integrity page. The upload key can differ. See [Google's fingerprint instructions](https://developers.google.com/android/guides/client-auth).

## Staging clients

Private staging has its own Web client and its own Android clients for `app.dayflow.dev` and, at activation, `app.dayflow`. Google allows one Android client per application ID and SHA-1 pair, so a pair that is already registered in the development project must be moved, not duplicated; check this before activation. Staging reads its Web client ID from the Parameter Store parameter `google-web-client-id` ([parameters.tsv](../infrastructure/staging/parameters.tsv)), never from the repository; without it only Google sign-in is off. The [staging runbook](STAGING_RUNBOOK.md#b4-gmail-and-google) says when to create the clients. Moving a pair means deleting its client in the development project first, which ends Google sign-in for that build there. Whether Google refuses a second project, and with which message, is not confirmed from its documentation. The live check below against staging belongs to the release stage.

## Configure and verify the backend

Use the [backend setup](../README.md#local-development-database-external-postgresql-18) and the existing private database and SMTP settings. In the backend process environment or the ignored `apps/backend/.env`, set `GOOGLE_WEB_CLIENT_ID` to the complete Web ID ending in `.apps.googleusercontent.com`. Keep `REGISTRATION_EMAILS` restricted to invited addresses. Restart the backend. Omission disables Google with HTTP 503 `google_unavailable`. Malformed configuration fails startup. Outbound HTTPS access to Google's public signing keys is required for live verification. No OAuth client secret is read.

After the merged migrations are installed from main, a local development process can be started from the repository root in Command Prompt. Replace the sample value locally.

```bat
set "GOOGLE_WEB_CLIENT_ID=123456789-example.apps.googleusercontent.com"
pnpm --dir apps\backend run build
pnpm --dir apps\backend run start
```

For a live check when Android is available, use an invited test account and a dedicated installation. Request a fresh sign-in nonce and pass it with the Web client ID to [Credential Manager](https://developer.android.com/identity/sign-in/credential-manager-siwg-implementation). Submit the ID token, nonce and installation UUID to the [Dayflow operation](AUTHENTICATION.md#13-endpoints) over HTTPS. Try invited verified Gmail, Workspace and third-party accounts. The first two can register immediately. A new third-party user must receive HTTP 202 `mailbox_verification_required` and [prove mailbox control](AUTHENTICATION.md#third-party-mailbox-proof) before getting a session. Check resend with a new nonce, reject the old attempt and verify that a returning subject reaches the same account without another code. Reject nonce replay in all cases. Verify a different environment's audience is refused. Repeat for each signed build at its activation gate. Keep tokens out of terminals, logs and reports. Local tests use ephemeral signing keys and captured mail. They cannot verify console configuration, certificate registration or live Google responses.

## Run and monitor the purge

Only run this **destructive maintenance command** against the intended deployed database with the matching build and normal backend configuration. It is separate from application startup and the after-merge migration checks. Never run it against persistent development data as a test.

```bat
pnpm --dir apps\backend run purge
```

Run regularly, for example hourly. Ordinary access stops immediately. Cancellation closes at the exact 30-day deadline even if cleanup runs later. Monitor exit status, last successful completion and the number removed (JSON event `account_purge`, field `count`). Failure emits `account_purge_failed` and exits nonzero. The command needs normal SMTP configuration but sends no mail. It reads up to 100 candidates at a time against the start-time cutoff. Alert on missed runs or failures. Check database connectivity, configuration and deployed migrations, then rerun the same command. Each deletion rechecks eligibility under lock. A failed transaction rolls back, completed deletions stay committed and retries skip cancelled or absent accounts. V3-05 installs no scheduler. Private staging has one, prepared by V3-18 and not deployed yet: `dayflow-purge.timer` runs the purge every hour, and an alarm reports a failed run or three hours without a successful one. After a restore of the server database the purge is held until the operator has checked the pending deletions ([RECOVERY](../infrastructure/staging/RECOVERY.md#promote-the-copy)). See [account deletion](AUTHENTICATION.md#11-account-deletion-and-recovery) for the user flow.
