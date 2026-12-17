#!/usr/bin/env bash
# Mobile application boundary guard (docs/MONOREPO.md sections 3 and 7, AC-MR3).
#
# Usage: mobile-boundary.sh [repository-root]   (default: the current directory)
#
# A mobile-only pull request does not run Backend checks, so the Android build runs this guard:
# tracked code and build files under apps/mobile (*.kt, *.kts, *.gradle, *.toml, *.properties,
# *.xml, *.json) must never reference another application apps/<x>. A line is a violation when
#   - it contains the path segment apps/<x> with <x> other than "mobile" (comments included), or
#   - a path token (text between whitespace, quotes and code delimiters, so "${rootDir}/src/.."
#     yields "/src/..") that contains "../" or ends in ".." resolves to apps itself or into
#     apps/<x> with <x> other than "mobile" in any of three readings (the same rule as
#     tools/boundaries/check.ts; a leading / is read as relative):
#       (a) the whole token, against the file's directory ("../backend", "../", "..", and
#           "/src/../../backend" from "${rootDir}/src/../../backend" in apps/mobile/*);
#       (b) from its first . or .. segment, against the file's directory, so a variable prefix
#           is skipped ("$rootDir/../backend" and "$rootDir/.." in apps/mobile/settings.gradle.kts);
#       (c) from its first apps/ segment, against the repository root ("apps/mobile/../backend",
#           "$rootDir/apps/mobile/../backend").
# A token that resolves inside apps/mobile stays clean ("apps/mobile/../mobile/x"), and
# packages/** (for example packages/contracts) stays allowed. Kotlin ranges such as 0..n are not
# path segments.
#
# Limits: a variable prefix followed by extra plain segments before the ../ segments (such as
# "$rootDir/x/y/../../../backend") is not resolved; neither are paths built by concatenation or
# Windows backslash paths. Matching is conservative, so a harmless string such as "apps/backend" in
# a comment is also reported.
#
# Exit 0: clean. Exit 1: violations found. Exit 2: not run at a repository root, git failed, or no
# tracked files were scanned (the guard never passes on an empty scan).
set -euo pipefail
export LC_ALL=C

error() {
  echo "::error::mobile-boundary: $*"
  exit 2
}

cd "${1:-.}" || error "cannot enter ${1:-.}"
prefix="$(git rev-parse --show-prefix)" || error 'not inside a git work tree'
[[ -z "$prefix" ]] || error "run this at the repository root (current prefix: $prefix)"

pathspecs=('apps/mobile/*.kt' 'apps/mobile/*.kts' 'apps/mobile/*.gradle' 'apps/mobile/*.toml'
  'apps/mobile/*.properties' 'apps/mobile/*.xml' 'apps/mobile/*.json')

tmp="$(mktemp -d)" || error 'mktemp failed'
trap 'rm -rf "$tmp"' EXIT

git ls-files -z -- "${pathspecs[@]}" > "$tmp/files" || error 'git ls-files failed'
scanned="$(tr -cd '\0' < "$tmp/files" | wc -c | tr -d '[:space:]')"
[[ "$scanned" =~ ^[0-9]+$ ]] || error 'could not count the scanned files'
((scanned > 0)) || error 'no tracked files under apps/mobile matched; refusing to pass an empty scan'

# Token characters: anything except whitespace, quotes and common code delimiters (ntok).
tok="[^][:space:]\"'\`(){},;<>=[]"
ntok="[][:space:]\"'\`(){},;<>=[]"
seg="[^]/[:space:]\"'\`(){},;<>=[]"
literal_re="(^|[^A-Za-z0-9_.-])apps/${seg}+"
relative_re="${tok}*\\.\\./${tok}*"
# A token that ends in "..": the match includes the following delimiter, which is stripped later.
trailing_re="${tok}*\\.\\.(${ntok}|\$)"
combined_re="(${literal_re})|(${relative_re})|(${trailing_re})"

status=0
git grep -l -z -I -E "$combined_re" -- "${pathspecs[@]}" > "$tmp/candidates" || status=$?
if ((status > 1)); then
  error "git grep failed (exit $status)"
fi

# Prints apps/<x> when <token>, resolved from <dir>, lands in an application other than mobile.
resolve_other_app() {
  local dir="$1" token="$2" part
  local -a base=() rel=() stack=()
  # A leading / is read as relative, like every other token ("${rootDir}/src/../../backend").
  IFS=/ read -r -a base <<< "$dir"
  IFS=/ read -r -a rel <<< "$token"
  for part in "${base[@]}" "${rel[@]}"; do
    case "$part" in
      '' | .) ;;
      ..)
        ((${#stack[@]} > 0)) || return 1 # escapes the repository root: not an application
        unset 'stack[-1]'
        ;;
      *) stack+=("$part") ;;
    esac
  done
  if ((${#stack[@]} == 1)) && [[ "${stack[0]}" == apps ]]; then
    printf '%s\n' apps # the apps folder itself
    return 0
  fi
  if ((${#stack[@]} >= 2)) && [[ "${stack[0]}" == apps && "${stack[1]}" != mobile ]]; then
    printf '%s\n' "apps/${stack[1]}"
    return 0
  fi
  return 1
}

# Prints "to apps" or "into apps/<x>" for a resolve_other_app target.
describe() {
  if [[ "$1" == apps ]]; then echo 'to apps'; else echo "into $1"; fi
}

# check_token <file> <dir> <line> <token>: reports the token when any of the three readings
# (a), (b) or (c) lands on apps itself or in an application other than mobile.
check_token() {
  local file="$1" dir="$2" line="$3" match="$4" target i dot_token='' root_token=''
  local -a parts=()
  # (a) The whole token, against the file's directory.
  if target="$(resolve_other_app "$dir" "$match")"; then
    report "$file:$line: '$match' resolves $(describe "$target")"
    return 0
  fi
  # (b) From its first . or .. segment, against the file's directory, so a variable prefix
  #     ("$rootDir/../backend", "${projectDir}/../backend") does not hide the escape.
  IFS=/ read -r -a parts <<< "$match"
  for ((i = 0; i < ${#parts[@]}; i++)); do
    if [[ "${parts[i]}" == . || "${parts[i]}" == .. ]]; then
      if ((i > 0)); then
        dot_token="$(IFS=/; echo "${parts[*]:i}")"
      fi
      break
    fi
  done
  if [[ -n "$dot_token" ]] && target="$(resolve_other_app "$dir" "$dot_token")"; then
    report "$file:$line: '$match' resolves from '$dot_token' $(describe "$target")"
    return 0
  fi
  # (c) From its first apps/ segment, against the repository root ("apps/mobile/../backend",
  #     "$rootDir/apps/mobile/../backend").
  if [[ "$match" == apps/* ]]; then
    root_token="$match"
  elif [[ "$match" == */apps/* ]]; then
    root_token="apps/${match#*/apps/}"
  fi
  if [[ -n "$root_token" ]] && target="$(resolve_other_app '' "$root_token")"; then
    report "$file:$line: '$match' resolves from the repository root $(describe "$target")"
  fi
  return 0
}

violations=0
report() {
  echo "::error::mobile-boundary: $1"
  violations=$((violations + 1))
}

# Writes "<line>:<match>" lines for <regex> in <file> to $tmp/hits; a grep error stops the guard.
find_hits() {
  local rc=0
  grep -n -o -E "$1" -- "$2" > "$tmp/hits" || rc=$?
  ((rc <= 1)) || error "grep failed on $2 (exit $rc)"
}

while IFS= read -r -d '' file || [[ -n "$file" ]]; do
  [[ -n "$file" ]] || continue
  dir="${file%/*}"
  # Literal apps/<x> segments. Trailing sentence punctuation ("in apps/mobile.") is not part of <x>.
  find_hits "$literal_re" "$file"
  while IFS= read -r hit; do
    [[ -n "$hit" ]] || continue
    line="${hit%%:*}"
    match="${hit#*:}"
    name="${match#*apps/}"
    while [[ "$name" == *[.:!?] ]]; do name="${name%?}"; done
    if [[ "$name" != mobile ]]; then
      report "$file:$line: references apps/$name"
    fi
  done < "$tmp/hits"
  # Tokens containing ../ that resolve to apps or into another application.
  find_hits "$relative_re" "$file"
  while IFS= read -r hit; do
    [[ -n "$hit" ]] || continue
    check_token "$file" "$dir" "${hit%%:*}" "${hit#*:}"
  done < "$tmp/hits"
  # Tokens ending in ".." ("$rootDir/..", ".."). Kotlin ranges such as 0..n and text such as
  # "Loading..." are not path segments and are skipped.
  find_hits "$trailing_re" "$file"
  while IFS= read -r hit; do
    [[ -n "$hit" ]] || continue
    match="${hit#*:}"
    if [[ "$match" != *.. ]]; then
      match="${match%?}" # the delimiter that ended the token
    fi
    if [[ "$match" == .. || "$match" == */.. ]]; then
      check_token "$file" "$dir" "${hit%%:*}" "$match"
    fi
  done < "$tmp/hits"
done < "$tmp/candidates"

echo "mobile-boundary: scanned $scanned tracked files under apps/mobile; $violations violation(s)."
if ((violations > 0)); then
  exit 1
fi
