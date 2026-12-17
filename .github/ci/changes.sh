#!/usr/bin/env bash
# Path classifier for the path-aware CI workflows (docs/MONOREPO.md section 7, P-88).
#
# Usage: changes.sh <android|backend> <paths-file>
#   <paths-file> holds the changed repository paths, NUL-separated (git diff --name-only -z).
#   Prints exactly "true" when any path is in the map, otherwise "false".
#   Bad arguments or an unreadable paths file exit 2.
#
# This script only classifies paths. Event handling, the git diff, the empty-diff rule and the
# rule that any change under .github/ selects every job live in the inline "dayflow-ci-guard"
# block of each workflow, so an edit to this file can never narrow the run of the PR that edits it.
#
# Prefixes match whole path segments; root files match exactly. The maps are the approved
# P-88 maps plus the recorded widening-only clarifications (.github/ci/ and the root .gitignore in
# both maps; tools/, .node-version, .npmrc, .pnpmfile.cjs and .pnpmfile.mjs in the Backend map).
# The root .gitignore decides which files are tracked: the Room schema check and the workspace.
set -euo pipefail

usage() {
  echo 'usage: changes.sh <android|backend> <paths-file>' >&2
  exit 2
}

[[ $# -eq 2 ]] || usage
map="$1"
paths_file="$2"

case "$map" in
  android)
    prefixes=(apps/mobile/ packages/contracts/ .github/ci/)
    exact=(.github/workflows/android-ci.yml .gitattributes .gitignore)
    ;;
  backend)
    prefixes=(apps/backend/ packages/ infrastructure/ tools/ .github/ci/)
    exact=(.github/workflows/backend-ci.yml package.json pnpm-workspace.yaml pnpm-lock.yaml
      .node-version .npmrc .pnpmfile.cjs .pnpmfile.mjs .gitignore)
    ;;
  *) usage ;;
esac

if [[ ! -f "$paths_file" || ! -r "$paths_file" ]]; then
  echo "changes.sh: cannot read the paths file: $paths_file" >&2
  exit 2
fi

result=false
while IFS= read -r -d '' path || [[ -n "$path" ]]; do
  if [[ -z "$path" ]]; then
    continue
  fi
  for name in "${exact[@]}"; do
    if [[ "$path" == "$name" ]]; then
      result=true
    fi
  done
  for prefix in "${prefixes[@]}"; do
    # "apps/mobile/" matches "apps/mobile/x" (and the bare "apps/mobile"), never "apps/mobilex".
    if [[ "$path" == "$prefix"* || "$path" == "${prefix%/}" ]]; then
      result=true
    fi
  done
done < "$paths_file"

printf '%s\n' "$result"
