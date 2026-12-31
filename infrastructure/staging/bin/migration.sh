#!/usr/bin/env bash
# The way out after a migration that failed or was interrupted (RECOVERY.md, a migration did not
# finish). It decides nothing: the operator looks first, then says what happened. It never changes the
# schema, only Prisma's record of the migration.
#
# Usage: migration.sh <repository@sha256:digest>
#            Shows the unfinished migration, and what the database lacks of the schema of that image.
#        migration.sh <repository@sha256:digest> --rolled-back <migration>   It was never applied.
#        migration.sh <repository@sha256:digest> --applied <migration>       It was applied completely.
# The image is the one of the release that failed: it holds the migration.
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
usage='usage: migration.sh <repository@sha256:digest> [--rolled-back <migration> | --applied <migration>]'
(($# == 1 || $# == 3)) || die "$usage"
image="$1" answer="${2:-}" migration="${3:-}"
case "$answer" in '' | --rolled-back | --applied) ;; *) die "$usage" ;; esac
load_settings
take_lock
[[ "$image" =~ @sha256:[0-9a-f]{64}$ && "${image%@*}" == "$DAYFLOW_BACKEND_REPOSITORY" ]] || die "$usage"
bounded 30 docker image inspect "$image" > /dev/null 2>&1 || die 'that image is not on this host'
open="$(unfinished_migration)" || die 'the migrations could not be read; PostgreSQL must run'
[[ -n "$open" ]] || die 'every migration is finished; there is nothing to answer'

prisma_migrate() {
  DAYFLOW_BACKEND_IMAGE="$image" compose run --rm -T migrate node node_modules/prisma/build/index.js migrate "$@" < /dev/null
}

if [[ -z "$answer" ]]; then
  note "unfinished: $open. Its SQL:"
  backend_run "$image" -- cat "prisma/migrations/$open/migration.sql" || die 'that image does not hold this migration; use the image of the release that failed'
  note 'what the database lacks (+), has in addition (-) or has differently (*), compared with that image:'
  prisma_migrate diff --from-config-datasource --to-schema prisma/schema.prisma || die 'the schemas could not be compared'
  note 'nothing was changed; RECOVERY.md says how to read this'
  exit 0
fi
[[ "$migration" == "$open" ]] || die "the unfinished migration is $open"
prisma_migrate resolve "$answer" "$migration" || die 'Prisma did not accept the answer'
note "$migration is recorded as ${answer#--}; now deploy (RECOVERY.md, a migration did not finish)"
