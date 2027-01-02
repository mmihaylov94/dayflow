# Smoke test on your own phone

The checks after the connected everyday app is installed on your phone, in stage F of the
[staging runbook](STAGING_RUNBOOK.md#stage-f-phone-upgrade). You do them yourself, on your real planner.

> **3.1.0.** Parts 1 and 2 expect a planner that opens without an account, and later parts use *Set up sync*,
> *Sync now* and sync statuses. That was 3.0.0. [3.1.0](V3_1_SPEC.md) shows *Welcome to Dayflow* before the planner,
> adds this device's tasks after sign-in and synchronizes by itself, without a status. Where a check says to tap
> *Sync now*, bring the app to the front instead and wait a few seconds. *Sync conflicts* is now *Conflicting changes*.

**Nothing here has been run.** The connected everyday app does not exist yet
([plan](V3_ACTIVATION.md)). Every "expect" is an expectation.

The order matters. Parts 1 and 2 run **before you sign in**, while nothing can leave the phone. A problem
found there cannot reach the server or another device. So finish each part before you start the next.

## Rules

- **Have the export of [step F1](STAGING_RUNBOOK.md#f1-a-fresh-export-away-from-the-phone)** on your computer, and the
  counts of step F2 on paper. Both are worth something only if you did not change the planner since.
- **Change only test items.** Begin their names with `TEST`. The check tells you when to delete them.
- **Never do these here:** uninstall, clear the app's data, log out, delete the account, restore a backup.
  [They are checked elsewhere](#not-on-your-phone).
- **Use only your own account** on the phone, never a test account.

**When something is wrong:** turn on flight mode, export a backup in the app, write down what you did and saw, and
go to [stage G](STAGING_RUNBOOK.md#when-to-stop). Do not try to repair data by hand and do not delete anything to
"clean up". "Stop" below always means this.

## Part 1: Look, change nothing

Before you sign in. **Flight mode** is on since [step F4](STAGING_RUNBOOK.md#f4-install-over-it), before you open the new app for the
first time. Check it.

| # | Do | Expect | Stop if |
| --- | --- | --- | --- |
| 1 | Open Dayflow | Your planner, on this week | *Welcome to Dayflow* appears instead, or the app closes. Do not sign in: go to [Recovery](V3_ACTIVATION.md#recovery) |
| 2 | Open *Profile* | *Not signed in*, and *nothing is uploaded* | An account is shown |
| 3 | Look at this week, last week and next week | The same tasks, times, order and check marks as before | A task is missing, doubled or in another place |
| 4 | Look at the Backlog and *Planned today* | As before | Something is missing |
| 5 | Open one task with subtasks, one with notes, one that repeats | Everything is there; priority, reminder and goal too | A detail is missing |
| 6 | Look at *Lists*, *Goals*, *Categories* and *Completion history* | The same entries, order, icons, colors and progress | The number of entries differs |
| 7 | Search for a word that you know. Then set the filter for a category and one for a priority | The tasks that you expect | A task that you see on Weekly is not found |
| 8 | Turn *Show completed tasks* (the eye) off and on. Collapse and open a category | Completed tasks disappear and return | They do not return |
| 9 | Tap the date range. Look at today in the week picker | A thin circle around today's date (D-207). The filled row is the selected week | The circle is on another date |
| 10 | *Profile → Backup and restore → Export backup* | *Backup saved*, with counts as in F2 | A count is lower than in F2 |

A few more tasks than in F2 are normal: a repeating task creates its next days by itself.

## Part 2: Change test items, still offline

Still in flight mode and not signed in. Stop at any difference.

| # | Do | Expect |
| --- | --- | --- |
| 11 | Add the task `TEST one` for tomorrow with a priority and a note. Close the app and open it again | It is there, unchanged |
| 12 | Edit it: another title, a time, another category | The change is saved. No other task moved |
| 13 | Add `TEST two` with three subtasks. In the editor drag the last one to the top | The new order stays after saving |
| 14 | In the details press and hold a subtask, *Delete*, then *Undo* | Exactly one such subtask, not two |
| 15 | Tick one subtask. Then swipe the task to the right | It asks *Complete open subtasks too?*. *Keep subtasks open* completes only the task |
| 16 | Swipe it to the right again | It is open again |
| 17 | Swipe `TEST one` to the left. Choose *Cancel* | It asks first, and the task stays |
| 18 | Swipe the empty part of the week sideways | The week changes, no task is changed |
| 19 | Add `TEST daily`, repeating daily, ending in a few days | One task for each day, none doubled |
| 20 | Add a category `TEST`, move it with *Move up*. Move `TEST one` into it. Delete the category and choose another one for its tasks | The task is in the other category. Your own categories are unchanged |
| 21 | Add a list `TEST list` with two items and a goal `TEST goal`. Link `TEST two` to the goal | They show up; your own lists and goals are unchanged |
| 22 | Give `TEST one` a reminder in 5 minutes. Lock the phone and wait | One notification. Tapping it opens the task |

On Android 14 and later a reminder may come up to an hour late until you allow *exact timing*. The app says so.

If all of this is right, the upgrade is good. Up to here you can still take all the time you want.

## Part 3: Your account

Turn flight mode off. Follow [step F6](STAGING_RUNBOOK.md#f6-your-account-and-whose-data-it-is).

| # | Do | Expect | Stop if |
| --- | --- | --- | --- |
| 23 | Register or sign in with your own address | *Profile* shows exactly this address, and *This device's data isn't synced yet.* | Another address |
| 24 | Look at Weekly | Your planner, unchanged. Nothing was uploaded yet | Something changed |
| 25 | *Set up sync* | Your address and this phone's counts. The counts fit | *Your account already has data* appears, or a count is wrong. Cancel |
| 26 | Export when it offers it, then confirm the upload. Keep the app open | *Sync is set up* and *What was on this device is in your account now.* | It asks for decisions about differences: a new account has none |
| 27 | Compare the numbers of phone and server ([step F7](STAGING_RUNBOOK.md#f7-compare-phone-and-server)) | The same | The server has fewer |
| 28 | Look at this week, the Backlog, lists and goals once more | As in part 1 | Something is missing |

## Part 4: A second device

Use an **empty emulator** with the same everyday APK and sign in with your account. The first real check in both
directions uses test items only.

| # | Do | Expect | Stop if |
| --- | --- | --- | --- |
| 29 | Sign in on the emulator and wait | Your whole planner arrives. The counts of an export there fit the phone's | Something is missing |
| 30 | On the phone rename `TEST one`. Open the emulator's app and tap *Sync now* in *Profile* | The new name | It does not arrive after a few minutes, with *Up to date* on both |
| 31 | On the phone delete a subtask of `TEST two` and tap *Undo*. Synchronize both | Exactly **one** such subtask on both (D-206) | There are two, or none |
| 32 | On the emulator complete `TEST two`, with *Complete all*. On the phone tap *Sync now* | Completed on the phone. The goal's progress fits | It stays open on the phone |
| 33 | Give one day of `TEST daily` another time on the phone. When it asks, choose *This occurrence*. Synchronize both | Only this day changed, on both | A day is there twice |
| 34 | On both, look at *Sync conflicts* under *Profile* | *No conflicts* | Conflicts about tasks that you did not touch |

An emulator with your data is a copy of your planner. Keep it only as long as you need it (part 7).

## Part 5: Offline

| # | Do | Expect | Stop if |
| --- | --- | --- | --- |
| 35 | Phone in flight mode. Add `TEST offline`, change the **time** of `TEST one`, complete one day of `TEST daily` | Everything works at once. *Profile* says how many changes wait | The app waits or refuses |
| 36 | Close the app and open it again, still offline | The changes and the number are still there | A change is gone |
| 37 | On the emulator change the **note** of `TEST one` and synchronize there | *Up to date* there | |
| 38 | Phone online again | *Up to date* after a short time. Both changes of `TEST one` are there, on both devices | One of them is gone without an entry under *Sync conflicts* |
| 39 | Both offline. Give `TEST one` a different **title** on each. Then connect the phone first, the emulator second | One entry under *Sync conflicts* on the emulator, with both titles. Choose one; both devices show it | A title disappears and there is no entry |

## Part 6: By itself

These need time. Use the phone normally for a day. Most of these were **not** checked before the release
([limits](#known-limits)), so look at them carefully.

| # | Do | Expect |
| --- | --- | --- |
| 40 | Change `TEST one` on the phone and close the app from the recent apps at once. Wait some minutes, then synchronize the emulator | The change arrived once, or arrives when you open the phone's app again |
| 41 | Change a test task on the emulator and synchronize there. Do **not** open Dayflow on the phone for two or three hours. Then turn on flight mode and open it | The change is there: the hourly synchronization ran alone. Android may delay it when the phone is resting or saving power |
| 42 | Restart the phone. Do not open Dayflow. Wait for a reminder that you set before | It comes |
| 43 | Set a reminder for `TEST one` on the phone in 30 minutes. Complete the task on the emulator and synchronize both | No notification |
| 44 | Turn on TalkBack. Open Weekly, a task and *Profile*, and delete and undo a subtask of a test task | Every button has a name, today's week is read with today's date, and the restored subtask is announced once |
| 45 | Type in the editor for a while, also in a new subtask | The keyboard stays open and covers no field that you type in |

**Stop** if a change is lost in 40, or if a reminder of a task that you did not touch is missing in 42. If 41 does
not happen, it is not dangerous: the app synchronizes when you open it. Write it down.

## Part 7: Finish

1. Delete all `TEST` items on the phone: tasks, all days of `TEST daily`, the list, the goal. Synchronize.
2. **Expect** that they are gone on the emulator too, and that nothing else is gone. **Stop** if something else is.
3. On the emulator log out: *Profile → Log out*. This removes only that device's copy. Then wipe the emulator.
4. Look at your planner on the phone once more. Export a backup and copy it to your computer.
5. On the server make a full backup, as [step F8](STAGING_RUNBOOK.md#f8-connected-offline-and-everything-else) says.
6. Write down the date, the version, and every number that was not as expected.

Look again after one day and after one week: *Up to date*, no unexpected *Sync conflicts*, no monitoring mail.

## Not on your phone

These are part of the release, but they delete or replace data, or they need a second person. They are checked with
invented data. If one of them has no result yet, activation has to wait.

| Check | Where |
| --- | --- |
| Log out, with changes that were not sent yet | Two test devices, [step D2](STAGING_RUNBOOK.md#d2-two-devices) |
| A second account sees nothing of the first, also on the same device | D2 |
| Delete an account and cancel the deletion | D2 |
| Restore a backup into an account, with interruptions | [Step D3](STAGING_RUNBOOK.md#d3-migration-and-account-wide-restore) |
| Restore an export without an account, then update the app | An empty emulator with the everyday app, [step F2](STAGING_RUNBOOK.md#f2-prove-that-the-export-can-be-restored) |
| Upload into an account that already has data | D3 |
| The old app over the new one; the last way back | [Emulator check](V3_ACTIVATION.md#the-update-on-an-emulator) |
| Restore the server's database | [Steps D1 and D4](STAGING_RUNBOOK.md#d1-restore-to-a-moment-in-isolation) |
| The keyboard on Android 8 | An Android 8 emulator, unless this is your phone's version |

## Known limits

From development run 2 (pull request #50), as recorded on 2026-12-30. They are known, and none of them is a reason
to stop unless the table says so.

**What nobody has seen on a device yet.** The recorded list is in
[V3_SPEC](V3_SPEC.md#ac-sy-synchronization), under "Android coverage". Run 3 changes backup, restore and
logout, so read that list again at the release: an item may be done by then.

| Not seen yet | Here |
| --- | --- |
| The app closed while it sends a change | Check 40 |
| The hourly synchronization by itself | Check 41 |
| What TalkBack says | Check 44 |
| Real Google sign-in, real mail, staging, a physical phone | Steps C5 and F6, and this whole test |
| Your own export restored | Not on the phone: step F2 and the emulator check, both in an emulator |
| Most kinds of conflicts and notices from real synchronization | Only the title conflict, check 39. The others are covered by tests of the program |
| *Back* during a slow export, the message after leaving it, *Cancel export*, its time limit | Not here. Look at every export: it must say *Backup saved* |
| An account deletion that stopped halfway, the app after the account was removed for good | Not here. Tests of the program only |

**How the app behaves on purpose.**

| Behavior | Source |
| --- | --- |
| A subtask that you bring back may be a new entry inside. You see exactly one; anything else is an error | D-206, checks 14 and 31 |
| The circle around today in the week picker is new in the everyday app too | D-207, check 9 |
| After the app updates everything from your account, open screens and typed text stay | D-208 |
| Logging out waits at most 10 seconds for a last synchronization and 5 seconds to end the session on the server. It tells you about changes that would be lost | P-100 |
| An export stops after 2 minutes and says so. The file is then not usable | P-100 |
| When the server asks for a pause, the app waits, at most 24 hours. *Couldn't sync* appears after 5 server errors in a row | P-100 |
| A very large conflict keeps only a part of your version | P-100: at most 512 KiB |
| A category with a very large number of tasks, or a task with a very large number of subtasks, may be too large to synchronize in one step. It stays on the phone | P-97 and P-98, deferred by D-201 |

The limits of P-100 change only when real use gives a reason. So write down when you meet one.

**Unexplained.** On an Android 8 emulator, five automated screen tests failed now and then and passed when they were
repeated: one about the repeat settings, four others. The cause is not known. The keyboard fault found there
was fixed. If something on the repeat page of the editor looks wrong on your phone, write it down.
