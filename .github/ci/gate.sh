#!/usr/bin/env bash
# Required-check gate for the path-aware CI workflows (docs/MONOREPO.md section 7, P-88).
#
# Usage: NEEDS_JSON='${{ toJSON(needs) }}' gate.sh --conditional <id,id,...>
#
# The gate job needs every other job of its workflow and runs with if: always(). This script
# passes only when:
#   - NEEDS_JSON parses under a strict grammar (an object of "<id>":{"result":...,"outputs":{...}}
#     entries, keys in either order, output values limited to [A-Za-z0-9_.-]*);
#   - the job IDs are exactly "changes" plus the --conditional list (no unclassified or missing job);
#   - changes succeeded and its output "selected" is exactly "true" or "false";
#   - with selected=true every conditional job succeeded;
#   - with selected=false every conditional job was skipped.
# Anything else fails the gate (exit 1). Bad arguments exit 2. Bash only: no jq, Node or Python.
set -euo pipefail

fail() {
  echo "::error::Gate failed: $*"
  exit 1
}

usage() {
  echo 'usage: gate.sh --conditional <id,id,...>  (reads NEEDS_JSON)' >&2
  exit 2
}

id_re='^[A-Za-z0-9_-]+$'

[[ $# -eq 2 && "$1" == --conditional && "$2" =~ ^[A-Za-z0-9_-]+(,[A-Za-z0-9_-]+)*$ ]] || usage
IFS=, read -r -a conditional <<< "$2"
[[ ${#conditional[@]} -gt 0 ]] || usage
declare -A is_conditional=()
for id in "${conditional[@]}"; do
  [[ "$id" =~ $id_re && "$id" != changes ]] || usage
  [[ -z "${is_conditional[$id]+x}" ]] || usage
  is_conditional[$id]=1
done

raw="${NEEDS_JSON-}"
echo 'NEEDS_JSON as received:'
printf '%s\n' "$raw"

[[ -n "$raw" ]] || fail 'NEEDS_JSON is empty'
[[ "$raw" != *\\* ]] || fail 'NEEDS_JSON contains an escape sequence'

# Remove whitespace outside strings. Whitespace inside a string is kept, so the grammar rejects it.
compact=''
in_string=false
for ((i = 0; i < ${#raw}; i++)); do
  c="${raw:i:1}"
  if [[ "$c" == '"' ]]; then
    if [[ "$in_string" == true ]]; then in_string=false; else in_string=true; fi
    compact+="$c"
  elif [[ "$in_string" == false && "$c" == [[:space:]] ]]; then
    continue
  else
    compact+="$c"
  fi
done
[[ "$in_string" == false ]] || fail 'NEEDS_JSON has an unterminated string'

key='[A-Za-z0-9_-]+'
value='[A-Za-z0-9_.-]*'
result_re='(success|failure|cancelled|skipped)'
outputs_re="([{](\"$key\":\"$value\"(,\"$key\":\"$value\")*)?[}])"
# Groups: 1 id, 2 result, 3 outputs.
entry_result_first="^\"($key)\":[{]\"result\":\"$result_re\",\"outputs\":$outputs_re[}]"
# Groups: 1 id, 2 outputs, 5 result.
entry_outputs_first="^\"($key)\":[{]\"outputs\":$outputs_re,\"result\":\"$result_re\"[}]"

[[ "$compact" == '{'*'}' ]] || fail 'NEEDS_JSON is not a JSON object'
body="${compact:1:${#compact}-2}"
[[ -n "$body" ]] || fail 'NEEDS_JSON lists no jobs'

declare -A results=()
declare -A outputs=()
while true; do
  if [[ "$body" =~ $entry_result_first ]]; then
    id="${BASH_REMATCH[1]}"
    job_result="${BASH_REMATCH[2]}"
    job_outputs="${BASH_REMATCH[3]}"
  elif [[ "$body" =~ $entry_outputs_first ]]; then
    id="${BASH_REMATCH[1]}"
    job_outputs="${BASH_REMATCH[2]}"
    job_result="${BASH_REMATCH[5]}"
  else
    fail "NEEDS_JSON does not match the expected grammar near: ${body:0:80}"
  fi
  body="${body:${#BASH_REMATCH[0]}}"
  [[ -z "${results[$id]+x}" ]] || fail "job '$id' appears twice"
  results[$id]="$job_result"
  outputs[$id]="$job_outputs"
  if [[ -z "$body" ]]; then
    break
  fi
  [[ "$body" == ,?* ]] || fail "NEEDS_JSON does not match the expected grammar near: ${body:0:80}"
  body="${body:1}"
done

# The job IDs must be exactly changes plus the conditional list.
for id in "${!results[@]}"; do
  if [[ "$id" != changes && -z "${is_conditional[$id]+x}" ]]; then
    fail "job '$id' is not classified (expected changes plus: ${conditional[*]})"
  fi
done
[[ -n "${results[changes]+x}" ]] || fail "job 'changes' is missing from needs"
for id in "${conditional[@]}"; do
  [[ -n "${results[$id]+x}" ]] || fail "job '$id' is missing from needs"
done

echo "changes: ${results[changes]}"
[[ "${results[changes]}" == success ]] || fail "change detection did not succeed (result: ${results[changes]})"

# Read changes.outputs.selected; it must appear exactly once.
selected=''
count=0
pairs="${outputs[changes]#\{}"
pairs="${pairs%\}}"
if [[ -n "$pairs" ]]; then
  IFS=, read -r -a kv <<< "$pairs"
  for pair in "${kv[@]}"; do
    if [[ "$pair" == '"selected":"'*'"' ]]; then
      count=$((count + 1))
      selected="${pair#'"selected":"'}"
      selected="${selected%'"'}"
    fi
  done
fi
[[ "$count" -eq 1 ]] || fail "changes.outputs.selected must appear exactly once (found $count)"
[[ "$selected" == true || "$selected" == false ]] || fail "changes.outputs.selected is '$selected', not true or false"
echo "selected: $selected"

if [[ "$selected" == true ]]; then expected=success; else expected=skipped; fi
failed=0
for id in "${conditional[@]}"; do
  if [[ "${results[$id]}" == "$expected" ]]; then
    echo "$id: ${results[$id]} (expected $expected)"
  else
    echo "::error::$id: ${results[$id]} (expected $expected)"
    failed=1
  fi
done
[[ "$failed" -eq 0 ]] || fail "a required job did not end as expected for selected=$selected"
echo 'Gate passed.'
