#!/usr/bin/env bash
# Starts and stops the recorded release (dayflow-staging.service).
#
# Usage: stack.sh start          Renders the configuration, then starts the stack. After a restore
#                                that is not opened yet it starts only PostgreSQL.
#        stack.sh stop           Stops the containers. Nothing is removed.
#        stack.sh apply-config   Applies changed parameters or host settings.
#        stack.sh open           Opens the stack after a promoted restore (RECOVERY.md).
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
load_settings
[[ -n "$DAYFLOW_BACKEND_IMAGE" && -n "$DAYFLOW_PG_DIR" ]] || die 'no release is recorded; use bin/deploy.sh'
take_lock
closed="$DAYFLOW_STATE_DIR/closed"

start() {
  [[ -s "$DAYFLOW_PG_DIR/18/docker/PG_VERSION" ]] || die "$DAYFLOW_PG_DIR holds no PostgreSQL 18 database"
  bash "$BUNDLE_DIR/bin/render-config.sh"
  compose up -d --wait --wait-timeout 280 "$@" postgres < /dev/null || die 'PostgreSQL did not start'
  set_role_password
  if [[ -e "$closed" ]]; then note 'closed after a restore: only PostgreSQL runs (RECOVERY.md)'; return 0; fi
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
    rm -f "$closed"
    start
    bounded 60 systemctl start "${BACKUP_TIMERS[@]}"
    note 'open; the account purge stays off until bin/purge.sh --confirm-pending'
    ;;
  *) die 'usage: stack.sh start | stop | apply-config | open' ;;
esac
