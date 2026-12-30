#!/usr/bin/env bash
# Makes a copy restored by bin/restore.sh the live database (RECOVERY.md). First every device must
# have exported its data: changes after the restore point exist only there. The damaged directory
# stays where it is, untouched. The stack ends closed; bin/stack.sh open starts the backend. When a
# step fails, correct the cause and run the same command again.
#
# Usage: promote-restore.sh <label> --devices-exported
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
label="${1:-}"
[[ "$label" =~ ^[a-z0-9][a-z0-9-]{2,40}$ && "${2:-}" == --devices-exported && $# == 2 ]] \
  || die 'usage: promote-restore.sh <label> --devices-exported'
load_settings
[[ -n "$DAYFLOW_BACKEND_IMAGE" && -n "$DAYFLOW_PG_DIR" ]] || die 'no release is recorded'
take_lock
closed="$DAYFLOW_STATE_DIR/closed" restored="$DAYFLOW_DATA_DIR/pg-$label"
[[ -s "$restored/18/docker/PG_VERSION" ]] || die "$restored holds no PostgreSQL 18 database"
[[ ! -e "$restored/18/docker/recovery.signal" ]] || die 'the copy has not finished its recovery'
if [[ "$DAYFLOW_PG_DIR" == "$restored" && ! -e "$closed" ]]; then die 'this copy is already the live database'; fi

# 1. No device can write, and neither the purge nor a scheduled backup runs from here on, also after
# a reboot: stack.sh, purge.sh and dayflow-backup@.service look at these files.
persist purge-hold <<< "$label"
persist closed <<< "$label"
bounded 60 systemctl stop dayflow-purge.timer "${BACKUP_TIMERS[@]}"
bash "$BUNDLE_DIR/bin/render-config.sh"
remove_backend
DAYFLOW_RESTORE_DIR="$restored" restore_compose --profile verify down < /dev/null

# 2. The restored directory takes the place of the damaged one, which is kept.
if [[ "$DAYFLOW_PG_DIR" != "$restored" ]]; then
  compose stop postgres < /dev/null
  note "the replaced database stays in $DAYFLOW_PG_DIR"
  DAYFLOW_PG_DIR="$restored"
  write_release
fi
compose up -d --wait --wait-timeout 280 postgres < /dev/null || die 'PostgreSQL did not start on the restored directory'
[[ "$(sql <<< 'SHOW archive_mode;')" == on ]] || die 'archive_mode is not on: the restored database would run without WAL archiving'
[[ "$(sql <<< 'SELECT pg_is_in_recovery();')" == f ]] || die 'the database is still in recovery'

# The copy left recovery with archiving off, so the history file of its new timeline is not in the
# archive. Without it a later restore would pick the same timeline number again, and the archive
# would refuse that server's WAL.
compose exec -T postgres bash -c '
  cd "$PGDATA/pg_wal" || exit 1
  for file in *.history; do
    if [[ -e "$file" && ! -e "archive_status/$file.done" ]]; then : > "archive_status/$file.ready"; fi
  done' < /dev/null
archive_now
compose exec -T postgres bash -c '! compgen -G "$PGDATA/pg_wal/archive_status/*.history.ready" > /dev/null' < /dev/null \
  || die 'the timeline history was not archived'

# The restored moment may lie between a failed migration and its answer. Only an answered one shows
# what the schema is.
require_finished_migrations
# The restored database may be older than a maintenance that did not finish. The recorded version
# then fits again; otherwise stack.sh open leaves the backend off until a newer one is deployed.
if [[ -n "$DAYFLOW_MAINTENANCE" ]]; then
  compare_schema "$DAYFLOW_BACKEND_IMAGE"
  if [[ "$breaking_unknown" == false ]]; then
    DAYFLOW_MAINTENANCE=''
    write_release
  fi
fi

# 3. The restore point may lie before a password rotation and before a migration.
compose exec -T postgres dayflow-app-role < /dev/null
if [[ -z "$DAYFLOW_MAINTENANCE" ]]; then
  COMPOSE_LIMIT=900 compose run --rm -T migrate < /dev/null || die 'the migration of the restored database failed'
fi

# 4. New generation and revisions for every account, and no sessions.
compose exec -T -e PGOPTIONS="-c dayflow.reopen_restore=$label" postgres \
  psql -X -q -v ON_ERROR_STOP=1 -U postgres -d dayflow < "$BUNDLE_DIR/postgres/reopen-after-restore.sql" \
  || die 'the reopening script failed; nothing of it was applied'

# 5. The restored database is a new branch of the history: back it up before anybody uses it.
bash "$BUNDLE_DIR/bin/backup.sh" full
bash "$BUNDLE_DIR/bin/backup.sh" check

persist closed <<< ready
note "accounts: $(sql <<< 'SELECT count(*) FROM accounts;'); pending deletions: $(sql <<< 'SELECT count(*) FROM accounts WHERE purge_at IS NOT NULL;')"
note 'promoted and still closed. Next: stack.sh open, then purge.sh --list-pending and --confirm-pending'
if [[ -n "$DAYFLOW_MAINTENANCE" ]]; then note 'the recorded version is too old for this copy: after stack.sh open deploy a newer one'; fi
