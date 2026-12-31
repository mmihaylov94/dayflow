#!/usr/bin/env bash
# CI job "Staging recovery rehearsal": backups, restore and promotion on a simulated host
# (staging-lib.sh), with pgBackRest against a local S3 service over TLS.
#
# Usage: bash .github/ci/staging-recovery.sh   (Linux runner with Docker, sudo and systemd; CI=true)
#
# This is a simulation: it proves the procedure of infrastructure/staging/RECOVERY.md, not the live
# bucket, keys or host. One history runs through it:
#   base | T0 | early | T1 | late, early deleted, a deletion cancelled, a new database password | T2
#   first restore to T1 and promotion: early is back, late is gone; then "after" is written
#   second restore to T0, before the first one's point, and promotion: only base is left
#   an isolated look at T2 on the abandoned first timeline
#   after an outage of S3, a third restore, of the newest state, and its promotion
#   a maintenance that fails, and a fourth restore to the moment before it, with its promotion
source "$(dirname "${BASH_SOURCE[0]}")/staging-lib.sh"

# moment: a point in time with a quiet second on both sides, so whole seconds are exact.
moment() {
  sleep 2
  db "SELECT to_char(date_trunc('second', clock_timestamp()) AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI:SS') || '+00';"
}
tasks() { db "SELECT COALESCE(string_agg(title, ',' ORDER BY title), '') FROM tasks;"; }
copied_tasks() { copy "$1" exec -T postgres psql -XAtq -U postgres -d dayflow -c "SELECT COALESCE(string_agg(title, ',' ORDER BY title), '') FROM tasks;"; }
backups() { live exec -T postgres pgbackrest --stanza=dayflow --output=json info | jq '[.[].backup[].label]' -c; }
objects() { s3 list-objects-v2 --bucket "$BUCKET" --query 'Contents[].Key' --output json | jq -r '.[]' | sort; }
timeline() { db 'CHECKPOINT; SELECT timeline_id FROM pg_control_checkpoint();'; }
client_ready() { client expect GET /health/ready 200; }

# ------------------------------------------------------------------------------------------------
step 'Images and host'
build_images
install_host
metadata_rule -I # a runner on AWS lets containers reach its metadata service
sudo systemctl enable --now dayflow-metadata.service > /dev/null 2>&1 || fail 'the rule for programs on the host did not start'
setting POSTGRES_IMAGE "$(publish dayflow-ci-postgres:1 127.0.0.1:5000/dayflow-staging-postgres 1)"
image="$(publish dayflow-ci-backend:1 "$BACKEND_REPOSITORY" 1)"

step 'First installation with the first full backup'
host_ok deploy.sh "$image" "$(revision 1)" --first-install
client_ready
live exec -T postgres pgbackrest --stanza=dayflow --output=json info > "$work/info.json"
[[ "$(jq -r '.[0].cipher' "$work/info.json")" == aes-256-cbc ]] || fail 'the repository is not encrypted'
[[ "$(jq -r '.[0].backup | length' "$work/info.json")" == 1 ]] || fail 'there is not exactly one backup'
ok 'the repository holds one encrypted full backup'

step 'Measurements read the real pgBackRest and PostgreSQL output (B8)'
host_ok backup.sh verify
measure
expect_metric ArchiveHealthy 1
expect_metric BackupAgeHours 0
expect_metric RecoveryWindowOk 1
expect_metric VerifyAgeDays 0
host_ok check.sh --gate
# A finished segment that waits for more than 15 minutes. PostgreSQL ignores a file of this name.
in_postgres() { live exec -T postgres bash -c "$1"; }
# shellcheck disable=SC2016 # expanded in the container
in_postgres 'touch -d "20 minutes ago" "$PGDATA/pg_wal/archive_status/ci.ready"'
measure
expect_metric ArchiveHealthy 0
# shellcheck disable=SC2016
in_postgres 'rm "$PGDATA/pg_wal/archive_status/ci.ready"'
measure
expect_metric ArchiveHealthy 1

# ------------------------------------------------------------------------------------------------
step 'History: base, T0, early, T1, then changes that the restore must undo'
client register "$work/phone" invitee1@example.invalid
client verify "$work/phone"
client register "$work/other" invitee2@example.invalid
client verify "$work/other" # never synchronizes, so it has no account_sync row
client push "$work/phone" base
t0="$(moment)"
sleep 2
client push "$work/phone" early
db "UPDATE accounts SET purge_at = now() - interval '1 hour' WHERE email = 'invitee2@example.invalid';"
t1="$(moment)"
sleep 2
client push "$work/phone" late
client delete "$work/phone" early
db "UPDATE accounts SET purge_at = NULL WHERE email = 'invitee2@example.invalid';"
secret_parameter database-password "$(openssl rand -hex 32)"
host_fails 'database password is not applied' deploy.sh "$image" "$(revision 1)"
client_ready
host_ok stack.sh apply-config
client_ready
ok 'the new database password works'
t2="$(moment)"
sleep 2
cp "$work/phone" "$work/before-first"
db 'SELECT pg_current_xact_id();' > /dev/null # a commit after T2: recovery stops there
host_ok backup.sh check
echo "T0 $t0, T1 $t1, T2 $t2"

step 'Restore: a moment that no backup covers fails and changes nothing (B7)'
backups > "$work/backups.before"
objects > "$work/objects.before"
host_fails 'did not reach the recovery target; the live database is unchanged' restore.sh future --time "$(date -u -d '+1 hour' '+%Y-%m-%d %H:%M:%S')+00"
host_ok restore.sh --stop

step 'Restore to T1 in isolation (B7)'
host_ok restore.sh first --time "$t1"
[[ "$(copied_tasks first)" == base,early ]] || fail "the copy holds: $(copied_tasks first)"
[[ "$(tasks)" == base,late ]] || fail "the live database holds: $(tasks)"
[[ "$(copy first exec -T postgres psql -XAtq -c 'SHOW archive_mode;')" == off ]] || fail 'the copy archives into the live repository'
# The copy has the password of T1; promote-restore.sh does the same later.
copy first exec -T postgres dayflow-app-role > /dev/null || fail 'the password of the copy could not be set'
copy first --profile verify up -d --no-deps --wait --wait-timeout 120 backend > /dev/null 2>&1 || fail 'a backend on the copy did not become ready'
copy first exec -T backend node node_modules/prisma/build/index.js migrate status > "$work/status" 2>&1 || { sanitize < "$work/status"; fail 'the migration status of the copy is not clean'; }
grep -q 'Database schema is up to date' "$work/status" || fail 'the copy has pending migrations'
client_ready
backups | cmp -s - "$work/backups.before" || fail 'the restore changed the backups'
objects | comm -13 - "$work/objects.before" > "$work/lost"
[[ ! -s "$work/lost" ]] || fail "the restore removed $(wc -l < "$work/lost") object(s) from the repository"
ok 'the copy is right; the live stack and the repository are as before'

# ------------------------------------------------------------------------------------------------
step 'Promotion of the first copy: closed until the operator opens it (B17, B20)'
host_fails 'usage: promote-restore.sh' promote-restore.sh first
library sql < "$bundle/postgres/reopen-after-restore.sql" > "$work/reopen" 2>&1 && fail 'the reopening script ran without the name of a restore'
grep -q 'set dayflow.reopen_restore' "$work/reopen" || fail 'the reopening script failed for another reason'
host_ok promote-restore.sh first --devices-exported
[[ "$(recorded PG_DIR)" == /srv/dayflow/pg-first ]] || fail 'the promoted directory is not recorded'
sudo test -s /srv/dayflow/pg-initial/18/docker/PG_VERSION || fail 'the replaced directory is gone'
expect_no_backend 'promoted, not opened'
host_fails 'closed after a restore' deploy.sh "$image" "$(revision 1)"
[[ "$(tasks)" == base,early ]] || fail "the promoted database holds: $(tasks)"
[[ "$(timeline)" == 2 ]] || fail "the promoted database is on timeline $(timeline), expected 2"
[[ "$(db 'SELECT left(last_archived_wal, 8) FROM pg_stat_archiver;')" == 00000002 ]] || fail 'the promoted database does not archive its own timeline'
ok 'the promoted database archives on timeline 2'

step 'Closed: a restart of Docker starts no backend, and no scheduled backup runs (B20)'
enable_unit
expect_no_backend 'after the unit started'
restart_docker
expect_no_backend 'after a restart of Docker'
checks() { sudo grep -c '^metric ArchiveCheckSuccess ' "$calls" || true; }
before="$(checks)"
sudo systemctl start dayflow-backup@check.service || fail 'a skipped backup must end without an error'
[[ "$(systemctl show --property=ConditionResult --value dayflow-backup@check.service)" == no && "$(checks)" == "$before" ]] || fail 'the scheduled backup ran'
ok 'the scheduled backup was skipped'

step 'The purge waits for the operator (B20)'
host_ok stack.sh open
client_ready
sudo systemctl start dayflow-purge.service || fail 'a held purge must end without an error'
[[ "$(db 'SELECT count(*) FROM accounts;')" == 2 ]] || fail 'the held purge deleted an account'
# The list prints addresses, so it needs a terminal and its output stays here.
sudo script --quiet --return --command "bash $bundle/bin/purge.sh --list-pending" "$work/pending" > /dev/null < /dev/null || fail 'the list of pending deletions failed'
[[ "$(sudo grep -c invitee2@example.invalid "$work/pending")" == 1 ]] || fail 'the list does not hold the restored deletion'
host_fails '1 deletions are pending' purge.sh --confirm-pending 0
host_ok purge.sh --keep "$(db "SELECT id FROM accounts WHERE email = 'invitee2@example.invalid';")"
host_ok purge.sh --confirm-pending 0
sudo systemctl start dayflow-purge.service || fail 'the purge failed'
[[ "$(db 'SELECT count(*) FROM accounts;')" == 2 ]] || fail 'the purge deleted the account that was kept'
expect_metric PurgeSuccess 1

step 'Devices start again: no session, no old cursor (B17)'
client signed-out "$work/phone"
client sign-in "$work/phone"
client reset "$work/phone" "$work/before-first"
client synced "$work/phone" base,early
client push "$work/phone" after
cp "$work/phone" "$work/before-second"
client reset "$work/phone" "$work/before-first"
ok 'also after a new write'
client sign-in "$work/other"
client synced "$work/other" ''

# ------------------------------------------------------------------------------------------------
step 'Second restore, to T0 before the first restore point, and its promotion (B17)'
host_ok restore.sh second --time "$t0"
[[ "$(copied_tasks second)" == base ]] || fail "the copy holds: $(copied_tasks second)"
host_ok promote-restore.sh second --devices-exported
[[ "$(timeline)" == 3 ]] || fail "the second promotion is on timeline $(timeline), expected 3"
[[ "$(db 'SELECT left(last_archived_wal, 8) FROM pg_stat_archiver;')" == 00000003 ]] || fail 'the second promotion does not archive its own timeline'
host_ok stack.sh open
client_ready
host_ok purge.sh --confirm-pending 0
client sign-in "$work/phone"
client reset "$work/phone" "$work/before-second"
client synced "$work/phone" base
client push "$work/phone" again
client reset "$work/phone" "$work/before-second"
ok 'cursors of the first branch are refused, also after a new write'

step 'A moment on the abandoned timeline can still be restored in isolation'
host_ok restore.sh branch --time "$t2" --timeline 1
[[ "$(copied_tasks branch)" == base,late ]] || fail "the copy holds: $(copied_tasks branch)"
host_ok restore.sh --stop
[[ "$(tasks)" == again,base ]] || fail "the live database holds: $(tasks)"

# ------------------------------------------------------------------------------------------------
step 'The S3 service is down: archiving fails, alerts, and stops a release (B8)'
docker stop --time 20 dayflow-ci-s3 > /dev/null
db 'SELECT pg_switch_wal();' > /dev/null
client push "$work/phone" stored
failing() { [[ "$(db "SELECT COALESCE(last_failed_time > COALESCE(last_archived_time, '-infinity'), false) FROM pg_stat_archiver;")" == t ]]; }
until_true 240 'PostgreSQL reports the failed archiving' failing
if sudo systemctl start dayflow-backup@check.service; then fail 'the archive check should have failed'; fi
until_true 60 'the owner was alerted' alerted dayflow-backup@check.service
measure
expect_metric ArchiveHealthy 0
expect_metric BackupAgeHours 999
host_fails 'WAL archiving is failing or behind' check.sh --gate
client_ready
ok 'the backend serves without the backup service'

step 'The S3 service returns: archiving catches up by itself (B8)'
docker start dayflow-ci-s3 > /dev/null
archived() { [[ "$(db "SELECT NOT EXISTS (SELECT FROM pg_ls_archive_statusdir() WHERE name LIKE '%.ready') AND COALESCE(last_archived_time > last_failed_time, true) FROM pg_stat_archiver;")" == t ]]; }
until_true 240 'every waiting segment is archived' archived
sudo systemctl start dayflow-backup@check.service || fail 'the archive check failed'
sudo systemctl start dayflow-backup@diff.service || fail 'the differential backup failed'
measure
expect_metric ArchiveHealthy 1
expect_metric BackupAgeHours 0
expect_metric ArchiveCheckSuccess 1
expect_metric BackupSuccess 1

# ------------------------------------------------------------------------------------------------
step 'The newest state, restored and promoted as in step D4 of the runbook (B7, B17)'
host_ok backup.sh check
host_ok restore.sh newest --latest
[[ "$(copied_tasks newest)" == again,base,stored ]] || fail "the copy holds: $(copied_tasks newest)"
host_ok promote-restore.sh newest --devices-exported
[[ "$(timeline)" == 4 ]] || fail "the third promotion is on timeline $(timeline), expected 4"
taken="$(backups)"
host_ok stack.sh open
client_ready
[[ "$(backups)" != "$taken" ]] || fail 'opening made no backup in place of the skipped ones'
host_fails 'the stack is not closed' stack.sh open
host_ok purge.sh --confirm-pending 0
client signed-out "$work/phone"
client sign-in "$work/phone"
client synced "$work/phone" again,base,stored

# ------------------------------------------------------------------------------------------------
step 'A maintenance fails, and a restore to the time that deploy.sh printed leaves it (B7, B19)'
docker build --quiet --tag dayflow-ci-backend:2 - > /dev/null << EOF
FROM dayflow-ci-backend:1
LABEL org.opencontainers.image.revision=$(revision 2)
USER root
RUN mkdir prisma/migrations/20990101000000_ci_breaking && echo 'CREATE TABLE ci_breaking (id integer);' > prisma/migrations/20990101000000_ci_breaking/migration.sql
USER node
CMD ["node", "-e", "process.exit(1)"]
EOF
broken="$(publish dayflow-ci-backend:2 "$BACKEND_REPOSITORY" 2)"
echo 'breaking 20990101000000_ci_breaking' | sudo tee -a "$bundle/schema-compat.txt" > /dev/null
host_fails 'the backend is stopped' deploy.sh "$broken" "$(revision 2)" --maintenance
point="$(sed -nE "s/.*restore\.sh <label> --time '([^']+)'.*/\1/p" "$work/output")"
[[ -n "$point" ]] || fail 'deploy.sh printed no time for a restore'
breaking() { db "SELECT to_regclass('public.ci_breaking') IS NOT NULL;"; }
[[ "$(breaking)" == t && "$(recorded MAINTENANCE)" == "$(revision 2)" ]] || fail 'the maintenance is not in the state that this step needs'
host_ok backup.sh check
host_ok restore.sh before --time "$point"
host_ok promote-restore.sh before --devices-exported
[[ "$(timeline)" == 5 ]] || fail "the fourth promotion is on timeline $(timeline), expected 5"
[[ "$(breaking)" == f && -z "$(recorded MAINTENANCE)" ]] || fail 'the promotion did not end the maintenance'
host_ok stack.sh open
client_ready
[[ "$(docker inspect --format '{{.Config.Image}}' dayflow-staging-backend-1)" == "$image" ]] || fail 'another version than the recorded one is serving'
host_ok purge.sh --confirm-pending 0
client sign-in "$work/phone"
client synced "$work/phone" again,base,stored

check_redaction
