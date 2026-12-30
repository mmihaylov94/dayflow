# shellcheck shell=bash
# Shared by the scripts in this directory, which source it first. They run as root on the staging
# host through `bash <script>`. Rules: no tracing, no secret in an argument or in output, a time
# limit on every external command, and nothing here deletes a data directory or a volume.
set -euo pipefail
case "$-" in *x*) echo 'dayflow: refusing to run with tracing, which would print secrets.' >&2; exit 2 ;; esac
umask 077
export LC_ALL=C

BUNDLE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
HOST_ENV="${DAYFLOW_HOST_ENV:-/etc/dayflow/host.env}"
PG_UID=999
BACKUP_TIMERS=(dayflow-backup-full.timer dayflow-backup-diff.timer dayflow-backup-check.timer dayflow-backup-verify.timer)

note() { printf 'dayflow: %s\n' "$*"; }
die() { printf 'dayflow: %s\n' "$*" >&2; exit 1; }

# bounded <seconds> <command...>
bounded() { timeout --kill-after=10 "$@"; }

# Reads NAME=value lines. Only DAYFLOW_ names and harmless characters; never evaluated by the shell.
read_env() {
  local line
  while IFS= read -r line || [[ -n "$line" ]]; do
    if [[ -z "$line" || "$line" == \#* ]]; then continue; fi
    [[ "$line" =~ ^(DAYFLOW_[A-Z0-9_]+)=([A-Za-z0-9._:/@-]*)$ ]] || die "$1 has an invalid line for ${line%%=*}"
    export "${BASH_REMATCH[1]}=${BASH_REMATCH[2]}"
  done < "$1"
}

setting() { [[ "${!1:-}" =~ $2 ]] || die "$1 is missing or invalid in $HOST_ENV"; }

load_settings() {
  [[ -r "$HOST_ENV" ]] || die "cannot read $HOST_ENV (copy host.env.example)"
  read_env "$HOST_ENV"
  local prefix='^(10|172|192)\.[0-9]{1,3}\.[0-9]{1,3}$' name
  setting DAYFLOW_REGION '^[a-z]{2}(-[a-z]+)+-[0-9]$'
  setting DAYFLOW_PARAMETER_PREFIX '^(/[A-Za-z0-9._-]+)+$'
  setting DAYFLOW_ALERT_TOPIC_ARN '^arn:aws[a-z-]*:sns:[a-z0-9-]+:[0-9]{12}:[A-Za-z0-9_-]+$'
  setting DAYFLOW_AWS_LOGS '^(on|off)$'
  setting DAYFLOW_LOG_GROUP '^[A-Za-z0-9._/-]+$'
  setting DAYFLOW_BACKEND_REPOSITORY '^[a-z0-9.:/_-]+$'
  setting DAYFLOW_POSTGRES_IMAGE '^[a-z0-9.:/_-]+@sha256:[0-9a-f]{64}$'
  for name in DAYFLOW_DATA_DIR DAYFLOW_STATE_DIR DAYFLOW_RUNTIME_DIR; do setting "$name" '^(/[A-Za-z0-9._-]+)+$'; done
  setting DAYFLOW_PROXY_MODE '^(host|network)$'
  setting DAYFLOW_BACKEND_PORT '^[1-9][0-9]{3,4}$'
  if [[ "$DAYFLOW_PROXY_MODE" == network ]]; then
    setting DAYFLOW_PROXY_NETWORK '^[a-zA-Z0-9][a-zA-Z0-9_.-]+$'
    setting DAYFLOW_PROXY_ADDRESS '^[0-9]{1,3}(\.[0-9]{1,3}){3}$'
  fi
  for name in DAYFLOW_PRIVATE_PREFIX DAYFLOW_EDGE_PREFIX DAYFLOW_RESTORE_PREFIX; do setting "$name" "$prefix"; done
  setting DAYFLOW_SMTP_HOST '^[a-z0-9.-]+$'
  setting DAYFLOW_BACKUP_BUCKET '^[a-z0-9.-]{3,63}$'
  setting DAYFLOW_BACKUP_ENDPOINT '^[a-z0-9.-]+$'
  setting DAYFLOW_BACKUP_PORT '^[0-9]{2,5}$'
  setting DAYFLOW_BACKUP_URI_STYLE '^(host|path)$'
  setting DAYFLOW_BACKUP_CA_FILE '^(/[A-Za-z0-9._-]+)+$'
  mkdir -p "$DAYFLOW_STATE_DIR"
  read_release
}

# The release this host runs: written by deploy, rollback and promote-restore only.
read_release() {
  DAYFLOW_BACKEND_IMAGE='' DAYFLOW_BACKEND_REVISION='' DAYFLOW_PREVIOUS_IMAGE='' DAYFLOW_PREVIOUS_REVISION=''
  # DAYFLOW_MAINTENANCE names the revision whose breaking migration started and did not end with a
  # running backend. The recorded image may then be too old for the schema, so nothing starts it.
  DAYFLOW_PG_DIR='' DAYFLOW_INSTALLED_AT='' DAYFLOW_MAINTENANCE=''
  if [[ -e "$DAYFLOW_STATE_DIR/release.env" ]]; then read_env "$DAYFLOW_STATE_DIR/release.env"; fi
  export DAYFLOW_BACKEND_IMAGE DAYFLOW_PG_DIR
}

# persist <name>: replaces a file of the state directory with standard input. The file is whole at any
# moment, and after a power cut too: the database is on another disk and must not be ahead of it.
persist() {
  local file="$DAYFLOW_STATE_DIR/$1"
  cat > "$file.new"
  sync "$file.new"
  mv -f "$file.new" "$file"
  sync "$DAYFLOW_STATE_DIR"
}

write_release() {
  local name
  for name in BACKEND_IMAGE BACKEND_REVISION PREVIOUS_IMAGE PREVIOUS_REVISION PG_DIR INSTALLED_AT MAINTENANCE; do
    name="DAYFLOW_$name"
    printf '%s=%s\n' "$name" "${!name}"
  done | persist release.env
}

# One operation at a time, after load_settings; a script started by another one shares its lock.
take_lock() {
  if [[ -n "${DAYFLOW_LOCK_HELD:-}" ]]; then return 0; fi
  exec 9> "$DAYFLOW_STATE_DIR/lock"
  flock -w 600 9 || die 'another Dayflow operation is still running'
  export DAYFLOW_LOCK_HELD=1
  read_release # the other operation may have changed it
}

# The live stack. COMPOSE_LIMIT is the time limit in seconds.
compose() {
  local files=(-f "$BUNDLE_DIR/compose.yaml" -f "$BUNDLE_DIR/compose.proxy-$DAYFLOW_PROXY_MODE.yaml")
  if [[ "$DAYFLOW_AWS_LOGS" == on ]]; then files+=(-f "$BUNDLE_DIR/compose.aws.yaml"); fi
  # The CI rehearsal adds its test services here; ignored everywhere else.
  if [[ "${CI:-}" == true && -n "${DAYFLOW_CI_OVERLAY:-}" ]]; then files+=(-f "$DAYFLOW_CI_OVERLAY"); fi
  # Compose refuses an empty variable also for services it does not touch (first installation).
  DAYFLOW_BACKEND_IMAGE="${DAYFLOW_BACKEND_IMAGE:-none}" DAYFLOW_PG_DIR="${DAYFLOW_PG_DIR:-/none}" \
    bounded "${COMPOSE_LIMIT:-300}" docker compose --env-file /dev/null "${files[@]}" "$@"
}

restore_compose() {
  local files=(-f "$BUNDLE_DIR/compose.restore.yaml")
  if [[ "${CI:-}" == true && -n "${DAYFLOW_CI_RESTORE_OVERLAY:-}" ]]; then files+=(-f "$DAYFLOW_CI_RESTORE_OVERLAY"); fi
  DAYFLOW_RESTORE_DIR="${DAYFLOW_RESTORE_DIR:-/none}" \
    bounded "${COMPOSE_LIMIT:-300}" docker compose --env-file /dev/null "${files[@]}" "$@"
}

# SQL on standard input, as the superuser over the container's local socket.
sql() { compose exec -T postgres psql -X -q -A -t -v ON_ERROR_STOP=1 -U postgres -d dayflow; }

pgbackrest() { compose exec -T postgres pgbackrest --stanza=dayflow "$@" < /dev/null; }

# backend_run <image> <docker options...> -- <command...>: a throw-away container without network.
backend_run() {
  local image="$1" options=()
  shift
  while [[ "$1" != -- ]]; do options+=("$1"); shift; done
  shift
  bounded 120 docker run --rm --pull never --network none --read-only --cap-drop ALL \
    --security-opt no-new-privileges "${options[@]}" "$image" "$@" < /dev/null
}

metric() {
  bounded 30 aws cloudwatch put-metric-data --region "$DAYFLOW_REGION" --namespace Dayflow/Staging \
    --metric-name "$1" --value "$2" --unit "${3:-None}" < /dev/null > /dev/null 2>&1 \
    || note "the metric $1 could not be published"
}

alert() { bash "$BUNDLE_DIR/bin/notify-failure.sh" "$1" || true; }

backend_running() { [[ -n "$(compose ps -q --status running backend < /dev/null)" ]]; }

# Closes the current WAL segment and waits until it is in the archive (at most 2 minutes).
archive_now() {
  local segment i
  segment="$(sql <<< 'SELECT pg_walfile_name(pg_switch_wal());')"
  [[ "$segment" =~ ^[0-9A-F]{24}$ ]] || die 'the WAL segment could not be closed'
  for ((i = 0; i < 60; i++)); do
    if [[ "$(sql <<< "SELECT COALESCE(left(last_archived_wal, 24) >= '$segment', false) FROM pg_stat_archiver;")" == t ]]; then return 0; fi
    sleep 2
  done
  die 'the WAL archive does not accept new segments (RECOVERY.md, backup failures)'
}

# migrations_where <condition>: names in Prisma's table, without attempts that were answered as rolled back.
migrations_where() {
  local exists
  exists="$(sql <<< "SELECT to_regclass('public._prisma_migrations') IS NOT NULL;")" || return 1
  if [[ "$exists" == t ]]; then
    sql <<< "SELECT migration_name FROM _prisma_migrations WHERE $1 AND rolled_back_at IS NULL;" | sort
  fi
}
applied_migrations() { migrations_where 'finished_at IS NOT NULL'; }
unfinished_migration() { migrations_where 'finished_at IS NULL'; }

# After a migration that failed or was interrupted Prisma refuses every later one (P3009), until the
# operator has said what happened to it.
require_finished_migrations() {
  local open
  open="$(unfinished_migration)" || die 'the applied migrations could not be read'
  [[ -z "$open" ]] || die "the migration $open did not finish; bin/migration.sh is the way out (RECOVERY.md, a migration did not finish)"
}

image_migrations() {
  backend_run "$1" -- node -e "for (const e of require('node:fs').readdirSync('prisma/migrations', { withFileTypes: true })) if (e.isDirectory()) console.log(e.name)" | sort
}

# compare_schema <image>: sets breaking_added when the image would add a breaking migration, and
# breaking_unknown when it does not know an applied one, so it can never run on this database. An
# unclassified migration always stops (B19).
compare_schema() {
  local applied known line migration class
  breaking_added=false breaking_unknown=false
  applied="$(applied_migrations)" || die 'the applied migrations could not be read'
  known="$(image_migrations "$1")" || die 'the migrations of the image could not be read'
  [[ -n "$known" ]] || die 'the image holds no migrations'
  # comm puts a tab before the lines that only the image has.
  while IFS= read -r line; do
    migration="${line#$'\t'}"
    if [[ -z "$migration" ]]; then continue; fi
    class="$(awk -v name="$migration" '$1 !~ /^#/ && $2 == name { print $1 }' "$BUNDLE_DIR/schema-compat.txt")"
    case "$class" in
      compatible) ;;
      breaking)
        note "breaking migration: $migration"
        if [[ "$line" == "$migration" ]]; then breaking_unknown=true; else breaking_added=true; fi ;;
      *) die "the migration $migration is not classified in schema-compat.txt; install the bundle of this revision" ;;
    esac
  done < <(comm -3 <(printf '%s\n' "$applied") <(printf '%s\n' "$known"))
}

# Replaces the backend container and waits for readiness. The database is not touched.
start_backend() {
  DAYFLOW_BACKEND_IMAGE="$1" compose up -d --no-deps --wait --wait-timeout 180 backend < /dev/null
}

# Where no backend may run, its container goes. A stopped one is not enough: when the Docker daemon
# starts, it starts a container again that has `restart: on-failure` and ended with an error code.
remove_backend() { compose rm --stop --force backend < /dev/null; }

# A database password that was stored but not applied would lock out the old and the new version.
# Call it after render-config.sh; the container still has the file it was started with.
require_applied_password() {
  compose exec -T postgres cmp -s - /etc/dayflow/database-password < "$DAYFLOW_RUNTIME_DIR/database-password" \
    || die 'the stored database password is not applied, or PostgreSQL does not run; run stack.sh apply-config first'
}

# require_image_space [<image>]: before a pull; nothing is checked for an image that is here already.
# Images are on Docker's disk, which the other applications use too. Starting value: 3 GiB free. Old
# images go by hand (README.md, releases).
require_image_space() {
  local images free
  if (($# > 0)) && bounded 30 docker image inspect "$1" > /dev/null 2>&1; then return 0; fi
  images="$(bounded 30 docker info --format '{{.DockerRootDir}}' < /dev/null)" || die 'the Docker daemon does not answer'
  free="$(df -Pk "$images" | awk 'NR == 2 { print $4 }')"
  ((free >= 3145728)) || die "the disk of Docker's images has less than 3 GiB free; remove old Dayflow images (README.md, releases)"
}

require_image() {
  [[ "$1" =~ ^[a-z0-9.:/_-]+@sha256:[0-9a-f]{64}$ && "${1%@*}" == "$DAYFLOW_BACKEND_REPOSITORY" ]] \
    || die 'the image must be DAYFLOW_BACKEND_REPOSITORY@sha256:<digest>'
  [[ "$2" =~ ^[0-9a-f]{40}$ ]] || die 'the revision must be a full commit ID'
  if ! bounded 30 docker image inspect "$1" > /dev/null 2>&1; then
    require_image_space
    local registry="${1%%/*}"
    if [[ "$registry" == *.dkr.ecr.*.amazonaws.com ]]; then
      bounded 60 aws ecr get-login-password --region "$DAYFLOW_REGION" < /dev/null \
        | bounded 60 docker login --username AWS --password-stdin "$registry" > /dev/null || die 'the registry login failed'
    fi
    bounded 900 docker pull --quiet "$1" > /dev/null < /dev/null || die 'the image could not be pulled'
  fi
  local labels
  labels="$(bounded 30 docker image inspect --format '{{index .Config.Labels "org.opencontainers.image.revision"}} {{index .Config.Labels "io.dayflow.bundle"}}' "$1")"
  [[ "${labels% *}" == "$2" ]] || die 'the image was not built from this revision'
  [[ "${labels##* }" == "$(< "$BUNDLE_DIR/VERSION")" ]] || die 'the image needs another version of this bundle (VERSION)'
}
