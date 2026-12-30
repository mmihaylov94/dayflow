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
| Registration | The account is gone, and a device that belongs to it refuses every other account, also a new one with the same address. On that device: export, log out, register again, sign in, restore the file |

## Before you decide

1. Find out what is damaged. A backend that does not start is not a reason to restore: use
   `rollback.sh` or fix forward.
2. **Take every device offline, then export on it.** Turn on flight mode, open *Profile → Backup and
   restore* and choose *Export backup*. **Keep each device offline until its export is saved.** What the
   server loses exists only on the devices, and a device replaces its data by the server's at its
   first synchronization after the restore. Find out which file is the fullest, and **whether it
   holds the damage**: a device that synchronized doubled or wrong data has it in its export too.
3. Choose the target. Before each migration `deploy.sh` prints a restore point `deploy-<revision>-<time>`
   with the time for `--time`. Later you find it in the journal (`journalctl -t dayflow-deploy`, only for
   releases from GitHub). The name holds the same time: `…-20261230T101500Z` is
   `2026-12-30 10:15:00+00`.

## Restore into an isolated copy

```
restore.sh <label> --time '2026-12-30 10:15:00+00'   # or --latest
```

This needs free space for a second database and leaves the live stack and the backups untouched. It
prints the last change, the migrations and row counts of the copy: compare them with what you expect.
To try another target, use another label. `restore.sh --stop` stops the copy; its directory stays.

`--time` needs a change that was committed and archived after that moment. If nothing was written since,
PostgreSQL does not find the moment and the copy does not start: use `--latest`.

`--timeline current` (or a number) is for a target that an earlier promotion left behind.

Promote only a copy that was restored **after** the last promotion. An older one may have the
[timeline](https://www.postgresql.org/docs/18/continuous-archiving.html#BACKUP-TIMELINES) number of the live
database; the archive then refuses its files, and the promotion stops, closed. Restore a new copy.

Do this as a rehearsal every month. A backup that was never restored is not proven. The
[staging runbook](../../docs/STAGING_RUNBOOK.md#d1-restore-to-a-moment-in-isolation) has the commands, also for removing the copy.

## Promote the copy

```
promote-restore.sh <label> --devices-exported
```

1. It closes the stack: no backend, no purge and no scheduled backup, also after a reboot. The
   container of the backend is removed, because Docker could start a stopped one again.
2. It switches to the restored directory. The damaged one stays where it is.
3. It checks that WAL archiving is on, repeats the database password and the migrations, and gives
   every account a new data generation and a higher revision ([reopen-after-restore.sql](postgres/reopen-after-restore.sql)). Every
   device must then resynchronize, and no old cursor is accepted by accident. All sessions end.
4. It makes a full backup of the new history.

If a step fails, correct the cause and run the same command again. Then:

```
stack.sh open                      # starts the backend and the backup timers; safe to repeat
purge.sh --list-pending            # every account with a pending deletion
purge.sh --keep <account-id>       # for a deletion that was cancelled after the restore point
purge.sh --confirm-pending <n>     # the other n are right; the hourly purge runs again
```

The alarm for a missing purge stays on until you confirm. If `open` starts only PostgreSQL, a maintenance
is still unfinished: deploy a version that works with the schema ([README.md](README.md#releases)).

Then the devices:

1. Turn off flight mode and sign in again with the same account. **The app asks nothing about the
   data:** it loads the server's state and replaces its own with it. Only changes that were never sent
   stay; they are sent, or appear under *Sync conflicts* ([reset](../../docs/SYNC_PROTOCOL.md#12-bootstrap-and-full-resynchronization)).
2. On **one** device of each account, signed in, restore the fullest export **that does not hold the
   damage** (*Profile → Backup and restore*). It replaces the data of the whole account, and the other
   devices follow. **If every export holds the damage, restore none:** the damage would come back.
   Leave it out too if nothing is missing.
3. Without this step everything synchronized after the restore point is missing. Enter by hand what is
   still missing then, also what exists only in another device's file.

To return to the replaced database instead, do not start it: its history ends at the promotion.
Restore from the backups with `--timeline`. Remove its directory by hand only after a rehearsal of
the new backups.

## A migration did not finish

`deploy.sh` says *the migration failed*, or later *the migration … did not finish*. Prisma leaves the record of
such a migration open and refuses every later one (error P3009), until somebody says what happened to it. Every release stops until then, before it changes anything. No data
is lost. An old version that still serves goes on serving.

**1. Look.** The image is the one of the release that failed; `deploy.sh` printed this command then.

```
migration.sh <image@digest>
docker logs --tail 50 dayflow-staging-postgres-1
```

The first command shows the SQL of the migration, then what the database lacks compared with that image. It
changes nothing. The second one usually shows the reason.

**2. Decide.** Every migration here is one transaction, so PostgreSQL applied all of it or nothing. One of its
changes is therefore enough to know. Choose one that only **this** migration makes, and look for it in the
database itself, before either answer:

```
docker exec -it dayflow-staging-postgres-1 psql -U postgres -d dayflow
```

`\d <table>` shows columns, indexes, checks and triggers, `\df` functions, `\dv` views.

| The database | Then the migration was | Answer |
| --- | --- | --- |
| Lacks what the SQL creates, or still has what the SQL drops | Never applied. The usual case after an error in the SQL | `migration.sh <image@digest> --rolled-back <migration>` |
| Has what the SQL creates, and lacks what it drops | Applied. Only the record is missing, after a crash | `migration.sh <image@digest> --applied <migration>` |

**Compare the definition, not only the name:** a check or an index can be dropped and made again under the same name.

Where the comparison of step 1 can show the change, it must agree. For a migration that was never applied it shows `[+]` or `[*]` for what the SQL
creates or changes, and `[-]` for what it drops. **It alone is no proof:** it cannot show partial indexes, views, rows,
checks, triggers and functions, and another migration that waits too can be the reason for a line. For what it cannot
show, the database alone decides.

**If you are not sure, or the two do not agree, do not answer.** Restore to the time that `deploy.sh` printed before
the migration. A wrong `--applied` starts a version on a schema that it does not fit, without any message.

The answer runs [`prisma migrate resolve`](https://www.prisma.io/docs/orm/prisma-migrate/workflows/patching-and-hotfixing#failed-migration) in the service `migrate`. It
changes only Prisma's record, never the schema.

**3. Deploy.** From GitHub or on the host:

- never applied: a corrected release. If the backend is off, the recorded version serves again too:
  `deploy.sh` with `DAYFLOW_BACKEND_IMAGE` and `DAYFLOW_BACKEND_REVISION` of `/var/lib/dayflow/release.env`. After that a corrected
  release with a `breaking` migration needs `--maintenance` again. If the SQL itself is wrong, the correction has to
  change a merged migration, which the GitHub check *Backend changes* refuses. That exception is a decision of the owner. The same
  check fails for the merge commit on `main` too, so *Deploy staging* refuses that commit; the next merged one can be deployed;
- applied: the same release once more, or a newer one.

When `promote-restore.sh` stops with this message, the restored moment lies between the failure and the answer:
do steps 1 and 2, then run the promotion again. If `migration.sh` cannot log in, the moment is older than the last
password change: run `stack.sh apply-config` first.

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
repository. It also refuses when the disk holds a database but `/var/lib/dayflow/release.env` is gone: then
that record is lost, not the data. This case is not scripted and was not rehearsed; plan it with the maintainer.
