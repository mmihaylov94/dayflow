# Dayflow accounts and authentication

> **Current staging (31 December 2026).** [Shared EC2 setup](../infrastructure/shared-staging/README.md) supersedes the dedicated AWS deployment and separate activation gate. GitHub Packages, Compose, local `.env` and shared PostgreSQL are the deployment path. Everyday now connects over HTTPS. Earlier rollout steps below are historical wherever they differ.

> **3.1.0.** Both apps have accounts, and the planner opens only for a signed-in person, also a planner from before
> accounts (D-224, D-225; [V3_1_SPEC](V3_1_SPEC.md)). An ended session closes the planner and keeps its data. There is
> no *Sync now* and no sync status. Where this document says that the planner stays usable without a sign-in, that a
> banner asks to sign in, or that the everyday app has no accounts, it describes 3.0.0 or earlier.
> [Android in 3.1.0](ARCHITECTURE.md#android-in-310) describes the gate.

V3-04 implements backend email accounts and sessions. V3-05 adds server-side Google sign-in, linking, deletion and recovery. V3-14 adds accounts and sign-in to the Android dev app. V3-15 and V3-16 add synchronization, binding of a fresh installation and the account controls to the dev app; they were run on two emulators with a test stand-in for Google. Real Google sign-in, mail delivery and staging are release checks. The everyday app has no accounts until V3-19.

## 1. Status and scope

This document specifies Dayflow accounts for v3: registration and sign-in, Google sign-in, linking, sessions, credential storage on Android, offline access and revocation, sign-out, deletion, the registration restriction, the planned endpoints, threats and the main flows. The user-visible behavior and acceptance criteria are in [V3_SPEC](V3_SPEC.md#4-accounts-and-authentication); the synchronization protocol, including the account binding's role in migration, is in [SYNC_PROTOCOL](SYNC_PROTOCOL.md).

The everyday Android application stays offline. The owner approved P-64, P-65, P-68 and P-73 on 2026-12-18. P-66, P-67 and P-72 were approved on 2026-12-19, P-96 on 2026-12-20, and P-69, P-70, P-71 and P-90 on 2026-12-27. The [decision log](DECISIONS.md) records every approval.

## 2. Requirements and defaults

**Confirmed requirements [C]**

| Requirement | Decision |
| --- | --- |
| A Dayflow account is mandatory; there is no anonymous or guest mode. A planner from before accounts is kept and opens after sign-in (3.1.0) | D-159, D-225 |
| First use requires an internet connection | D-159 |
| Google sign-in supports registration and returning users | D-159 |
| A previously authenticated user keeps offline planner functionality | D-159, D-165 |
| Existing local data is preserved during the migration | D-164 |
| One account can be used on multiple devices | D-164 |
| Mandatory authentication is not activated in the everyday installation before the backend and migration are ready | D-166 |

**Mechanisms and proposals**

| Topic | Proposal | Section |
| --- | --- | --- |
| Authentication library and containment | P-64 | [3](#3-architecture-and-library-containment) |
| Email and password, verification, recovery | P-65 | [4](#4-email-and-password) |
| Native Google sign-in | P-66 | [5](#5-google-sign-in) |
| Linking and duplicate prevention | P-67 | [6](#6-account-linking-and-duplicate-prevention) |
| Sessions | P-68 | [7](#7-sessions) |
| Credential storage on Android | P-69 | [8](#8-credential-storage-on-android) |
| Offline access, revocation, switching and isolation | P-70 | [9](#9-offline-access-and-revocation), [10](#10-sign-out-switching-and-isolation) |
| Logout with pending changes | P-71 | [10](#10-sign-out-switching-and-isolation) |
| Account deletion and recovery | P-72 | [11](#11-account-deletion-and-recovery) |
| Registration restriction during private use | P-73 | [12](#12-registration-during-private-use) |
| Device backup and transfer exclusions | P-90 | [8](#8-credential-storage-on-android) |

## 3. Architecture and library containment

P-64, approved on 2026-12-18. V3-04 uses the custom NestJS fallback. The public surface consists solely of Dayflow controllers under `/v1/auth` and `/v1/account`. No Better Auth dependency, router, wrapper or plugin is installed in Dayflow. Keep `expo`, `organization`, `oidc-provider`, `mcp` and `magic-link` out. V3-05 verifies a Google token and consumes a server-issued nonce exactly once.

### Spike criteria

The 2026-12-19 probe used npm's current [stable 1.7.31](https://github.com/better-auth/better-auth/releases/tag/v1.7.31) on the stable line. It clears the [1.7.16 OTP race fix](https://github.com/better-auth/better-auth/security/advisories/GHSA-2f9c-7xj7-gh55). Check [upstream advisories](https://github.com/better-auth/better-auth/security/advisories) before any re-evaluation. The isolated production dependency audit found no known vulnerabilities. See Kordrun task `2026-12-19-v3-04-backend-accounts-core`, `evidence/002-spike.md`, for the probe.

Node 26.13.1, pnpm 11.29.1, NestJS 12.7.2 ESM provider, Prisma 7.10.1 and PostgreSQL 18 ran against a guarded, disposable schema in `dayflow_test`. The library server API worked without mounting its HTTP routes. Each criterion had to pass.

| Criterion | Observed outcome |
| --- | --- |
| 1. Hash at rest | Fail. The session row contained the returned token. Lookup uses equality on that value, so a write hook alone cannot protect it. |
| 2. Absolute cap | Fail. With [sliding renewal](https://better-auth.com/docs/concepts/session-management), a live row aged 367 days was accepted and extended. |
| 3. Installation uniqueness | Fail. Two logins with the same installation header left two live rows. |
| 4. Revocation | Pass. With revokeSessionsOnPasswordReset enabled, reset left zero sessions. |
| 5. Single-use nonce | Fail. The [ID token path](https://better-auth.com/docs/authentication/google) issued two sessions for the same synthetic token and nonce with a stubbed Google verifier. No Google credentials or real identity were used. |
| 6. Prisma ESM | Pass. The adapter persisted, read, renewed and revoked sessions. |

The custom module uses Node's asynchronous Argon2id with independent salts and [OWASP parameters](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html) (19 MiB, two passes, parallelism one). The mail port hands committed messages to SMTP asynchronously. Delivery errors log a fixed message only. There is no durable delivery queue. If delivery fails or the server exits before dispatch, request a new code within the same limits. See [Mailpit](MAILPIT.md).

## 4. Email and password

P-65, approved.

- **Email.** Normalized by trimming and lowercasing (no Gmail dot stripping) and unique across accounts.
- **Password.** 12 to 128 characters, with no composition rules. The backend hashes the exact password with Argon2id.
- **Codes, not links.** Verification and password reset use 6-digit email codes, because there is no web application for a link to land on until v5, and magic links have a known abuse class ([section 14](#14-threats-and-mitigations)). A code is single-use and expires after 10 minutes.
- **Password reset** by code signs out every other device (AC-AU6). A password change while signed in does the same ([section 7](#7-sessions)).

### Verification before binding

An invited password registration returns 202. A repeated request for an already verified account changes nothing. A repeated pending registration replaces its password hash only when a new code is issued. Resend keeps the hash. Both supersede the old code and preserve rolling limits. Verification requires the matching password and latest code. Either mismatch costs one attempt. Recheck the invitation before activation. Concurrent submissions serialize on normalized email, and only the transaction that consumes the code creates an account, password identity and first session.

Unknown and pending identities receive the same sign-in error as a wrong password. Reset requests and verification resends answer 202 even when ineligible, locked or capped. Reset confirmation accepts a new password and code in one transaction. It revokes all sessions because there is no authenticated caller to retain. A signed-in change requires the current password and preserves only that session; the dev app offers it on Sign-in methods after a password sign-in, and a wrong current password is not an ended session. No endpoint returns the code.

A password registration stays **pending** on the server until its email code is verified. A pending account gets no session and holds no data, and the device makes no account binding for it ([section 9](#9-offline-access-and-revocation)). Verification creates the first session. Because a pending account never has a session, data or binding, discarding it ([section 6](#6-account-linking-and-duplicate-prevention)) can never affect a signed-in device (AC-AU5, AC-AU8).

### Code limits

Enforced on the server per normalized email and purpose (verification, password reset, re-authentication), in addition to per-IP limits:

| Limit | Value |
| --- | --- |
| Codes sent | At most 5 per hour and 10 per day |
| Wrong attempts per code | At most 5 |
| Lock | 15 failed attempts in 24 hours lock the flow for 24 hours and send an email notice |
| Per IP | Rate limits on every authentication endpoint (AC-OP3) |

Per-code limits alone would allow about 300 guesses an hour across resends; the per-email caps close that gap (AC-AU16). PostgreSQL serializes rolling windows. Each route accepts 120 requests per minute per client IPv4 address or IPv6 /64. IPv4-mapped addresses share the IPv4 bucket. The client address is the address of the connection. Only when that address is in `TRUSTED_PROXY_ADDRESSES` (V3-18) does the last entry of `X-Forwarded-For` count instead, because the proxy itself wrote it; the setting is empty by default, and then forwarded headers are ignored. Sign-in and authenticated password changes also use 10 attempts per 15 minutes per email. Code digests use a server-secret HMAC scoped to address and purpose.

## 5. Google sign-in

Approved P-66 realizing D-159. One flow registers a new user and signs in a returning one (AC-AU2).

- **Android (dev app, V3-14).** [Credential Manager](https://developer.android.com/training/sign-in/credential-manager) (`androidx.credentials` 1.6.0 with `credentials-play-services-auth`) and `googleid` 1.2.1. The Sign in with Google button uses `GetSignInWithGoogleOption`; there is no automatic request for previously authorized accounts.
- **Nonce.** The app gets a single-use nonce from `POST /v1/auth/google/nonce` and passes it unchanged to the credential request. Specify `purpose` as `sign_in`, `link` or `deletion`. The latter two require a valid session and bind the proof to its token digest. Each 256-bit random challenge expires in five minutes. Present both `idToken` and `nonce`. After signature and nonce comparison, one conditional database delete consumes the digest for this purpose and session. A later account or password failure cannot roll that consumption back. Always fetch a fresh challenge for a retry.
- **Server verification.** The backend verifies the ID token's signature against Google's keys, `aud` (the web client ID), `iss`, `exp` and the nonce, using [jose](https://github.com/panva/jose) with RS256 and Google’s rotating public keys from a fixed JWKS endpoint ([Verify the Google ID token](https://developers.google.com/identity/gsi/web/guides/verify-google-id-token)). Require a non-future issue time, a single matching audience, a valid subject and a verified email on every proof. Invalid proofs return `invalid_credentials` without payload details. The identity key is (`google`, `sub`), never the email. `email_verified` and `hd` are read for linking ([section 6](#6-account-linking-and-duplicate-prevention)).
- **New accounts.** Require a verified Google email and a current invitation. Verified Gmail and Workspace addresses can register directly. For other verified addresses, require [fresh mailbox proof](#third-party-mailbox-proof). Reject unverified claims. A returning linked subject skips mailbox proof.
- **Account name (D-226).** The account has an optional name that is only shown. It is never unique, never compared with an identity and never used to find, link or merge accounts.
  - **Google name.** It is read from the `name` claim of the verified ID token, never from a value the app sends, and stored only while the account has no name: when the account is created, when a third-party mailbox is proven (the attempt keeps its own name until then), at a later sign-in and when Google is linked. A changed Google name never replaces a stored one. A missing, blank or unusable claim is ignored and never fails the sign-in; a long one is cut.
  - **Chosen name.** Registration with a password may send `displayName`; it reaches the account when the email is verified. A new registration for the same address replaces it, or clears it when it sends none, and an authoritative Google sign-in drops it with the unproven registration. `PATCH /v1/account` replaces any stored name, from either source.
  - **Form.** Runs of whitespace become one space and the ends are trimmed. The rest is 1 to 100 code points without control characters; otherwise the request is 400 `invalid`. Names are never logged.
- **Registration restriction** applies when a Google sign-in would create an account ([section 12](#12-registration-during-private-use)).
- **Rejected:** a browser OAuth redirect (worse experience, redirect handling, the OAuth-state abuse class in [section 14](#14-threats-and-mitigations)).

### OAuth clients and signing

- One **Android OAuth client per application ID and signing SHA-1**: `app.dayflow` (everyday) and `app.dayflow.dev` (dev). The **web client ID** is the server audience and the value the app passes as its server client ID.
- Use separate clients per environment. The ID-token flow needs only `GOOGLE_WEB_CLIENT_ID`. Omit it to disable Google access. See the [Google Cloud and Windows setup guide](GOOGLE_SETUP.md).
- The owner creates the clients in Google Cloud during [V3-05](V3_TASKS.md#v3-05--backend-google-sign-in-linking-and-deletion). Live Google sign-in will be verified on `app.dayflow.dev` first and on `app.dayflow` at the gate (AC-AU17).
- **Signing key.** The everyday installation is a debug build signed with the owner machine's debug keystore. Both app updates and Google sign-in depend on that keystore, so it must be backed up and its SHA-1 registered (V3-19). Release signing before the gate is worth considering ([risk 8](V3_SPEC.md#11-risks-and-mitigations)).

### Third-party mailbox proof

[Google's verification guidance](https://developers.google.com/identity/gsi/web/guides/verify-google-id-token) warns that a third-party mailbox can change owners after Google verifies it. P-67 as revised in V3-05 F001 requires a new proof of control.

1. For a new, eligible third-party address, `POST /v1/auth/google` consumes the Google nonce and returns HTTP 202 with `status: "mailbox_verification_required"` and a private, random 256-bit `challengeToken`. This response never includes a session or cancellation credential. The server sends a six-digit code after commit. A pending attempt creates no account, permanent identity, device, session or recovery rights.
2. Keep the handle private and transient. Submit only `challengeToken`, the original `installationId` and `code` to `POST /v1/auth/google/verify` within ten minutes. The server stores a keyed digest of the handle with the verified subject, normalized address and installation in the verification row. It stores neither raw tokens nor plaintext codes. Under subject then email locks, it rechecks the entire binding and consumes the proof once. It rechecks invitation, subject ownership, account (including deletion grace) and pending password state before creating the account, Google identity and first session together. Only HTTP 200 grants a session.
3. Invalid, stale, spent, exhausted or mismatched attempts return `invalid_code` (400). A valid proof with a withdrawn invitation or conflicting owner is consumed and returns `registration_closed` (403) or `identity_conflict` (409). No completion can link, restore or replace an account. A 202 with `cancellationToken` is exclusively [deletion recovery](#11-account-deletion-and-recovery).
4. To resend, repeat Google sign-in with a new nonce and token. Password and Google registration share the [verification limits](#code-limits), including recent code history, failed attempts, lock and notification. Reset and deletion remain separate. A successful new issue replaces the code and binding together. A password issue can supersede an unfinished Google attempt, but cannot spend its code. A pending password blocks third-party Google registration. Suppressed Google sends give the same response shape with an unusable handle and leave any live attempt intact. Keep the earlier attempt available for its original code. Network throttling returns 429.
5. Success, replacement, exhaustion or lock removes the old binding. Expiry is enforced on access even without cleanup. An expired submission clears its binding. Registration issue requests clear up to 32 expired Google bindings at a time, oldest first, skipping locked rows. Challenge cleanup reclaims rows a day after code expiry to preserve rolling limits. Cleanup is opportunistic, so idle periods can delay physical removal.

## 6. Account linking and duplicate prevention

Approved P-67. There is never more than one account per normalized email (AC-AU7), and a Google identity (`google`, `sub`) belongs to at most one account.

Google is **authoritative** for an email when the address ends in `@gmail.com` or the token carries an `hd` (Google Workspace) claim ([Google OpenID Connect reference](https://developers.google.com/identity/openid-connect/reference)).

The matrix assumes active accounts. During deletion grace, only a linked identity can obtain a cancellation credential. New links are rejected. Replacing a pending registration requires a current invitation.

| Google sign-in finds | Condition | Result |
| --- | --- | --- |
| An account already linked to this (`google`, `sub`) | Verified Google proof | Signs into the original account even if the claimed email changed. No rename or merge. |
| No account or pending password | Invited, verified Gmail or Workspace with a signed hosted-domain claim | Creates account and session directly |
| No account or pending password | Invited, verified third-party mailbox without Google authority | Requires a new mailbox code before creating the account or session |
| No account | Outside the invitation list | Registration closed |
| No account with this email | `email_verified` false | Refused, with a pointer to email registration |
| A verified account with this email | Google authoritative and `email_verified` true | Links Google to that account and signs in |
| A verified account with this email | Otherwise | Refused: the user signs in with the password, then links Google |
| A **pending** (unverified) password account with this email | Google authoritative and `email_verified` true | Discards the pending account and creates the account from Google |
| A pending password account with this email | Otherwise | Refused until the email is verified |

A different Google subject can never replace an existing link. A conflict returns `identity_conflict`. For explicit linking, authenticate the password account and submit the current password and a fresh session-bound Google proof with the same normalized verified address. A repeat with the same subject and valid proofs is safe. Unverified Google proofs always fail before account selection. Clients can offer email registration without disclosing whether the address exists.

A third-party mailbox code authorizes new registration only. It never substitutes for the existing password when linking.

In the dev app (V3-16), Sign-in methods offers Add Google after a password sign-in. The server does not report which methods an account has, so the app shows only how this device signed in, and it cannot add a password to an account made with Google. For the same reason it offers Change password only after a password sign-in.

Discarding the pending account defeats pre-registration takeover, where an attacker registers the victim's email before the victim first uses Google ([section 14](#14-threats-and-mitigations)). A pending account holds nothing ([Verification before binding](#verification-before-binding)), so nothing is lost. Always linking by email (takeover) and never linking (duplicate accounts) were rejected.

## 7. Sessions

P-68, approved.

- **Opaque bearer tokens**, one per device: random 256-bit values sent as `Authorization: Bearer`. There is no JWT and no separate refresh token.
- **Stored hashed** on the server as a digest only.
- **Expiry.** 60 days sliding, renewed on use at most once a day, with an absolute cap of 365 days.
- **One session per installation.** Each installation has a `devices` row keyed by its installation ID ([section 8](#8-credential-storage-on-android)); signing in again on the same installation replaces its session.
- **Checked on every request** against the database, so a revocation takes effect immediately.
- **Revocation paths:** Sign out (this device); Sign out other devices; a password change or reset (see section 4); account deletion (all devices).
- **Responses.** A revoked or expired token normally gets 401 `session_revoked`. Active tokens marked at deletion get 401 `account_deleted` while their markers exist ([limits](#offline-devices-after-purge)).
- **Rejected:** JWT access tokens with rotating refresh tokens (revocation lag, token-family complexity, and the refresh-token replay class in [section 14](#14-threats-and-mitigations)).

Password, Google and linked accounts share the same session table and canonical account email. When operations need multiple locks, acquire Google subject, then account email, then installation. Only the read under lock authorizes access. Password attempts for linking and deletion each use a separate 10 per 15 minute window per address. The server validates the stored session for each protected operation. Revocation deletes it. A renewal can only update a live session. Device listings show active installations and identify the caller.

## 8. Credential storage on Android

P-69 with the device backup rules of P-90, both approved on 2026-12-27 (D-197, D-198).

- **Token.** Encrypted with a non-exportable Android Keystore AES-GCM key. The ciphertext and a random **installation ID** are stored in app-private `noBackupFilesDir`. The token is never logged (AC-AU10). As implemented (V3-14, dev only), `noBackupFilesDir/account/` holds `session.bin` (the token, account ID and email, encrypted, with the installation ID as associated data), `installation-id`, and `account.json`, which keeps the account ID and email in plain text so that the device still knows its account after the key is lost.
- **Not used:** `EncryptedSharedPreferences`, which is deprecated ([reference](https://developer.android.com/reference/androidx/security/crypto/EncryptedSharedPreferences)), and plain preferences.
- **Key loss.** If the key is gone or decryption fails, the user signs in again; local data and the account binding are kept, so the same account resumes ([section 9](#9-offline-access-and-revocation)). A failure that may pass (Keystore does not answer, or a file cannot be read) also shows the session as ended, but keeps `session.bin` for the next start. The store never replaces the record of another account; only signing out removes it. A `session.bin` that is lost for good is deleted only when `account.json` names its account.
- **Device backup and transfer (P-90).** Android Auto Backup and device transfer still apply to the whole everyday app, because its manifest sets no backup attributes. Explicit `dataExtractionRules` (API 31 and later) and `fullBackupContent` (API 30 and earlier) exclude `dayflow.db`, the automatic pre-migration backup, the upload snapshot (`files/sync/`), the restore payload directory (`noBackupFilesDir/restore/`, which Android already leaves out of both by location; listed as defence in depth, [Restore payload](SYNC_PROTOCOL.md#restore-payload)), the credential files and the sync preferences from cloud backup and device transfer. They apply to the dev flavor since V3-14 and to everyday at V3-19 (AC-DS4).
- **OS-restored database.** If a database bound to an account has a missing or different installation ID, the operating system restored it from another device: sync is disabled and the user gets the migration choice ([Failure modes](SYNC_PROTOCOL.md#17-failure-modes)).

## 9. Offline access and revocation

P-70, approved on 2026-12-27 (D-197), realizing D-159 and D-165.

- **Offline use is gated by the local account binding, not by the token.** The binding (`sync_state`: account ID, email, `binding_state`) has the states `none`, `migrating` (an upload or bootstrap in progress) and `bound`. Only `bound` counts as signed in. A verified session alone leaves the binding `none`. Every path to `bound`, the fresh-install bootstrap included, starts with a transaction that sets `migrating` and turns capture on, so writes made meanwhile are captured; `bound` is set only when that upload or bootstrap commits. There is no direct step from `none` to `bound` ([Existing data migration protocol](SYNC_PROTOCOL.md#14-existing-data-migration-protocol)).
- **Planner gate.** The planner opens when the binding is `bound`. It also opens while the binding is `migrating` on a device that has user data: that device's upload or bootstrap is in progress and its edits are captured (AC-MG13). A fresh install, one with no user data, waits until its bootstrap commits.
- **Development order.** V3-14 delivered sign-in, V3-15b binds a fresh installation and gates the dev flavor's planner, and V3-16 delivers the account controls. V3-17 lets a dev installation that already holds data join an account after the user confirms it; until then it stays unbound and local, and Log out only ends the session and forgets the account. The everyday flavor has no accounts until V3-19.
- **Three signals.** An ended session (401 `session_revoked`), a deleted account (401 `account_deleted`) and a sign-in to a different account are kept apart, whether the sync engine or an account call finds them; none removes anything. A new account with the same email is refused with its own reason.
- **Offline.** A bound installation opens the planner, reads and writes without a connection and across restarts, including during a backend outage (AC-AU3).
- **Revocation** is learned at the next server contact (401 `session_revoked`). A positive `account_deleted` signal follows section 11. The planner stays usable, sync pauses, and a banner asks the user to sign in. Signing in to the **same** account resumes with the outbox intact (AC-AU11). An expired session behaves the same way.
- **A deleted account** follows [section 11](#11-account-deletion-and-recovery).
- **Rejected:** locking the planner on revocation (it protects nothing, because the data is already on the device).

The sync status values for these cases are in [Scheduling and status](SYNC_PROTOCOL.md#13-scheduling-and-status).

## 10. Sign-out, switching and isolation

P-70 and P-71, approved on 2026-12-27 (D-197, D-200). Logout is implemented in the development app, since V3-17 also during a signed-in restore and while sync is being set up.

**One account per installation.** Signing in to a different account is refused until the user signs out (AC-AU13). A device belongs to nobody only while neither `session.bin` nor `account.json` exists and the binding names no account. If one of the files exists but nothing readable names the account (a malformed or truncated `account.json`, one without a valid account ID, or a read error), every sign-in is refused, also the same account's, and the new session is ended on the server. The app says that this device's account can't be read and offers Sign out. What names the account is a decrypted `session.bin`, a valid `account.json`, the account binding, or the session in memory; they must all agree with the new session. After a read error the store is asked again before a session is taken, so an error that has passed lets the same account return and still refuses another one. Per-account database files were rejected: they would rewrite the single storage in `DayflowApplication`, the reminders and the backup.

**Isolation on the server.**

- Every query is scoped by the session's account; the account never comes from the request body.
- Every synced table's primary key is (`account_id`, `id`), because IDs are not unique across accounts: the default categories have fixed IDs, and one backup can be restored into two accounts.
- Idempotency records are kept per (account, device).
- Every sync response carries the account ID; a mismatch with the local binding stops sync ([Identifiers and ownership](SYNC_PROTOCOL.md#3-identifiers-and-ownership)).

**Logout with pending changes (P-71).**

1. Logout first tries to sync.
2. If changes are still pending or conflicts are unresolved, the user sees the counts with **Try again** (when sending them is possible), **Export backup**, **Log out and lose them** and **Cancel**. With nothing waiting, the app still asks: **Log out** or **Cancel**. Since 3.1.0, tasks that had not joined the account stay on the device instead of being removed, and only their owner can open them (D-224).
3. Logging out wipes the device and revokes this device's session when the server is reachable. The wipe covers: the database (synced, device-local, staging and journal tables), drafts, preferences, alarms, notifications, the token, the sync state, the automatic pre-migration backup, the upload snapshot file and the restore payload directory (`noBackupFilesDir/restore/`, `.tmp` directories included). Files the user exported are untouched (AC-AU12). The wipe is a whole-data replace and advances the data epoch ([Data epoch](SYNC_PROTOCOL.md#data-epoch)).
4. The welcome screen opens.

**As built.** The last synchronization waits at most 10 seconds and can be cancelled, and the revocation waits at most 5 seconds (limits chosen in run 2); any failure of the revocation is ignored. If more, or something different, is waiting when the user confirms than was shown (the counts, the newest change, the conflict IDs and the time of the editor's unsaved draft are compared), the app asks again, and says why. The steps after the confirmation are:

1. Recount, and atomically write the marker `noBackupFilesDir/logout-pending` with what the user agreed to lose.
2. Stop the sync engine and cancel its scheduled work. The logout waits here, or already at the recount of step 1, for a synchronization transaction that is open, because only then its changes can be counted. This is local work without network, so it has no timer. If the app ends meanwhile, the open transaction is rolled back; before the marker nothing else has changed, and after it the next start counts again, as described below.
3. Let the writes that a screen has already started end, for at most 5 seconds.
4. In one `replace` transaction, count again, clear the tables and add the default categories. If something else is waiting, or a screen is still writing, the transaction is rolled back: the marker is withdrawn, the session, the planner and its reminders are as before, and the question returns. After a deletion on the server no question returns: the data stays on the device, which shows the account as scheduled for deletion. Reminders are cleared under the same lock, only after this commit.
5. Note in the marker that the removal has begun, then ask the server to revoke the session.
6. Clear the credentials, private files and whatever is left of the reminders; the marker goes last.

So nothing can be written between the last count and the removal, and nothing waits for the network before the data is gone. A write that a screen starts later carries the old data epoch and is refused, also after another account has signed in. If the process dies before step 4 commits, the next start counts again and either finishes what was agreed to or withdraws the marker and opens the planner with the logout question on top; it also does the latter when it cannot read the marker. If it dies between the commit and step 5, it finds an empty planner, which is within whatever was agreed to, and finishes. From step 5 on the removal is always finished at the next start, without the network. In the last two cases the session may stay valid on the server. While the marker is there, reminders do nothing and the planner stays loading. During an account deletion whose page was left, the planner is held closed from the start of the removal until the wipe ends; if the removal fails, it opens again. A local restore already running finishes first; one started meanwhile is refused. The installation ID, the Keystore key, WorkManager's own database, the record that notification permission was asked and the outbox's sequence counter stay. Deleted rows can remain in unused database pages.

A running export still reads the data, so the removal waits for it. In the app with accounts an export ends after 2 minutes or with **Cancel export**, and a save screen that closed without an answer is given up when the app is in front again. The backup of a set-up that is exported first has the same limit, and neither it nor the copy of a file chosen for a restore holds the lock of the sync engine while the provider works. So nothing waits for a document provider that hangs, and what it answers later changes nothing. No file is deleted, so the chosen file may be incomplete. The result of an export, and that of a finished restore, is forgotten with the data, so the next account does not see it. A restore that ends while the logout window is open does not take its place: the window can still export a backup, and the result is shown when the logout is cancelled.

If the server cannot be reached, the local wipe still happens; that session then stays valid on the server until it expires or the user chooses Sign out other devices elsewhere. Keeping local data after logout was rejected, because it would leak into the next account.

**Logout during a signed-in restore (P-93, approved 2026-12-23 as D-186; the logout flow it extends is P-71, D-200).** This section is the single home of this rule; the [account replace journal](SYNC_PROTOCOL.md#account-replace-journal) points here. While a journal exists, the logout warning also says that a restore is unfinished, and logout first resolves the restore by its phase, then continues at step 1, so it syncs and warns about anything still pending:

- **`uploading`** (the commit was not sent): the restore is cancelled locally. The journal is removed in its own transaction, then the restore payload directory is deleted; every outbox entry is kept, and the upload session is left to expire.
- **`committing`, online** (the commit was sent and its outcome is unknown): logout sends the abort. `aborted` ends the restore as a cancel and keeps every outbox entry; `already_committed` means the account was replaced, and the restore finishes as in `server-replaced`.
- **`server-replaced`, online:** the outcome is known, so no abort is sent; the restore finishes directly, its local phase included.
- **Offline, in `committing` or `server-replaced`:** the restore cannot be resolved or finished. The logout warning also says that the restore in progress is discarded on this device, and offers only **Export backup**, **Log out and delete local data** and **Cancel**. Logging out deletes the journal with the rest of the database and the restore payload directory with the other files. The account then holds either its previous data or the restored backup, decided by the server alone: in `server-replaced` it holds the backup; in `committing`, a commit that never reached the server cannot happen later, because nothing on the device sends it again, and an upload session that was never committed expires.

Logout never waits for a connection, so a restore cannot keep the user signed in or lock the planner.

**As built (V3-17).** The logout window names the unfinished restore first, and nothing is cancelled before the user goes on. The app then tries to end the restore for at most 10 seconds, which the user can skip; the part on this device cannot be stopped once it has begun. What the journal says afterwards decides. If the restore has ended, the ordinary logout follows, with its last synchronization and its question. Otherwise the question says that the restore is discarded on this device. The restore ID belongs to what the user agrees to lose, so a restore that begins before the removal makes the app ask again. One that has ended by then does not by itself, because less is lost than the user agreed to; what it left waiting is counted like everything else. The wipe also removes the record and the notices of a migration or restore and both private directories.

**Logout while sync is being set up (V3-17).** The device's own data is not part of the account yet, or nobody knows whether it is. So nothing is removed from the device: the logout ends the session and releases the binding, and the planner stays. What is stored at that moment decides, not what the window was about: if the set-up has finished meanwhile, the device's data belongs to the account, and the ordinary logout with its question follows. That last look, the end of the session on the server (at most 5 seconds) and the removal of the credentials are one step under the lock of the sync engine, so no run can bind the device in between.

- **No commit was sent:** the migration is cancelled on the device.
- **A commit has no answer:** the app sends the abort, for at most 10 seconds. `aborted` means that nothing was uploaded. `already_committed` means that the account has the data as well; the planner stays here too.
- **No answer to that either:** the window says that the account may or may not have the data, and the user confirms once more. The same happens if a run has sent the commit after the first look. The device never sends the commit again.

An account that is deleted meanwhile ends a migration in the same way. A restore waits instead, because its device is bound; it goes on if the deletion is taken back.

## 11. Account deletion and recovery

Approved P-72. The following server operations ship in V3-05 and the device behavior in the development app in V3-16. Any off-app route remains future work.

On the device, deletion takes a password, a code or Google as proof. If a deletion request gets no answer, the app asks the server for the account before removing anything; that uncertainty is forgotten once the server answers normally, or when the page is left. Leaving Profile while a deletion request runs closes the page when the request ends and clears the password and code; if the server accepted the deletion, the removal still happens. The cancellation token is kept in memory only. The removal date shown is an estimate (request time plus 30 days). Known limits of the contract: if linking Google or cancelling a deletion gets no answer, a retry may report failure although the first attempt worked; and after a cancellation made through Google sign-in, the account card shows the deleted state until the next sign-in.

Send the current bearer with exactly one fresh proof to `POST /v1/account/deletion`. Supply the password, a code from `POST /v1/account/deletion/code`, or a deletion nonce and ID token for the already linked subject. Codes use the dedicated deletion purpose and section 4 limits. The transaction invalidates reset and deletion codes, sets the purge deadline and removes every session. Digests of active revoked sessions identify `401 account_deleted` until cancellation or purge. Registration, reset and linking cannot restore access.

A valid password or linked Google sign-in before the deadline returns HTTP 202 with `cancellationToken`, `expiresAt` and `purgeAt` in place of a session. Only `DELETE /v1/account/deletion` accepts this bearer. It expires after five minutes or at the deadline, whichever comes first. Cancellation invalidates all such proofs, clears the markers and requires a fresh sign-in. Old sessions stay revoked. At or after 30 × 24 hours, recovery closes even before the [purge command](GOOGLE_SETUP.md#run-and-monitor-the-purge) runs. After purge the identifier may register a new account under the normal invitation rules.

- **Request.** Profile → Delete account, after re-authentication with the password, Google or an email code.
- **Effect.** Every session is revoked at once and the data becomes inaccessible. The account and all its data are deleted permanently after a **30-day grace period**. Signing in during the grace period offers **Cancel deletion** (AC-AU14).
- **Devices.** The deleting device offers an export, then wipes as in [section 10](#10-sign-out-switching-and-isolation). Other devices that receive `account_deleted` offer an export and wipe; nothing is removed there until the user logs out. This signal is time-limited.

V3-06 preserves [planner data](DATA_MODEL.md#backend-planner-v3-06) during grace and blocks planner writes while deletion is pending. Permanent account purge removes that account's rows from all eight planner tables and its planner tombstones. Cancellation keeps the data under its original account ID.

**Sync lock (V3-07).** Deletion, cancellation and purge change the account only after taking its sync lock (`account_sync`), as the last lock after their email and installation locks, so they wait for a running [sync push](SYNC_PROTOCOL.md#push-as-implemented-v3-07) and a push started later sees the new state: during grace a push gets 401 `account_deleted`, after purge 401 `session_revoked`. Each of these transactions may take 30 seconds, and a wait for the lock longer than 10 seconds answers `POST /v1/account/deletion` and `DELETE /v1/account/deletion` with 503 `sync_busy` and `Retry-After: 5`; nothing is changed and the client retries. The purge command logs `account_purge_deferred` for such an account and leaves it for its next run. The push itself authenticates without the authentication advisory locks: it takes the account lock first and then reads the session and device again under it (`FOR KEY SHARE`), so a revoked, expired or deleted session still fails. It renews the session at most daily like every other protected request, but only when the session row is free (`FOR NO KEY UPDATE SKIP LOCKED`): a deletion request may already hold that row from its own renewal while it waits for the account lock, and a push that waited for the row would deadlock with it. A skipped renewal is retried by the next push.

### Offline devices after purge

**Current server behavior.** Only session digests active at the deletion request get markers. A marked bearer gets 401 `account_deleted` until explicit cancellation or physical purge, including any delay after the 30-day deadline. Cancellation removes the markers without reviving sessions. Purge cascades the markers with the account. Either way the old token then gets 401 `session_revoked`, as do tokens revoked or expired before deletion. A device offline throughout that interval may never learn that deletion occurred. Purging server data cannot erase an unreachable local copy.

**P-96, approved on 2026-12-20 for Android implementation in V3-16.** Keep P-72's 30-day policy and distinct response while the marker exists. On an ambiguous 401 stop sync, retain the isolated local planner and outbox, explain the uncertainty and offer sign-in, export and explicit logout with wipe. Resume only after authentication proves the same immutable account ID. A new account with the same email or Google subject must never receive the old outbox, local data or conflicts. Follow the normal warning and wipe before switching. Test contact during grace, after cancellation, after purge and after re-registration.

This keeps ordinary expiry and revocation recoverable (AC-AU9 and AC-AU11) and preserves explicit logout isolation (AC-AU12). It limits remote deletion notification to reachable devices with markers (P-72 and AC-AU14). Automatically wiping on every 401 could destroy unsynced work after ordinary expiry. Longer-lived deletion receipts would extend retention, still miss devices offline beyond that window and require separate privacy approval. The development app implements it (V3-16); no new marker retention was added. The purge was run with a test control against a local backend, not on an emulator.
- **Off-app deletion route (AC-OP5).** None is needed for the private release. Google Play requires a web link for deletion requests from apps that are published there, and it is entered in the Play Console ([account deletion requirements](https://support.google.com/googleplay/android-developer/answer/13327111), [user data policy](https://support.google.com/googleplay/android-developer/answer/10144311), read on 2026-12-30). Dayflow is installed directly and never uploaded. This is a reading of those pages, not a quote from them. Check it again before any upload to a Play track, including a testing track; the public release must then provide the route.
- **Purge schedule.** Private staging runs the purge every hour with an alarm, and holds it after a restore of the server database until the pending deletions are checked ([purge operations](GOOGLE_SETUP.md#run-and-monitor-the-purge)). Prepared by V3-18, not deployed.
- **Recovery.** Within the grace period, by cancelling. After the purge, only the user's own exported backups remain; one can be restored into a new account through the migration flow ([V3_SPEC section 6](V3_SPEC.md#6-existing-data-migration)). Immediate hard deletion was rejected because it leaves no recovery from a mistake.

## 12. Registration during private use

P-73, approved. Configure REGISTRATION_EMAILS as a nonempty comma-separated list. The registration endpoint checks it independently of account existence. Removing an invitation preserves sign-in and recovery for verified identities.

- A server-side **allow-list of emails** (configuration, not code) applies whenever a new account would be created, on both the password and the Google path. Existing accounts are unaffected.
- A refused registration gets the error code `registration_closed`, shown as "Dayflow registration is invite-only for now." (AC-AU15).
- Registration is opened later by changing the configuration. There is no administration UI in v3.
- **Rejected:** invite codes (more UI) and open registration (not suitable for private use).

## 13. Endpoints

The [OpenAPI document](../packages/contracts/openapi/openapi.yaml) defines the implemented operations for V3-04 and V3-05. All are under `/v1`, return `application/problem+json` errors with stable codes ([Validation and errors](ARCHITECTURE.md#validation-and-errors)) and are rate-limited. Requests that create a session carry the installation ID.

| Operation | Route | Authentication | Task |
| --- | --- | --- | --- |
| Register with email and password, optionally with a name (creates a pending account, sends a code) | `POST /v1/auth/register` | None | V3-04 |
| Verify the email code (creates the first session) | `POST /v1/auth/verify-email` | None | V3-04 |
| Resend a code | `POST /v1/auth/codes/resend` | None | V3-04 |
| Sign in with email and password | `POST /v1/auth/sign-in` | None | V3-04 |
| Request a password reset code | `POST /v1/auth/password-reset/request` | None | V3-04 |
| Reset the password with a code (revokes other sessions) | `POST /v1/auth/password-reset/confirm` | None | V3-04 |
| Change the password (revokes other sessions) | `POST /v1/auth/password/change` | Bearer | V3-04 |
| Sign out this device | `POST /v1/auth/sign-out` | Bearer | V3-04 |
| Sign out other devices | `POST /v1/auth/sign-out-others` | Bearer | V3-04 |
| Get a Google sign-in nonce | `POST /v1/auth/google/nonce` | Bearer for link and deletion | V3-05 |
| Sign in or register with a Google ID token, or request a new registration code | `POST /v1/auth/google` | None | V3-05 |
| Complete third-party mailbox verification | `POST /v1/auth/google/verify` | Attempt handle, installation and code | V3-05 |
| Link Google to the signed-in account | `POST /v1/account/identities/google` | Bearer | V3-05 |
| Read the signed-in account (account ID, email and name, null while none is stored) | `GET /v1/auth/account` | Bearer | V3-04 |
| Change the account name | `PATCH /v1/account` | Bearer | 3.1.0 |
| List active installations | `GET /v1/auth/devices` | Bearer | V3-04 |
| Request a deletion code | `POST /v1/account/deletion/code` | Bearer | V3-05 |
| Request account deletion (with re-authentication) | `POST /v1/account/deletion` | Bearer | V3-05 |
| Cancel deletion during the grace period | `DELETE /v1/account/deletion` | Cancellation bearer only | V3-05 |

Error codes named by this specification: `registration_closed` ([section 12](#12-registration-during-private-use)), `session_revoked` and `account_deleted` ([section 7](#7-sessions)). `client_upgrade_required` is defined in [API versioning and compatibility](ARCHITECTURE.md#api-versioning-and-compatibility). The sync and migration endpoints are in [SYNC_PROTOCOL](SYNC_PROTOCOL.md). `PATCH /v1/account` takes `{displayName}`, answers the account as `GET /v1/auth/account` does and shares the per-address limit of 120 requests per minute per operation. The dev app uses these operations since V3-14 and, for device listing, signing out other devices, adding Google, deletion and cancellation, since V3-16.

## 14. Threats and mitigations

The library-specific rows come from Better Auth's 2026 advisories; they show which classes of defect to design against, whichever library is used.

| Threat | Known instance | Mitigation | Checked by |
| --- | --- | --- | --- |
| Account takeover by pre-registering the victim's email, then auto-linking an OAuth sign-in | [CVE-2026-53516](https://www.wiz.io/vulnerability-database/cve/cve-2026-53516) (fixed in 1.6.11) | Pending accounts hold nothing and are discarded when Google proves the email; linking only when Google is authoritative and both emails are verified ([section 6](#6-account-linking-and-duplicate-prevention)) | AC-AU7, AC-AU8 |
| Refresh-token replay and token-family forking | [CVE-2026-53512](https://advisories.gitlab.com/npm/better-auth/CVE-2026-53512/) and CVE-2026-53517 (`oidc-provider` and `mcp` plugins) | No refresh tokens; opaque sessions checked on every request; those plugins forbidden | AC-AU9 |
| Persistent access after the user should have lost it | [CVE-2026-67327](https://osv.dev/vulnerability/CVE-2026-67327) (fixed in 1.6.22 and 1.7.0-beta.10) | Database check on every request; revocation tests for every path; pinned patched version | AC-AU9 |
| OAuth state accepted as a magic-link token | [CVE-2026-114607](https://advisories.gitlab.com/npm/better-auth/CVE-2026-114607/) (fixed in 1.7.7) | No magic-link plugin; no browser OAuth redirect; codes instead of links | Design |
| Rate-limit bypass through IPv6 addresses | CVE-2026-45364 | Dayflow's own per-email caps in addition to per-IP limits; IPv6 grouped by /64 | AC-AU16, AC-OP3 |
| Rate-limit bypass, or blocking somebody else, with a forged `X-Forwarded-For` | — | Only the last entry counts, and only from an address in `TRUSTED_PROXY_ADDRESSES`; the staging proxy overwrites the header ([Code limits](#code-limits)). Remaining risk: a process on the staging host itself can reach the backend directly | Backend tests, CI staging rehearsal (AC-OP3) |
| A restore of the server database brings back revoked sessions, old passwords or cancelled deletions | — | The promotion ends every session and holds the purge; old passwords and requests must be repeated ([What can be recovered](../infrastructure/staging/RECOVERY.md#what-can-be-recovered)) | Backend integration tests, CI recovery rehearsal |
| Further library advisories (the November 2026 release fixed 12, the most severe, CVSS 9.1, in `@better-auth/expo`) | [November 2026 security release](https://vercel.com/ja/kb/bulletin/better-auth-november-2026-security-release) | Custom module chosen in V3-04; `expo` and other unneeded plugins forbidden; advisory monitoring; exit path | AC-AU18 |
| Guessing email codes | — | Single-use codes, 10-minute expiry, per-email caps, lock and notice ([Code limits](#code-limits)) | AC-AU16 |
| An account claimed through a Google identity that carries someone else's unverified email | — | Account creation from Google requires `email_verified = true`; only such accounts count as verified ([section 6](#6-account-linking-and-duplicate-prevention)) | AC-AU7 |
| A substituted or replayed Google ID token | — | Signature, `aud`, `iss`, `exp` and single-use nonce checks; identity keyed by `sub` | AC-AU2, AC-AU17 |
| An unverified registration forcing a signed-in device to wipe | — | Pending accounts never get a session or a binding ([Verification before binding](#verification-before-binding)) | AC-AU5, AC-AU8 |
| Token theft from cloud backup or device transfer | — | Keystore encryption, `noBackupFilesDir`, extraction rules ([section 8](#8-credential-storage-on-android)) | AC-AU10, AC-DS4 |
| Credentials or codes in logs | — | Structured logs with redaction of tokens, passwords, codes and task content; masked emails ([Logging, observability and health](ARCHITECTURE.md#logging-observability-and-health)) | AC-BE4, AC-BE6 |
| One account reading or writing another's data | — | Session-scoped queries, (`account_id`, `id`) keys, idempotency per (account, device), the account ID in every sync response ([section 10](#10-sign-out-switching-and-isolation)) | Backend integration tests (V3-04, V3-07) |
| The previous account's data left on a device | — | Logout wipe; one account per installation | AC-AU12, AC-AU13 |

Other sources: [Better Auth 1.6](https://better-auth.com/blog/1-6), [Better Auth security update June 2026](https://better-auth.com/blog/security-update-june-2026), [Credential Manager releases](https://developer.android.com/jetpack/androidx/releases/credentials), [googleid release notes](https://developers.google.com/identity/android-credential-manager/releases), [EncryptedSharedPreferences is dead (Include Security, 2026)](https://blog.includesecurity.com/2026/08/encryptedsharedpreferences-is-dead-heres-what-you-should-use-instead/).

## 15. Flows

The participants are the user, the Android app (dev flavor until the gate), the backend and the mail provider (Mailpit locally). The dev app implements registration, sign-in, password reset and Google sign-in (V3-14), bootstrap, revocation, logout and deletion (V3-15, V3-16), and migration of existing data (V3-17). See [section 13](#13-endpoints) for the backend contract.

### Registration with email verification

```mermaid
sequenceDiagram
    actor U as User
    participant A as App
    participant B as Backend
    participant M as Mail
    U->>A: Email and password
    A->>B: POST /v1/auth/register
    alt Email not on the allow-list
        B-->>A: 403 registration_closed
        A-->>U: Registration is invite-only for now
    else Allowed
        B->>B: If eligible, store pending credentials without a session
        B->>M: Send 6-digit code only if issued
        B-->>A: 202 Accepted, empty body
        U->>A: Enter code
        A->>B: POST /v1/auth/verify-email with password, code and installation ID
        alt Wrong or expired code
            B-->>A: 400 invalid_code, only mismatches against a live code count
        else Code valid
            B->>B: Mark verified, create device session
            B-->>A: Session token
            A->>A: Encrypt token with Keystore key
            A-->>U: Continue to migration or bootstrap, then bound
        end
    end
```

### Google sign-in flow

```mermaid
sequenceDiagram
    actor U as User
    participant A as App
    participant C as Credential Manager
    participant B as Backend
    U->>A: Sign in with Google
    A->>B: POST /v1/auth/google/nonce
    B-->>A: Single-use nonce
    A->>C: GetSignInWithGoogleOption, with nonce
    C-->>A: Google ID token
    A->>B: POST /v1/auth/google with ID token, nonce and installation ID
    B->>B: Verify signature, aud, iss, exp, nonce
    alt Identity google sub already linked
        B-->>A: Session for that account
    else Email matches a verified account
        alt Google authoritative and email_verified
            B->>B: Link identity
            B-->>A: Session for that account
        else Otherwise
            B-->>A: Error, sign in with password then link
        end
    else Email matches a pending account
        alt Google authoritative and email_verified
            B->>B: Check allow-list, discard pending account, create verified account
            B-->>A: Session for the new account
        else Otherwise
            B-->>A: Error, refused until the email is verified
        end
    else No account with this email
        alt Verified and authoritative
            B->>B: Check allow-list, create verified account
            B-->>A: Session for the new account
        else Verified third-party address
            B->>B: Check invitation and send limits
            B-->>A: 202 mailbox_verification_required and attempt handle
            A->>B: Handle, original installation and emailed code
            B->>B: Consume and recheck invitation and ownership
            B-->>A: Session only on successful creation
        else Not verified
            B-->>A: Error, register with email instead
        end
    end
    opt Session received
        A->>A: Encrypt token, continue to migration or bootstrap
    end
```

### Session revocation

```mermaid
sequenceDiagram
    participant A1 as Device 1
    participant B as Backend
    participant A2 as Device 2
    A1->>B: POST /v1/auth/sign-out-others
    B->>B: Revoke every other session of the account
    B-->>A1: 204
    Note over A2: Keeps planning offline
    A2->>B: Next sync request with old token
    B-->>A2: 401 session_revoked
    A2->>A2: Pause sync, keep outbox, show sign-in banner
    A2->>B: Sign in to the same account
    B-->>A2: New session
    A2->>B: Resume sync with the pending outbox
```

### Logout with pending changes

```mermaid
flowchart TD
    S["Log out"] --> T["Try to sync"]
    T --> P{"Pending changes or unresolved conflicts?"}
    P -- No --> Q["Ask: Log out or Cancel"]
    Q -- "Log out" --> R
    Q -- Cancel --> K
    P -- Yes --> D["Show counts: Try again, Export backup, Log out and lose them, Cancel"]
    D -- "Try again" --> T
    D -- "Export backup" --> E["Save picker, then back to the choice"]
    E --> D
    D -- Cancel --> K["Stay signed in"]
    D -- "Log out and lose them" --> R{"Count and clear in one transaction: something else waiting than was shown?"}
    R -- "Yes, nothing is removed" --> D
    R -- No --> W["Planner data is gone; revoke session if online; clear the rest"]
    W --> H["Welcome screen"]
```

### Account deletion flow

```mermaid
sequenceDiagram
    actor U as User
    participant A as Deleting device
    participant B as Backend
    participant O as Other device
    U->>A: Profile, Delete account
    A->>U: Offer export
    A->>U: Re-authenticate with password, Google or email code
    A->>B: POST /v1/account/deletion with proof
    B->>B: Revoke all sessions, mark deleted, start 30-day grace
    B-->>A: 202
    A->>A: Wipe, then show the scheduled deletion
    O->>B: Next request
    alt Deletion marker present
        B-->>O: 401 account_deleted
        O->>O: Keep data, offer export and logout with wipe
    else After purge or cancellation
        B-->>O: 401 session_revoked
        Note over O: P-96 (V3-16) keeps offline changes isolated
    end
    Note over B: Purge after 30 days unless cancelled
    U->>B: Sign in during grace
    B-->>U: 202, offer Cancel deletion with cancellation bearer
    U->>B: DELETE /v1/account/deletion with cancellation bearer
    B-->>U: 204, sign in again
```
