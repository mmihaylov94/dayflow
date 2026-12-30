# Staging recovery

Run the scripts as root: `bash /opt/dayflow/staging/bin/<script>`. No script deletes a database
directory, a volume or a backup.

## What can be recovered

- Any moment from the last full backup that is at least 14 days old until about 5 minutes ago
  (`archive_timeout`; the last segment exists only on the host). Until the stack is 14 days old: from
  the first backup.
- A restore needs the S3 bucket, both backup keys and `backup-cipher-pass`.
- The 14-day window is not the synchronization retention of 180 days. A device that was offline for
  a month synchronizes normally, but the database cannot return to a moment a month ago.

A restore undoes everything after its target, also what a user did on purpose:

| Undone | What it needs |
| --- | --- |
| Password change | The old password works again. The user changes it again, at once if it was compromised |
| Sign-out or revoked session | Nothing: the promotion ends every session |
| Request to delete the account | The user requests it again |
| Cancelled deletion | `purge.sh --keep` before the purge runs again, or the account is lost |
| Finished deletion | The account exists again; its owner deletes it again |
| Registration | The user registers again and uploads the data of the device |

## Before you decide

1. Find out what is damaged. A backend that does not start is not a reason to restore: use
   `rollback.sh` or fix forward.
2. **Export first.** On every device open Profile and choose *Export backup*. Changes made after the
   restore point exist only there and are lost when the device replaces its data. Importing a file
   replaces everything, so only one device's file can become the account's data. What exists only in
   another device's file must be entered again by hand.
3. Choose the target. `deploy.sh` prints a restore point `deploy-<revision>-<time>` before each
   migration.

## Restore into an isolated copy

```
restore.sh <label> --time '2026-12-30 10:15:00+00'   # or --name <restore point>, or --latest
```

This needs free space for a second database and leaves the live stack and the backups untouched. It
prints the last change, the migrations and row counts of the copy: compare them with what you expect.
To try another target, use another label. `restore.sh --stop` stops the copy; its directory stays.

`--time` needs a change that was committed and archived after that moment. If nothing was written since,
PostgreSQL does not find the moment and the copy does not start: use `--latest`.

`--timeline current` (or a number) is for a target that an earlier promotion left behind.

Do this as a rehearsal every month. A backup that was never restored is not proven. The
[staging runbook](../../docs/STAGING_RUNBOOK.md#d1-restore-to-a-moment-in-isolation) has the commands, also for removing the copy.

## Promote the copy

```
promote-restore.sh <label> --devices-exported
```

1. It closes the stack: the backend, the purge and the backup timers stop, also after a reboot.
2. It switches to the restored directory. The damaged one stays where it is.
3. It checks that WAL archiving is on, repeats the database password and the migrations, and gives
   every account a new data generation and a higher revision ([reopen-after-restore.sql](postgres/reopen-after-restore.sql)). Every
   device must then resynchronize, and no old cursor is accepted by accident. All sessions end.
4. It makes a full backup of the new history.

If a step fails, correct the cause and run the same command again. Then:

```
stack.sh open                      # starts the backend and the backup timers
purge.sh --list-pending            # every account with a pending deletion
purge.sh --keep <account-id>       # for a deletion that was cancelled after the restore point
purge.sh --confirm-pending <n>     # the other n are right; the hourly purge runs again
```

The alarm for a missing purge stays on until you confirm. Each user signs in again and decides on
the device what happens to the data there.

To return to the replaced database instead, do not start it: its history ends at the promotion.
Restore from the backups with `--timeline`. Remove its directory by hand only after a rehearsal of
the new backups.

## Backup failures

| Alarm | Meaning and first step |
| --- | --- |
| `wal-archive`, `wal-size` | WAL stays on the host, so the disk fills. `journalctl -u 'dayflow-backup@*'`, then `backup.sh check`. Usual causes: an expired key, the bucket policy, the network |
| `backup-age` | No good backup for 26 hours. Run `backup.sh diff` and read its error |
| `recovery-window` | The oldest usable full backup is younger than 14 days. Run `backup.sh full`; look for a changed retention |
| `verify-age`, or a failed verify | A file in the repository is damaged. Run `backup.sh full` at once, then restore a copy with `--latest` |
| `archive-check-missing` | The daily check did not run. `systemctl list-timers 'dayflow-*'` |
| `data-disk-85` | PostgreSQL stops when the disk is full. Never delete anything in `pg_wal`: enlarge the volume, then repair the archive |

A deleted or overwritten backup file stays in the bucket as an old version for 30 days. The backup
identity cannot remove versions, so a stolen key cannot destroy the last copy at once.

## The host is lost

Prepare a new host as in [README.md](README.md) up to step 5. Before `deploy.sh` there must be no database: do not use
`--first-install`, because it would create a new, empty database that archives into the same
repository. This case is not scripted and was not rehearsed; plan it with the maintainer.
