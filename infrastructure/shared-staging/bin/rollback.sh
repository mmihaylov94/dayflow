#!/usr/bin/env bash
# Returns to an earlier backend image. The schema and the data stay as they are, so it refuses an
# image that cannot work with a migration applied since (schema-compat.txt).
#
# Usage: rollback.sh                                          the previous recorded release
#        rollback.sh <repository@sha256:digest> <revision>    another one
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
(($# == 0 || $# == 2)) || die 'usage: rollback.sh [<repository@sha256:digest> <revision>]'
load_settings
take_lock
[[ ! -e "$DAYFLOW_STATE_DIR/closed" ]] || die 'the stack is closed after a restore (RECOVERY.md); open it first'
[[ -z "$DAYFLOW_MAINTENANCE" ]] || die 'a maintenance did not finish; deploy a version that works with the new schema (deploy.sh), or restore (RECOVERY.md)'
image="${1:-$DAYFLOW_PREVIOUS_IMAGE}" revision="${2:-$DAYFLOW_PREVIOUS_REVISION}"
[[ -n "$DAYFLOW_BACKEND_IMAGE" && -n "$image" ]] || die 'no earlier release is recorded'
[[ "$image" != "$DAYFLOW_BACKEND_IMAGE" ]] || die 'this release is already serving'
current="$DAYFLOW_BACKEND_IMAGE" current_revision="$DAYFLOW_BACKEND_REVISION"

require_image "$image" "$revision"
bash "$BUNDLE_DIR/bin/preflight.sh" "$image"
bash "$BUNDLE_DIR/bin/render-config.sh"
require_finished_migrations

compare_schema "$image"
[[ "$breaking_added$breaking_unknown" == falsefalse ]] || die 'that version cannot work with the current schema; fix forward or restore (RECOVERY.md)'
if ! start_backend "$image"; then
  start_backend "$current" || { alert rollback; die 'neither version became ready'; }
  alert rollback
  die 'the earlier version did not become ready; the current one is serving again'
fi
DAYFLOW_BACKEND_IMAGE="$image" DAYFLOW_BACKEND_REVISION="$revision"
DAYFLOW_PREVIOUS_IMAGE="$current" DAYFLOW_PREVIOUS_REVISION="$current_revision"
write_release
note "revision $revision is serving"
