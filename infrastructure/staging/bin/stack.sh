#!/usr/bin/env bash
# Starts and stops the recorded release (dayflow-staging.service).
#
# Usage: stack.sh start          Renders the configuration, then starts the stack. Only PostgreSQL
#                                starts after a restore that is not opened yet, and after a
#                                maintenance that did not finish.
#        stack.sh stop           Stops the containers. Nothing is removed.
#        stack.sh apply-config   Applies changed parameters or host settings.
#        stack.sh open           Opens the stack after a promoted restore (RECOVERY.md). Safe to repeat.
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
load_settings
[[ -n "$DAYFLOW_BACKEND_IMAGE" && -n "$DAYFLOW_PG_DIR" ]] || die 'no release is recorded; use bin/deploy.sh'
take_lock
closed="$DAYFLOW_STATE_DIR/closed" opening=false

start() {
  [[ -s "$DAYFLOW_PG_DIR/18/docker/PG_VERSION" ]] || die "$DAYFLOW_PG_DIR holds no PostgreSQL 18 database"
  bash "$BUNDLE_DIR/bin/render-config.sh"
  require_image_space "$DAYFLOW_POSTGRES_IMAGE"
  compose up -d --wait --wait-timeout 280 "$@" postgres < /dev/null || die 'PostgreSQL did not start'
  set_role_password
  if [[ -e "$closed" && "$opening" == false ]]; then
    remove_backend
    note 'closed after a restore: only PostgreSQL runs (RECOVERY.md)'
    return 0
  fi
  if [[ -n "$DAYFLOW_MAINTENANCE" ]]; then
    remove_backend
    note "the maintenance for revision $DAYFLOW_MAINTENANCE did not finish: only PostgreSQL runs (README.md, maintenance procedure)"
    return 0
  fi
  compose up -d --no-deps --wait --wait-timeout 180 "$@" backend < /dev/null || die 'the backend did not become ready'
  note "revision $DAYFLOW_BACKEND_REVISION is serving"
}

# The mounted password file is the truth, also after a rotation.
set_role_password() { compose exec -T postgres dayflow-app-role < /dev/null || die 'the database role could not be updated'; }

case "${1:-}" in
  start) start ;;
  stop) compose stop < /dev/null ;;
  # The configuration files are mounted one by one, so changed ones need new containers.
  apply-config) start --force-recreate ;;
  open)
    [[ -e "$closed" ]] || die 'the stack is not closed'
    [[ "$(< "$closed")" == ready ]] || die 'the promotion did not finish; run bin/promote-restore.sh again'
    opening=true
    start
    bounded 60 systemctl start "${BACKUP_TIMERS[@]}"
    rm -f "$closed"
    # The timers skipped their backups while the stack was closed, also the one they just caught up on.
    bash "$BUNDLE_DIR/bin/backup.sh" diff || die 'the stack is open and serving, but this backup failed; run bin/backup.sh diff'
    note 'open; the account purge stays off until bin/purge.sh --confirm-pending'
    ;;
  *) die 'usage: stack.sh start | stop | apply-config | open' ;;
esac
