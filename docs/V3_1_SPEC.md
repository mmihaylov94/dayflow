# Dayflow v3.1 specification: outcome goals, one account experience and category pickers

**Status: implemented, not released (2 January 2027).** Host tests, device tests and emulator walkthroughs on Android 8 and 16 cover it. Real Google sign-in, a real email provider and the update of a signed-in everyday installation are still the owner's to accept. This document describes what 3.1.0 has to do. The decisions are [D-218 to D-230](DECISIONS.md), the screens are in the [prototype](task-flow-prototype.html) and [DESIGN](DESIGN.md#v31-outcome-goals-one-account-experience-and-category-pickers). A criterion counts as met only when its evidence is recorded in the task audit.

[V3_SPEC](V3_SPEC.md) still applies where this document says nothing else.

## Scope

1. **Outcome goals.** A third goal type for something to achieve, such as "Find a new job", with a description, a plan, two optional dates, a status and linked tasks.
2. **One account experience.** Dayflow opens with sign-in. Everything that used to be a synchronization feature works by itself, in the background. Profile shows who is signed in and has real settings.
3. **Category pickers.** The category page becomes small. Color and icon each get their own dialog, with a custom color and an icon search.

All three ship together in the everyday app as version 3.1.0, with the backend, contract, database migrations, backup format 4, tests and documentation they need.

## Not in scope

- Milestones, a percentage set by hand for an outcome, or the date it was achieved.
- Using Dayflow without an account.
- New icons, or new named colors beyond the 32.
- A second planner, account system, sync engine, service or database. Monitoring, load tests and benchmarks.
- Any deployment or change of servers, DNS, registry or secrets, and any installation on the owner's phone.

## Outcome goals

| ID | Criterion |
| --- | --- |
| OG1 | The editor has title, multiline description, optional start date, optional target date, multiline plan, status and linked tasks. Each date is set with the existing date picker and cleared on its own. When both are set, a start after the target is refused; equal dates are allowed. An outcome has no number, unit or manual progress. |
| OG2 | The details are a full page with title, status, description, the dates that are set, time left or overdue (only with a target date), the plan with its line breaks, progress, tasks and Edit. A description or plan of 10,000 characters stays readable at 200% text. |
| OG3 | An existing Weekly or Backlog task is linked through the existing search. A new task is created in the normal task editor with the goal already chosen: in a week, with or without a planned day, or in Backlog. |
| OG4 | From the goal a task can be opened, edited, completed, reopened and unlinked. Unlinking never deletes it. Completing a task with open subtasks asks "Complete open subtasks too?" as everywhere else. |
| OG5 | A task belongs to at most one goal, and moving it asks first. The task editor offers outcomes among the goals. |
| OG6 | A task row shows title, completion, week or Backlog, planned day and priority. Completed tasks look different and stay reachable. A change shows in the goal and in the planner at once. There are no copies of tasks and no milestone records. |
| OG7 | Progress reads "4 of 10 tasks completed" and "40%" with a bar. Without tasks the page offers Create task and Link task instead of 0%. |
| OG8 | Completing every task doesn't achieve the goal. Marking it as achieved and reopening it are the user's own actions. Pausing changes no task, and deleting the goal keeps its tasks. |
| OG9 | The overview shows all three types. An outcome's card shows name, status, progress and counts. It adds the target date, and time left or overdue, only when a target date is set. |
| OG10 | Everything survives a restart, process death, offline use, sync, a second device, backup and restore, and the upgrade from 3.0.0. |
| OG11 | An unsaved goal form survives process death and a closed planner, for the same account only. |

Save on a goal that was deleted on another device keeps the form, with its text and the tasks linked in it, and says
"This goal was deleted on another device. Create saves your text as a new goal." Create saves it under a new ID. Tasks
that were already on the deleted goal are not linked to the new one.

### Dates and time text

The time text follows the local date. It changes at midnight and after a change of time zone.

| Dates set | Details | Time text while Active |
| --- | --- | --- |
| None | No date row | None |
| Start only | "Starts", or "Started" from that day on | None |
| Target only | Target date | "12 days left", "Due today" or "Overdue by 3 days" |
| Both | Both dates | The same, from the target date |

Paused and Achieved goals show their dates without time text and are never overdue.

## One account experience

| ID | Criterion |
| --- | --- |
| AC1 | A new, signed-out, logged-out, restored or revoked device leads to sign-in. There is no way to use the planner as a guest, and none of these states loses data. |
| AC2 | Welcome has the logo, one short message and three actions: Continue with Google, Sign in with email and Create an account. Continue with Google shows Google's logo on a button in Google's own light or dark colors, the same size as Sign in with email, everywhere the action appears (D-230). Welcome has no sync or technical text. Only a device that holds tasks belonging to no account adds "The tasks on this device will be saved to the account you use." |
| AC3 | One Google action both creates an account and signs in. Cancelled, unavailable and failed each leave a way on. |
| AC4 | Creating an account with email asks for a display name. Verification, password reset, adding Google and lockouts still work. Progress and errors are shown, and success opens the Weekly planner. |
| AC5 | After sign-in the planner starts and works fully offline, without a request. An outage never signs anyone out. |
| AC6 | When the server confirms that a session ended, the planner closes and its data stays. The same account opens it again with every waiting change. Another account is refused. "Sign in again" also offers Log out. |
| AC7 | The display name follows D-226, also when Google sends no name and when a later Google sign-in has another one. |
| AC8 | Profile has one header with initials, name and email, and it opens Profile settings. Lists, Completion history, Review unfinished tasks, Goals, Categories, Backup and restore, Profile settings and Log out each appear once and work. |
| AC9 | Profile settings cover the name, sign-in methods, the password, signed-in devices and deleting the account. |
| AC10 | Log out ends on Welcome and clears the saved Google choice. Back, Recents, saved state, process restoration and a tapped notification show nothing of the old planner. Changes that would be lost are still asked about first. |
| AC11 | After a confirmed end of the session, reminders pause and one notification asks for sign-in: "Sign in again to keep getting reminders". It names no task or person, isn't repeated during that pause and goes away after sign-in. "Sign in again" says that reminders are paused. Tasks that belong to no account keep their reminders. |
| AC12 | A passing failure to read the session never closes the planner, pauses reminders or asks for sign-in. |
| AC13 | Data with a different recorded owner is never shown, looked up, uploaded or exported. |
| AC14 | Before unsynchronized work can be lost at a closed gate, a backup can be exported. |

The "closed gate" is any page that keeps the planner closed, such as "Sign in again". AC12 is about a device whose data has an owner. Without one, a neutral page shows, then "Couldn't read your account" with Try again.

## Automatic sync

| ID | Criterion |
| --- | --- |
| AS1 | No control or text on the D-227 removal list remains. A test reads the texts. |
| AS2 | The one existing engine runs by itself at sign-in, set-up, launch, return to the app, a local change, reconnection, in the background, after a temporary error and after an interruption. |
| AS3 | **Case A.** A new device and an empty account: the planner opens empty and ready. |
| AS4 | **Case B.** A new device and an account with a planner: "Getting your tasks", then the planner. |
| AS5 | **Case C.** A device with its own tasks and an empty account: when it is clear whose tasks they are, they are added by themselves, with a private backup first. Otherwise the question of case D comes first. |
| AS6 | **Case D.** A device with its own tasks and an account with a planner: both are combined when it is clear whose tasks they are. Differences wait in Conflicting changes. When it isn't clear, nothing is sent or replaced before the question "Whose tasks are these?" is answered. Tasks recorded for a different account stay closed (AC13). |
| AS7 | **Case E.** A device that already belongs to the account: nothing new runs, and nobody signs in again. |
| AS8 | **Case F.** A set-up or restore that 3.0.0 left unfinished continues from its own step. A person who was signed in and never confirmed the upload, or cancelled it, gets the question once, also when the account is empty. |
| AS9 | When the tasks on a device can't be added to the account, one card says so with the reason, Try again and Export a backup. Otherwise only the messages that D-227 keeps are shown, without technical terms. Conflict review and manual backup and restore still work. |

AS3 to AS8 also hold when the work is interrupted at any step: no task appears twice, and nothing is replaced without the person's answer.

## Category pickers

| ID | Criterion |
| --- | --- |
| CP1 | The category page has the name, an Icon row, a Color row, a live preview, Save and, for an existing category, Delete. No catalog is on the page itself. |
| CP2 | The color dialog has exactly 10 colors in two rows, a hue control, a saturation and brightness area, an optional color code, a preview, a marker on the chosen color, Cancel and Apply. |
| CP3 | All 32 named colors stay valid, unchanged and editable. A custom color survives sync and backup. Swatches show it exactly, and the icon stays legible in both themes. |
| CP4 | The icon search covers all 96 icons offline. It ignores case, finds parts of words, and uses names, keywords and synonyms. Gym, work, travel, dog, money, food and car each find something. An empty field shows the groups. Clear and a no-result state exist. The preview uses the chosen color. |
| CP5 | In both dialogs Back, Cancel and a tap outside change nothing, and Apply changes only the unsaved page. Both work with the keyboard open, on small screens, with TalkBack and in both themes, and nothing scrolls inside something else that scrolls. |

## Upgrade

| ID | Criterion |
| --- | --- |
| UP1 | An in-place upgrade from real 3.0.0 data keeps everything, including waiting changes and the session. |
| UP2 | A 3.0.0 app never loses or damages the new fields. Once an account holds them it is asked to update, keeps working offline and keeps its waiting changes. |
| UP3 | Backups of versions 1 to 4 can be restored. |
| UP4 | The existing rules for writing, identity, triggers, baselines and transactions hold. The prototype changed before the app. |

## Release

| ID | Criterion |
| --- | --- |
| RL1 | The version is 3.1.0, code 3. App ID, icon, name, signing, Google sign-in and API address are unchanged. The everyday app contains no flag, placeholder or development code. |
| RL2 | Migrations, image changes and deployment steps are ready for the current Compose setup. |
| RL3 | Android checks and Backend checks pass on the final commit. The report keeps automated evidence apart from acceptance that is still open. |
| RL4 | No test, script or test device contacts the live Dayflow service. |

**Order.** The backend is deployed before the app, and it is not rolled back once an account holds the new data (D-219).

## Acceptance that stays with the owner

- The upgrade of the everyday app on a phone that is signed in.
- Spoken TalkBack, unless a run is recorded.
- The open wording and layout choices listed in [DESIGN](DESIGN.md#open-choices).
