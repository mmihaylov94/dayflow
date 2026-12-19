#!/usr/bin/env bash
# Reject edits even when an author also updates the checksum file.
set -euo pipefail
base=$(git merge-base "${1:?base commit required}" "${2:?source commit required}")
dir=apps/backend/prisma/migrations
git diff --exit-code --no-renames --name-status --diff-filter=a "$base" "$2" -- "$dir" ":(exclude)$dir/checksums.txt" || {
  echo 'Applied migrations are immutable. Append a migration instead.' >&2
  exit 1
}
