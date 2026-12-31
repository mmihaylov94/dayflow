#!/usr/bin/env bash
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
load_settings
take_lock
[[ -n "$DAYFLOW_BACKEND_IMAGE" ]] || die 'no release recorded'
case "${1:-}" in
  stop|close)
    if [[ "$1" == close ]]; then date -u | persist closed; date -u | persist purge-hold; fi
    # A reboot may already have cleared the env files. Target this project only.
    ids="$(bounded 30 docker ps -aq --filter label=com.docker.compose.project=dayflow-shared --filter label=com.docker.compose.service=backend)"
    while read -r id; do
      [[ -n "$id" ]] || continue
      bounded 100 docker stop -t 75 "$id"
      bounded 30 docker rm "$id"
    done <<< "$ids"
    ;;
  start|apply-config|open)
    [[ -z "$DAYFLOW_MAINTENANCE" ]] || die 'unfinished maintenance'
    [[ ! -e "$DAYFLOW_STATE_DIR/closed" || "$1" == open ]] || die 'closed for recovery'
    require_image "$DAYFLOW_BACKEND_IMAGE" "$DAYFLOW_BACKEND_REVISION"
    bash "$BUNDLE_DIR/bin/preflight.sh" "$DAYFLOW_BACKEND_IMAGE"
    bash "$BUNDLE_DIR/bin/render-config.sh"
    require_finished_migrations
    compare_schema "$DAYFLOW_BACKEND_IMAGE"
    [[ "$breaking_added$breaking_unknown" == falsefalse ]] || die 'incompatible database'
    start_backend "$DAYFLOW_BACKEND_IMAGE"
    if [[ "$1" == open ]]; then rm -f "$DAYFLOW_STATE_DIR/closed"; fi
    ;;
  *) die 'usage: stack.sh start|stop|apply-config|close|open' ;;
esac
