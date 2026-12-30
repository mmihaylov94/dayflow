#!/usr/bin/env bash
# Restores the database into a new directory and starts it as the separate project dayflow-restore.
# The live stack and the backup repository are only read. bin/promote-restore.sh makes a verified
# copy the live database.
#
# Usage: restore.sh <label> --time '<YYYY-MM-DD HH:MM:SS+00>' [--timeline <number>|current]
#        restore.sh <label> --name <restore point> [--timeline <number>|current]
#        restore.sh <label> --latest
#        restore.sh --stop      Stops the copy. Its directory stays.
# --timeline is for a target on a branch that an earlier promotion left (RECOVERY.md).
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
usage="usage: restore.sh <label> --time '<YYYY-MM-DD HH:MM:SS+00>' | --name <restore point> | --latest [--timeline <n>|current]"
load_settings
[[ -n "$DAYFLOW_BACKEND_IMAGE" && -n "$DAYFLOW_PG_DIR" ]] || die 'no release is recorded'
take_lock
if [[ "${1:-}" == --stop ]]; then
  restore_compose --profile verify down < /dev/null
  exit 0
fi

label="${1:-}"
[[ "$label" =~ ^[a-z0-9][a-z0-9-]{2,40}$ ]] || die "$usage"
shift
target=()
while (($# > 0)); do
  case "$1" in
    --time)
      [[ "${2:-}" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}\ [0-9]{2}:[0-9]{2}:[0-9]{2}(\.[0-9]{1,6})?\+00$ ]] || die "$usage"
      target+=(--type=time "--target=$2" --target-action=promote)
      shift 2 ;;
    --name)
      [[ "${2:-}" =~ ^[A-Za-z0-9._-]{1,63}$ ]] || die "$usage"
      target+=(--type=name "--target=$2" --target-action=promote)
      shift 2 ;;
    --latest) target+=(--type=default); shift ;;
    --timeline)
      [[ "${2:-}" =~ ^([0-9]{1,5}|current)$ ]] || die "$usage"
      timeline="--target-timeline=$2"
      shift 2 ;;
    *) die "$usage" ;;
  esac
done
((${#target[@]} == 1 || ${#target[@]} == 3)) || die "$usage"
if [[ -n "${timeline:-}" ]]; then target+=("$timeline"); fi

export DAYFLOW_RESTORE_DIR="$DAYFLOW_DATA_DIR/pg-$label"
[[ ! -e "$DAYFLOW_RESTORE_DIR" ]] || die "$DAYFLOW_RESTORE_DIR exists already; choose another label"
mountpoint -q "$DAYFLOW_DATA_DIR" || die "$DAYFLOW_DATA_DIR is not a mounted file system"
needed="$(du -sk "$DAYFLOW_PG_DIR" | cut -f1)" free="$(df -Pk "$DAYFLOW_DATA_DIR" | awk 'NR == 2 { print $4 }')"
((free > needed + 1048576)) || die 'not enough free space for a second copy of the database'

bash "$BUNDLE_DIR/bin/render-config.sh"
for directory in "$DAYFLOW_RESTORE_DIR" "$DAYFLOW_RESTORE_DIR/18" "$DAYFLOW_RESTORE_DIR/18/docker"; do
  install -d -m 0700 -o "$PG_UID" -g "$PG_UID" "$directory"
done
restore_compose down < /dev/null
COMPOSE_LIMIT=7200 restore_compose run --rm -T restore pgbackrest --stanza=dayflow "${target[@]}" restore < /dev/null \
  || die 'the restore failed; the live database is unchanged'
# Fails when the target lies after the end of the archived WAL.
COMPOSE_LIMIT=3700 restore_compose up -d --wait --wait-timeout 3600 postgres < /dev/null \
  || die 'the copy did not reach the recovery target; the live database is unchanged'

note 'the copy is running; compare these values with what you expect:'
restore_compose exec -T postgres psql -X -q -v ON_ERROR_STOP=1 -U postgres -d dayflow <<'SQL'
SELECT pg_last_xact_replay_timestamp() AS last_change,
  (SELECT count(*) FROM _prisma_migrations WHERE finished_at IS NOT NULL) AS migrations,
  (SELECT count(*) FROM _prisma_migrations WHERE finished_at IS NULL AND rolled_back_at IS NULL) AS unfinished_migrations,
  (SELECT count(*) FROM accounts) AS accounts,
  (SELECT count(*) FROM tasks) AS tasks;
SQL
note "the copy is in $DAYFLOW_RESTORE_DIR; stop it with restore.sh --stop"
