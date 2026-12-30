#!/usr/bin/env bash
# Deploys one immutable backend image. The old version keeps serving until the new image, the
# configuration, the backups and the migrations are all checked; if the new version does not become
# ready, the old one returns. A migration is never reversed and no data is deleted.
#
# Usage: deploy.sh <repository@sha256:digest> <40-hex revision> [--first-install | --maintenance]
#   --first-install  Creates the database directory and the backup repository. Only on a host that
#                    has no recorded release.
#   --maintenance    Allows a migration that the old version cannot run with (schema-compat.txt):
#                    the backend stops first, and the old version does not return after a failure,
#                    also not after a reboot. The next deployment that becomes ready ends this state.
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
usage='usage: deploy.sh <repository@sha256:digest> <revision> [--first-install | --maintenance]'
(($# == 2 || $# == 3)) || die "$usage"
image="$1" revision="$2" mode="${3:-normal}"
case "$mode" in normal | --first-install | --maintenance) ;; *) die "$usage" ;; esac

load_settings
take_lock
[[ ! -e "$DAYFLOW_STATE_DIR/closed" ]] || die 'the stack is closed after a restore (RECOVERY.md); open it first'
old_image="$DAYFLOW_BACKEND_IMAGE" old_revision="$DAYFLOW_BACKEND_REVISION"
if [[ "$mode" == --first-install ]]; then
  [[ -z "$old_image" ]] || die 'this host already has a release'
else
  [[ -n "$old_image" ]] || die 'this host has no release yet (use --first-install)'
fi

failed() {
  alert "deploy ${revision:0:12}"
  die "$1"
}

require_image "$image" "$revision"
bash "$BUNDLE_DIR/bin/render-config.sh"
backend_run "$image" --env-file "$DAYFLOW_RUNTIME_DIR/backend.env" -- node -e \
  "import('./dist/config/config.js').then(({ loadConfig }) => { loadConfig(process.env); }).catch((error) => { console.error(error.name === 'ConfigError' ? error.message : 'The configuration check failed.'); process.exit(1); })" \
  || die 'the new image refuses the configuration; nothing was changed'

if [[ "$mode" == --first-install ]]; then
  bash "$BUNDLE_DIR/bin/preflight.sh" --first-install
  # Recorded at once, so an interrupted first installation continues with the same directory. A
  # database without a record is one that this host lost track of: never start or shadow it.
  if [[ -z "$DAYFLOW_PG_DIR" ]]; then
    existing="$(compgen -G "$DAYFLOW_DATA_DIR/pg-*/18/docker/PG_VERSION" || true)"
    [[ -z "$existing" ]] || die "$DAYFLOW_DATA_DIR holds a database already, but no release is recorded (RECOVERY.md, the host is lost)"
    DAYFLOW_PG_DIR="$DAYFLOW_DATA_DIR/pg-initial"
  fi
  install -d -m 0700 -o "$PG_UID" -g "$PG_UID" "$DAYFLOW_PG_DIR"
  write_release
  export DAYFLOW_BACKEND_IMAGE="$image"
  compose up -d --wait --wait-timeout 240 postgres < /dev/null || failed 'PostgreSQL did not start'
  bash "$BUNDLE_DIR/bin/backup.sh" init || failed 'the backup repository could not be created'
  require_finished_migrations
else
  require_applied_password
  require_finished_migrations
  bash "$BUNDLE_DIR/bin/preflight.sh"
  bash "$BUNDLE_DIR/bin/check.sh" --gate || die 'recovery is not assured; nothing was changed'
  # The moment to return to if this release damages data. restore.sh takes the time; the name puts it
  # into PostgreSQL's log too. It is usable once its WAL is archived.
  now="$(date -u +%s)"
  point="deploy-${revision:0:12}-$(date -u -d "@$now" +%Y%m%dT%H%M%SZ)"
  sql <<< "SELECT pg_create_restore_point('$point');" > /dev/null
  archive_now
  note "restore point $point: restore.sh <label> --time '$(date -u -d "@$now" '+%Y-%m-%d %H:%M:%S+00')'"
  compare_schema "$image"
  [[ "$breaking_unknown" == false ]] || die 'that version cannot work with the current schema; deploy a newer one or restore (RECOVERY.md)'
  if [[ "$breaking_added" == true ]]; then
    # In an open maintenance nothing runs that the migration could break, so a release from GitHub may end it.
    [[ "$mode" == --maintenance || -n "$DAYFLOW_MAINTENANCE" ]] || die 'the running version cannot work with this schema; see the maintenance procedure in README.md'
    # Recorded before anything changes, so nothing starts the old version from here on.
    DAYFLOW_MAINTENANCE="$revision"
    write_release
  fi
  if [[ -n "$DAYFLOW_MAINTENANCE" ]]; then
    note 'maintenance: no backend runs until the new version is ready'
    remove_backend || failed 'the backend could not be stopped; nothing was migrated'
  fi
fi
# Whether the old version may serve again after a failure.
returns=true
if [[ "$mode" == --first-install || -n "$DAYFLOW_MAINTENANCE" ]]; then returns=false; fi

# Prisma's output names the server and the migrations only; the job log keeps it on the host.
DAYFLOW_BACKEND_IMAGE="$image" COMPOSE_LIMIT=900 compose run --rm -T migrate < /dev/null \
  || failed "the migration failed; $([[ "$returns" == true ]] && echo 'the old version is still serving' || echo 'the backend is stopped'); next: migration.sh '$image' (RECOVERY.md, a migration did not finish)"

if ! start_backend "$image"; then
  note 'the new version did not become ready'
  if [[ "$returns" == false ]]; then
    remove_backend || true
    failed 'the backend is stopped; fix forward or restore (RECOVERY.md)'
  fi
  start_backend "$old_image" || failed 'the old version did not become ready either'
  failed 'the deployment failed; the old version is serving again'
fi

DAYFLOW_BACKEND_IMAGE="$image" DAYFLOW_BACKEND_REVISION="$revision"
if [[ "$old_image" != "$image" ]]; then DAYFLOW_PREVIOUS_IMAGE="$old_image" DAYFLOW_PREVIOUS_REVISION="$old_revision"; fi
DAYFLOW_INSTALLED_AT="${DAYFLOW_INSTALLED_AT:-$(date -u +%s)}"
DAYFLOW_MAINTENANCE=''
write_release
note "revision $revision is serving"
if [[ "$mode" == --first-install ]]; then
  bash "$BUNDLE_DIR/bin/backup.sh" full || failed 'the first backup failed; the backend is serving without a backup'
fi
