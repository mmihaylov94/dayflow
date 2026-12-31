#!/usr/bin/env bash
# Tests for the path-aware CI scripts (docs/CI.md, docs/MONOREPO.md section 7).
#
# Usage: bash .github/ci/tests/run.sh [--quick]
#   --quick  No git: classifier map tables, the gate matrix, bash -n on every .github/ci script
#            and structural checks of the workflow files. Runs in the "changes" and gate jobs.
#   (none)   Everything in --quick, plus the inline dayflow-ci-guard block extracted from each
#            workflow and run in temporary git repositories (with stub classifiers for the M1
#            rule), the shared mobile-* boundary cases run against mobile-boundary.sh, and
#            staging-release.sh with fake commands.
#
# Everything is created under one mktemp -d directory and removed on exit; nothing is written to
# the repository. Test repositories use an isolated git configuration. Tags S1-S8 name the change-
# selection scenarios of the V3-02 plan; every result here is simulated (fixtures), not observed
# on GitHub. Exit 0 only when every case passes.
set -euo pipefail
export LC_ALL=C

usage() {
  echo 'usage: run.sh [--quick]' >&2
  exit 2
}

quick=false
case "$#:${1-}" in
  0:) ;;
  1:--quick) quick=true ;;
  *) usage ;;
esac

tests_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ci_dir="$(cd "$tests_dir/.." && pwd)"
repo_root="$(cd "$ci_dir/../.." && pwd)"
android_wf="$repo_root/.github/workflows/android-ci.yml"
backend_wf="$repo_root/.github/workflows/backend-ci.yml"
deploy_wf="$repo_root/.github/workflows/deploy-staging.yml"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

passed=0
failed=0
declare -A tally=()

record_pass() {
  passed=$((passed + 1))
  local tag="${1%% *}"
  if [[ "$tag" =~ ^S[0-9]$ ]]; then
    tally[$tag]=$((${tally[$tag]:-0} + 1))
  fi
}

record_fail() {
  failed=$((failed + 1))
  echo "FAIL: $1"
}

# check <name> <expected> <actual>
check() {
  if [[ "$3" == "$2" ]]; then
    record_pass "$1"
  else
    record_fail "$1: expected '$2', got '$3'"
  fi
}

# check_true <name> <command...>: passes when the command succeeds.
check_true() {
  local name="$1"
  shift
  if "$@"; then record_pass "$name"; else record_fail "$name"; fi
}

section() {
  echo "== $1"
}

# ---------------------------------------------------------------------------------------------
section 'classifier map tables (changes.sh)'

classify() {
  local map="$1"
  shift
  printf '%s\0' "$@" > "$work/paths"
  bash "$ci_dir/changes.sh" "$map" "$work/paths" 2> "$work/classify.err" || echo "exit:$?"
}

# row <android> <backend> <name> <paths...>
row() {
  local android="$1" backend="$2" name="$3"
  shift 3
  check "$name [android]" "$android" "$(classify android "$@")"
  check "$name [backend]" "$backend" "$(classify backend "$@")"
}

row false false 'S1 docs only' docs/CI.md README.md AGENTS.md
row false false 'S1 nested docs/package.json is not a root pnpm file' docs/package.json
row false false 'S1 nested docs/tools/ is not tools/' docs/tools/x.md
row true false 'S2 Android only' apps/mobile/composeApp/src/commonMain/kotlin/A.kt
row true false 'S2 Android build file' apps/mobile/gradle/libs.versions.toml
row true false 'S2 bare apps/mobile path' apps/mobile
row false false 'S2 apps/mobilex is not apps/mobile' apps/mobilex/A.kt
row false true 'S3 backend source' apps/backend/src/index.ts
row false true 'S3 pnpm-lock.yaml' pnpm-lock.yaml
row false true 'S3 package.json' package.json
row false true 'S3 pnpm-workspace.yaml' pnpm-workspace.yaml
row false true 'S3 tools/' tools/boundaries/check.ts
row false true 'S3 .npmrc' .npmrc
row false true 'S3 .pnpmfile.cjs' .pnpmfile.cjs
row false true 'S3 .pnpmfile.mjs' .pnpmfile.mjs
row false true 'S3 .node-version' .node-version
row false false 'S3 apps/backendx is not apps/backend' apps/backendx/a.ts
row false false 'S3 tools-old/ is not tools/' tools-old/x.ts
row true true 'S4 shared contracts' packages/contracts/openapi/openapi.yaml
row false true 'S4 another package' packages/other/index.ts
row false true 'S4 packages/contractsx is a package but not contracts' packages/contractsx/a.ts
row false true 'S5 infrastructure' infrastructure/compose.yaml
row false true 'S5 staging files' infrastructure/staging/bin/deploy.sh
row true false 'S5 .gitattributes' .gitattributes
row true true 'S5 root .gitignore' .gitignore
row false false 'S5 nested apps/x/.gitignore follows its prefix' apps/x/.gitignore
row true false 'S5 nested apps/mobile/.gitignore follows its prefix' apps/mobile/.gitignore
row false true 'S5 nested apps/backend/.gitignore follows its prefix' apps/backend/.gitignore
row false false 'S5 nested docs/.gitignore is not the root file' docs/.gitignore
row true true 'S5 .github/ci/' .github/ci/changes.sh
row true false 'S5 android-ci.yml (classifier only)' .github/workflows/android-ci.yml
row false true 'S5 backend-ci.yml (classifier only)' .github/workflows/backend-ci.yml
row false false 'S5 other .github file (classifier only; the guard forces it)' .github/CODEOWNERS
row true true 'S6 mixed docs, mobile and infrastructure' docs/a.md apps/mobile/A.kt infrastructure/x.yaml
row true false 'S6 mixed docs and mobile' README.md apps/mobile/B.kt
row false false 'edge empty list'
row true false 'edge space and unicode' $'apps/mobile/\xc3\xbc dir/\xc3\xa4 b.kt'
row false false 'edge space and unicode in docs' $'docs/a b \xc3\xbc.md'
row true false 'edge newline inside a path' $'apps/mobile/new\nline.kt'
row false false 'edge newline does not split a path' $'docs/x\napps/mobile/y.kt'

printf 'docs/a.md\0apps/mobile/b.kt' > "$work/unterminated"
check 'edge last path without a trailing NUL' true "$(bash "$ci_dir/changes.sh" android "$work/unterminated")"

classifier_status() {
  bash "$ci_dir/changes.sh" "$@" > /dev/null 2>&1 && echo 0 || echo "$?"
}
: > "$work/empty-paths"
check 'S7 classifier: unknown map exits 2' 2 "$(classifier_status web "$work/empty-paths")"
check 'S7 classifier: missing paths file exits 2' 2 "$(classifier_status android "$work/missing")"
check 'S7 classifier: no arguments exits 2' 2 "$(classifier_status)"
check 'S7 classifier: extra argument exits 2' 2 "$(classifier_status android "$work/empty-paths" x)"

# ---------------------------------------------------------------------------------------------
section 'gate matrix (gate.sh)'

# needs_pretty <changes-result> <selected|-> [<job>=<result> ...]
# Pretty JSON with "result" first, as GitHub prints toJSON(needs). "-" omits selected.
needs_pretty() {
  local changes_result="$1" selected="$2" job
  shift 2
  printf '{\n  "changes": {\n    "result": "%s",\n    "outputs": {' "$changes_result"
  if [[ "$selected" != - ]]; then
    printf '\n      "selected": "%s"\n    ' "$selected"
  fi
  printf '}\n  }'
  for job in "$@"; do
    printf ',\n  "%s": {\n    "result": "%s",\n    "outputs": {}\n  }' "${job%%=*}" "${job#*=}"
  done
  printf '\n}\n'
}

# needs_compact: the same with "outputs" first and no whitespace.
needs_compact() {
  local changes_result="$1" selected="$2" job outputs='{}'
  shift 2
  if [[ "$selected" != - ]]; then outputs="{\"selected\":\"$selected\"}"; fi
  printf '{"changes":{"outputs":%s,"result":"%s"}' "$outputs" "$changes_result"
  for job in "$@"; do
    printf ',"%s":{"outputs":{},"result":"%s"}' "${job%%=*}" "${job#*=}"
  done
  printf '}'
}

gate_status() {
  local conditional="$1"
  NEEDS_JSON="$2" bash "$ci_dir/gate.sh" --conditional "$conditional" > "$work/gate.log" 2>&1 && echo 0 || echo "$?"
}

A=android-lint,android
B=backend-lint,workspace,contracts,backend-app,backend-integration,local-stack,staging-stack,staging-recovery

for form in needs_pretty needs_compact; do
  check "S8 gate passes: selected, all succeeded ($form)" 0 \
    "$(gate_status $A "$($form success true android-lint=success android=success)")"
  check "S1 gate passes: not selected, all skipped ($form)" 0 \
    "$(gate_status $A "$($form success false android-lint=skipped android=skipped)")"
  check "S8 gate passes: backend selected, all succeeded ($form)" 0 \
    "$(gate_status $B "$($form success true backend-lint=success workspace=success contracts=success backend-app=success backend-integration=success local-stack=success staging-stack=success staging-recovery=success)")"
  check "S1 gate passes: backend not selected, all skipped ($form)" 0 \
    "$(gate_status $B "$($form success false backend-lint=skipped workspace=skipped contracts=skipped backend-app=skipped backend-integration=skipped local-stack=skipped staging-stack=skipped staging-recovery=skipped)")"
  for bad in failure cancelled skipped; do
    check "S8 gate fails: selected job $bad ($form)" 1 \
      "$(gate_status $A "$($form success true android-lint=success android=$bad)")"
    check "S8 gate fails: selected lint job $bad ($form)" 1 \
      "$(gate_status $A "$($form success true android-lint=$bad android=success)")"
    for failing_job in ${B//,/ }; do
      backend_results=()
      for job in ${B//,/ }; do
        if [[ "$job" == "$failing_job" ]]; then backend_results+=("$job=$bad"); else backend_results+=("$job=success"); fi
      done
      check "S8 gate fails: selected backend job $failing_job $bad ($form)" 1 \
        "$(gate_status $B "$($form success true "${backend_results[@]}")")"
    done
  done
  for bad in success failure cancelled; do
    check "S8 gate fails: unselected job $bad ($form)" 1 \
      "$(gate_status $A "$($form success false android-lint=skipped android=$bad)")"
  done
  for bad in failure cancelled skipped; do
    check "S7 gate fails: changes $bad ($form)" 1 \
      "$(gate_status $A "$($form $bad false android-lint=skipped android=skipped)")"
    check "S7 gate fails: changes $bad without outputs ($form)" 1 \
      "$(gate_status $A "$($form $bad - android-lint=skipped android=skipped)")"
  done
  for bad in '' yes True TRUE 1 false.; do
    check "S7 gate fails: selected='$bad' ($form)" 1 \
      "$(gate_status $A "$($form success "$bad" android-lint=skipped android=skipped)")"
  done
  check "S7 gate fails: selected output missing ($form)" 1 \
    "$(gate_status $A "$($form success - android-lint=skipped android=skipped)")"
  check "S7 gate fails: unclassified job ($form)" 1 \
    "$(gate_status $A "$($form success true android-lint=success android=success extra=success)")"
  check "S7 gate fails: missing job ($form)" 1 \
    "$(gate_status $A "$($form success true android=success)")"
  check "S7 gate fails: duplicate job ($form)" 1 \
    "$(gate_status $A "$($form success true android-lint=success android=success android=success)")"
  check "S7 gate fails: unknown result value ($form)" 1 \
    "$(gate_status $A "$($form success true android-lint=success android=neutral)")"
done

ok_compact="$(needs_compact success true android-lint=success android=success)"
check 'S7 gate fails: NEEDS_JSON empty' 1 "$(gate_status $A '')"
check 'S7 gate fails: NEEDS_JSON unset' 1 \
  "$(env -u NEEDS_JSON bash "$ci_dir/gate.sh" --conditional $A > /dev/null 2>&1 && echo 0 || echo "$?")"
check 'S7 gate fails: not JSON' 1 "$(gate_status $A 'not json')"
check 'S7 gate fails: empty object' 1 "$(gate_status $A '{}')"
check 'S7 gate fails: JSON array' 1 "$(gate_status $A "[$ok_compact]")"
check 'S7 gate fails: trailing comma' 1 "$(gate_status $A "${ok_compact%\}},}")"
check 'S7 gate fails: trailing data' 1 "$(gate_status $A "$ok_compact x")"
check 'S7 gate fails: unterminated string' 1 "$(gate_status $A '{"changes":{"result":"success')"
check 'S7 gate fails: escape sequence' 1 \
  "$(gate_status $A "{\"changes\":{\"result\":\"success\",\"outputs\":{\"selected\":\"tr$(printf '\134')nue\"}},\"android-lint\":{\"result\":\"success\",\"outputs\":{}},\"android\":{\"result\":\"success\",\"outputs\":{}}}")"
check 'S7 gate fails: whitespace inside a value' 1 \
  "$(gate_status $A '{"changes":{"result":"success","outputs":{"selected":"tr ue"}},"android-lint":{"result":"success","outputs":{}},"android":{"result":"success","outputs":{}}}')"
check 'S7 gate fails: extra entry field' 1 \
  "$(gate_status $A '{"changes":{"result":"success","outputs":{"selected":"true"},"x":"y"},"android-lint":{"result":"success","outputs":{}},"android":{"result":"success","outputs":{}}}')"
check 'S7 gate fails: numeric result' 1 \
  "$(gate_status $A '{"changes":{"result":1,"outputs":{"selected":"true"}},"android-lint":{"result":"success","outputs":{}},"android":{"result":"success","outputs":{}}}')"
check 'S7 gate fails: nested output object' 1 \
  "$(gate_status $A '{"changes":{"result":"success","outputs":{"selected":{"v":"true"}}},"android-lint":{"result":"success","outputs":{}},"android":{"result":"success","outputs":{}}}')"
check 'S7 gate fails: duplicate selected output' 1 \
  "$(gate_status $A '{"changes":{"result":"success","outputs":{"selected":"true","selected":"false"}},"android-lint":{"result":"success","outputs":{}},"android":{"result":"success","outputs":{}}}')"
check 'gate passes: other outputs beside selected' 0 \
  "$(gate_status $A '{"changes":{"result":"success","outputs":{"reason":"docs-only","selected":"false"}},"android-lint":{"result":"skipped","outputs":{}},"android":{"result":"skipped","outputs":{}}}')"
check 'gate passes: CRLF line endings' 0 \
  "$(gate_status $A "$(needs_pretty success true android-lint=success android=success | sed 's/$/\r/')")"

gate_usage() {
  NEEDS_JSON="$ok_compact" bash "$ci_dir/gate.sh" "$@" > /dev/null 2>&1 && echo 0 || echo "$?"
}
check 'gate: no arguments exits 2' 2 "$(gate_usage)"
check 'gate: --conditional without a list exits 2' 2 "$(gate_usage --conditional '')"
check 'gate: changes in --conditional exits 2' 2 "$(gate_usage --conditional changes,android)"
check 'gate: empty item in --conditional exits 2' 2 "$(gate_usage --conditional android-lint,,android)"
check 'gate: trailing comma in --conditional exits 2' 2 "$(gate_usage --conditional android-lint,android,)"
check 'gate: duplicate in --conditional exits 2' 2 "$(gate_usage --conditional android,android)"

# ---------------------------------------------------------------------------------------------
section 'bash -n on every .github/ci script'

script_count=0
while IFS= read -r -d '' script; do
  script_count=$((script_count + 1))
  check_true "bash -n ${script#"$repo_root/"}" bash -n "$script"
done < <(find "$ci_dir" -type f -name '*.sh' -print0)
check 'bash -n found the CI scripts (at least 4)' true "$([[ $script_count -ge 4 ]] && echo true || echo false)"

# ---------------------------------------------------------------------------------------------
section 'workflow structure'

# Prints "<kind>\t<job>\t<value>" records for the jobs of a workflow: job, name, if, needs.
# Carriage returns are removed so a CRLF checkout parses the same.
job_records() {
  awk '
    { sub(/\r$/, "") }
    /^jobs:[[:space:]]*$/ { in_jobs = 1; next }
    /^[^[:space:]#]/ { in_jobs = 0 }
    !in_jobs { next }
    /^  [A-Za-z0-9_-]+:[[:space:]]*$/ { job = $0; sub(/^  /, "", job); sub(/:.*/, "", job); print "job\t" job "\t"; next }
    job != "" && /^    (name|if|needs):/ {
      key = $0; sub(/^    /, "", key); sub(/:.*/, "", key)
      value = $0; sub(/^    [a-z]+:[[:space:]]*/, "", value); sub(/[[:space:]]+$/, "", value)
      print key "\t" job "\t" value
    }
  ' "$1"
}

# Prints the dayflow-ci-guard block with its indentation removed.
extract_guard() {
  awk '
    { sub(/\r$/, "") }
    /# >>> dayflow-ci-guard/ { indent = index($0, "#") - 1; inside = 1 }
    inside { print substr($0, indent + 1) }
    /# <<< dayflow-ci-guard/ { inside = 0 }
  ' "$1"
}

# Prints the lines of one job (from "  <job>:" up to the next job or top-level key), CR removed.
job_block() {
  awk -v want="$2" '
    { sub(/\r$/, "") }
    /^[^[:space:]#]/ { inside = 0 }
    /^  [A-Za-z0-9_-]+:[[:space:]]*$/ { name = $0; sub(/^  /, "", name); sub(/:.*/, "", name); inside = (name == want) }
    inside { print }
  ' "$1"
}

# structure <workflow> <required name> <other required name> <map> <gate --conditional list> [<also linted>]
structure() {
  local wf="$1" required="$2" other="$3" map="$4" conditional="$5" also="${6-}" label
  label="$(basename "$wf")"
  local text
  text="$(tr -d '\r' < "$wf")"

  declare -A names=() ifs=() needs=() seen=()
  local -a jobs=()
  local kind job value
  while IFS=$'\t' read -r kind job value; do
    case "$kind" in
      job) jobs+=("$job") ;;
      name) names[$job]="$value" ;;
      if) ifs[$job]="$value" ;;
      needs) needs[$job]="$value" ;;
    esac
  done < <(job_records "$wf")

  check "$label: has a changes job" true "$([[ -n "${names[changes]+x}" ]] && echo true || echo false)"
  check "$label: gate display name" "$required" "${names[gate]-}"
  check "$label: changes has no if" '' "${ifs[changes]-}"
  check "$label: gate runs with if: always()" 'always()' "${ifs[gate]-}"

  local gate_needs="${needs[gate]-}" list_re='^\[[A-Za-z0-9_, -]+\]$'
  check "$label: gate needs is a single-line list" true \
    "$([[ "$gate_needs" =~ $list_re ]] && echo true || echo false)"
  local -a gate_list=()
  IFS=',' read -r -a gate_list <<< "${gate_needs//[\[\] ]/}"
  for job in "${gate_list[@]}"; do
    if [[ -n "${seen[$job]+x}" ]]; then record_fail "$label: gate needs lists $job twice"; fi
    seen[$job]=1
  done

  local -a expected_conditional=()
  for job in "${jobs[@]}"; do
    [[ "$job" == gate ]] && continue
    check "$label: gate needs job $job" true "$([[ -n "${seen[$job]+x}" ]] && echo true || echo false)"
    if [[ "$job" != changes ]]; then
      expected_conditional+=("$job")
      check "$label: $job needs changes" changes "${needs[$job]-}"
      check "$label: $job if" "needs.changes.outputs.selected == 'true'" "${ifs[$job]-}"
    fi
  done
  for job in "${gate_list[@]}"; do
    check "$label: gate need $job is a job" true \
      "$([[ -n "${names[$job]+x}" && "$job" != gate ]] && echo true || echo false)"
  done
  local joined
  joined="$(IFS=,; echo "${expected_conditional[*]}")"
  check "$label: --conditional equals needs minus changes" "$joined" "$conditional"
  check "$label: gate step passes that --conditional list" 1 \
    "$(grep -c -F -x "        run: bash .github/ci/gate.sh --conditional $conditional" <<< "$text" || true)"
  check "$label: gate reads toJSON(needs)" 1 \
    "$(grep -c -F -x '          NEEDS_JSON: ${{ toJSON(needs) }}' <<< "$text" || true)"

  # CI-1: the gate self-tests the CI scripts (from the same commit) before it runs gate.sh, so a
  # gate script weakened by the pull request fails its own gate.
  local gate_text gate_order
  gate_text="$(job_block "$wf" gate)"
  gate_order="$(grep -n -F -x -e '        run: bash .github/ci/tests/run.sh --quick' \
    -e "        run: bash .github/ci/gate.sh --conditional $conditional" <<< "$gate_text" | cut -d: -f2- | tr -d ' ' | tr '\n' ';')"
  check "$label: gate runs the quick self-test before gate.sh" \
    "run:bash.github/ci/tests/run.sh--quick;run:bash.github/ci/gate.sh--conditional$conditional;" "$gate_order"
  check "$label: gate sparse checkout holds .github/ci and .github/workflows" true \
    "$(grep -A2 -x '          sparse-checkout: |' <<< "$gate_text" | tr '\n' ';' | grep -q -x -F '          sparse-checkout: |;            .github/ci;            .github/workflows;' && echo true || echo false)"
  check "$label: gate steps have no if" 0 "$(grep -c -E '^        if:' <<< "$gate_text" || true)"
  check "$label: changes job runs the quick self-test" 1 \
    "$(job_block "$wf" changes | grep -c -F -x '        run: bash .github/ci/tests/run.sh --quick' || true)"

  # CI-2: continue-on-error would report a failed job or step to the gate as success.
  check "$label: no continue-on-error" 0 "$(grep -c 'continue-on-error' <<< "$text" || true)"

  check "$label: the required name appears only on the gate" 1 \
    "$(grep -c -E "^[[:space:]]*(- )?name: ['\"]?$required['\"]?[[:space:]]*$" <<< "$text" || true)"
  check "$label: the other workflow's required name is absent" 0 \
    "$(grep -c -F "$other" <<< "$text" || true)"

  check "$label: one guard start marker" 1 "$(grep -c -F '# >>> dayflow-ci-guard' <<< "$text" || true)"
  check "$label: one guard end marker" 1 "$(grep -c -F '# <<< dayflow-ci-guard' <<< "$text" || true)"
  check "$label: guard map" 1 "$(grep -c -F -x "          MAP: $map" <<< "$text" || true)"

  check "$label: no paths or paths-ignore filters" 0 "$(grep -c -E '^[[:space:]]*(paths|paths-ignore|branches-ignore):' <<< "$text" || true)"
  check "$label: no merge_group or pull_request_target" 0 "$(grep -c -E 'merge_group|pull_request_target' <<< "$text" || true)"
  check "$label: pull_request types" 1 "$(grep -c -F -x '    types: [opened, synchronize, reopened]' <<< "$text" || true)"
  check "$label: workflow_dispatch trigger" 1 "$(grep -c -F -x '  workflow_dispatch:' <<< "$text" || true)"
  check "$label: push to main trigger" 1 \
    "$(grep -c -E -x '  push:' <<< "$text" || true)"
  check "$label: one permissions block" 1 "$(grep -c -E '^[[:space:]]*permissions:' <<< "$text" || true)"
  check "$label: permissions contents: read" true \
    "$(grep -A1 -x 'permissions:' <<< "$text" | grep -q -x '  contents: read' && echo true || echo false)"
  check "$label: concurrency group includes the workflow name" 1 \
    "$(grep -c -F -x "  group: \${{ github.workflow }}-\${{ github.event_name == 'pull_request' && format('pr-{0}', github.event.pull_request.number) || github.run_id }}" <<< "$text" || true)"
  check "$label: cancel-in-progress only for pull requests" 1 \
    "$(grep -c -F -x "  cancel-in-progress: \${{ github.event_name == 'pull_request' }}" <<< "$text" || true)"

  local uses_total uses_pinned checkouts persisted
  uses_total="$(grep -c -E '^[[:space:]]*(- )?uses:' <<< "$text" || true)"
  uses_pinned="$(grep -c -E '^[[:space:]]*(- )?uses: [A-Za-z0-9_.-]+/[A-Za-z0-9_./-]+@[0-9a-f]{40} # v[0-9]+\.[0-9]+\.[0-9]+$' <<< "$text" || true)"
  check "$label: every action pinned by commit SHA with a version comment" "$uses_total" "$uses_pinned"
  checkouts="$(grep -c -E 'uses: actions/checkout@' <<< "$text" || true)"
  persisted="$(grep -c -F -x '          persist-credentials: false' <<< "$text" || true)"
  check "$label: every checkout sets persist-credentials: false" "$checkouts" "$persisted"
  check "$label: actionlint checksum pinned" 1 \
    "$(grep -c -F "echo '8aca8db96f1b94770f1b0d72b6dddcb1ebb8123cb3712530b08cc387b349a3d8  actionlint.tar.gz' | sha256sum -c -" <<< "$text" || true)"
  check "$label: lint job lints its own workflow${also:+ and}$also" 1 \
    "$(grep -c -F -e "-shellcheck= -pyflakes= .github/workflows/$label$also'" <<< "$text" || true)"
  check "$label: one actionlint call" 1 \
    "$(grep -c -F -e '-shellcheck= -pyflakes=' <<< "$text" || true)"
}

structure "$android_wf" 'Android checks' 'Backend checks' android android-lint,android
structure "$backend_wf" 'Backend checks' 'Android checks' backend \
  backend-lint,workspace,contracts,backend-app,backend-integration,local-stack,staging-stack,staging-recovery ' .github/workflows/deploy-staging.yml'

extract_guard "$android_wf" > "$work/guard-android.sh"
extract_guard "$backend_wf" > "$work/guard-backend.sh"
check 'guard blocks are identical in both workflows' true \
  "$(cmp -s "$work/guard-android.sh" "$work/guard-backend.sh" && echo true || echo false)"
check 'guard block is not empty' true "$([[ -s "$work/guard-android.sh" ]] && echo true || echo false)"
check_true 'guard block passes bash -n' bash -n "$work/guard-android.sh"

# The gate jobs differ only in their display name, needs list and --conditional list.
normalise_gate() {
  job_block "$1" gate | sed -E -e 's/^    name: .*/    name: <required>/' -e 's/^    needs: .*/    needs: <jobs>/' \
    -e 's/gate\.sh --conditional .*/gate.sh --conditional <jobs>/'
}
normalise_gate "$android_wf" > "$work/gate-android.yml"
normalise_gate "$backend_wf" > "$work/gate-backend.yml"
check 'gate jobs are structurally identical in both workflows' true \
  "$(cmp -s "$work/gate-android.yml" "$work/gate-backend.yml" && echo true || echo false)"
check 'gate job is not empty' true "$([[ -s "$work/gate-android.yml" ]] && echo true || echo false)"

# AC-MR1: Android CI has no Node or pnpm step; the Android build job keeps its steps and settings.
android_text="$(tr -d '\r' < "$android_wf")"
android_job="$(job_block "$android_wf" android)"
check 'android-ci.yml: no Node or pnpm (AC-MR1)' 0 \
  "$(grep -c -i -E 'pnpm|setup-node|node-version' <<< "$android_text" || true)"
for line in \
  "    timeout-minutes: 40" \
  "        uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1" \
  "          ref: \${{ github.event.pull_request.head.sha || github.sha }}" \
  "        run: bash .github/ci/mobile-boundary.sh" \
  "        uses: actions/setup-java@d1374f8ac74474200d16ef8ecee22c7ae7a51880 # v6.3.0" \
  "          distribution: temurin" \
  "          java-version: '21'" \
  "        uses: android-actions/setup-android@be39fa834029ff78f1a44aa3bb0819b8fc2bd8fd # v4.0.4" \
  "          packages: 'platforms;android-37.1 build-tools;36.0.0'" \
  "          log-accepted-android-sdk-licenses: false" \
  "        uses: gradle/actions/setup-gradle@8da46b539cd8fe6ab27ca75128919a18d757604c # v6.4.1" \
  "          cache-provider: basic" \
  "          cache-read-only: \${{ github.event.pull_request.head.repo.full_name != github.repository }}" \
  "          validate-wrappers: true" \
  "        run: ./gradlew --no-daemon --stacktrace --continue --max-workers=2 '-Dorg.gradle.jvmargs=-Xmx4g -Dfile.encoding=UTF-8' build" \
  "          schema_changes=\"\$(git status --porcelain --untracked-files=all -- composeApp/schemas)\"" \
  "            echo '::error::Room schemas changed during the build. Review and commit the exported schemas.'" \
  "        if: \${{ always() }}" \
  "        uses: actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9 # v7.0.2" \
  "          name: android-reports-\${{ github.event.pull_request.number && format('pr-{0}', github.event.pull_request.number) || format('{0}-{1}', github.event_name, github.run_id) }}-\${{ github.run_attempt }}" \
  "          path: |" \
  "            apps/mobile/**/build/reports/" \
  "            apps/mobile/**/build/test-results/" \
  "          if-no-files-found: warn" \
  "          retention-days: 7"; do
  check "android build keeps: ${line#"${line%%[! ]*}"}" 1 "$(grep -c -F -x -- "$line" <<< "$android_job" || true)"
done
check 'android build keeps defaults.run (shell: bash, working-directory: apps/mobile)' true \
  "$(grep -A3 -x '    defaults:' <<< "$android_job" | tr '\n' ';' | grep -q -x -F '    defaults:;      run:;        shell: bash;        working-directory: apps/mobile;' && echo true || echo false)"
check 'android build: upload paths follow path: |' true \
  "$(grep -A2 -x '          path: |' <<< "$android_job" | tr '\n' ';' | grep -q -x -F '          path: |;            apps/mobile/**/build/reports/;            apps/mobile/**/build/test-results/;' && echo true || echo false)"
check 'android-ci.yml: mobile guard runs at the repository root' true \
  "$(grep -B1 -x '        run: bash .github/ci/mobile-boundary.sh' <<< "$android_job" | grep -q -x '        working-directory: .' && echo true || echo false)"

backend_text="$(tr -d '\r' < "$backend_wf")"
for line in \
  "        run: bash .github/ci/check-migrations.sh \"\$BASE\" \"\$HEAD_COMMIT\"" \
  "        run: pnpm install --frozen-lockfile" \
  "        run: pnpm run boundaries:check" \
  "        run: pnpm --dir packages/contracts run check" \
  "        run: pnpm --dir apps/backend run lint" \
  "        run: pnpm --dir apps/backend run typecheck" \
  "        run: pnpm --dir apps/backend run build" \
  "        run: pnpm --dir apps/backend run test" \
  "        run: pnpm --dir apps/backend run test:integration:container" \
  "        run: pnpm run infra:validate --require-docker" \
  "        run: bash .github/ci/local-stack-smoke.sh" \
  "        run: pnpm run infra:staging:validate --require-docker" \
  "        run: bash .github/ci/staging-stack.sh" \
  "        run: bash .github/ci/staging-recovery.sh" \
  "          node-version-file: .node-version" \
  "          package-manager-cache: false" \
  "          run_install: false"; do
  check "backend-ci.yml has: ${line#"${line%%[! ]*}"}" true \
    "$(grep -q -F -x -- "$line" <<< "$backend_text" && echo true || echo false)"
done
check 'backend-ci.yml: no pnpm version input (reads packageManager)' 0 \
  "$(grep -c -E '^[[:space:]]+version:' <<< "$backend_text" || true)"

# The local stack smoke (AC-BE2, AC-BE4): no tracing, compose config only with --quiet, and the
# database URL comes from check-local.ts --compose-database-url (captured, never echoed or
# written in the script); no apps/backend/.env is created, copied or removed.
smoke_text="$(tr -d '\r' < "$ci_dir/local-stack-smoke.sh")"
check 'local-stack-smoke.sh: no set -x or xtrace' 0 \
  "$(grep -c -E '^[^#]*(set[[:space:]]+-[A-Za-z]*x|xtrace)' <<< "$smoke_text" || true)"
check 'local-stack-smoke.sh: compose config only with --quiet' 0 \
  "$(grep -E '^[^#]*[[:space:]]config([[:space:]]|$)' <<< "$smoke_text" | grep -c -v -e '--quiet' || true)"
check 'local-stack-smoke.sh: captures DATABASE_URL from check-local.ts --compose-database-url' 1 \
  "$(grep -c -F -x 'database_url="$(node tools/infra/check-local.ts --compose-database-url)"' <<< "$smoke_text" || true)"
check 'local-stack-smoke.sh: exports that DATABASE_URL' 1 \
  "$(grep -c -F -x 'export DATABASE_URL="$database_url"' <<< "$smoke_text" || true)"
check 'local-stack-smoke.sh: never echoes the database URL or password' 0 \
  "$(grep -c -E '^[^#]*(echo|printf)[^#]*\$\{?(database_url|DATABASE_URL|password)' <<< "$smoke_text" || true)"
check 'local-stack-smoke.sh: no database URL literal' 0 \
  "$(grep -c -i -E 'postgres(ql)?://' <<< "$smoke_text" || true)"
check 'local-stack-smoke.sh: prints the backend log tail only on failure' true \
  "$(grep -A1 -F -x '  if [[ "$status" -ne 0 && -s "$backend_log" ]]; then' <<< "$smoke_text" | tail -n 1 | grep -q -F "echo '::group::Backend log" && grep -c -F 'tail -n 100 "$backend_log"' <<< "$smoke_text" | grep -q -x 1 && echo true || echo false)"
check 'local-stack-smoke.sh: creates no apps/backend/.env and reads no .env.example' 0 \
  "$(grep -c -E '^[^#]*(\.env\.example|(cp|mv|>|tee)[^#]*apps/backend/\.env)' <<< "$smoke_text" || true)"

# The staging rehearsals change the machine they run on, so they refuse to run outside CI, never
# trace, never print the rendered configuration, and delete only what they created.
for script in staging-stack.sh staging-recovery.sh; do
  check "$script: starts with staging-lib.sh" 'source "$(dirname "${BASH_SOURCE[0]}")/staging-lib.sh"' \
    "$(awk '{ sub(/\r$/, "") } !/^(#|[[:space:]]*$)/ && !seen { print; seen = 1 }' "$ci_dir/$script")"
done
check 'staging-lib.sh: refuses to run outside CI' 2 "$(CI='' bash "$ci_dir/staging-stack.sh" > /dev/null 2>&1 && echo 0 || echo "$?")"
staging_text="$(cat "$ci_dir"/staging-*.sh "$ci_dir"/staging/* | tr -d '\r')"
# The list of ports names what holds a port of the runner, without an address or a process ID.
staging_lib="$(tr -d '\r' < "$ci_dir/staging-lib.sh")"
eval "$(sed -n '/^port_lines() {$/,/^}$/p' <<< "$staging_lib")"
sockets='LISTEN 0 4096 127.0.0.1:5000 0.0.0.0:* users:(("docker-proxy",pid=11,fd=4))
LISTEN 0 4096 *:8080 *:* users:(("systemd",pid=1,fd=9),("weed",pid=12,fd=7))
LISTEN 0 4096 0.0.0.0:22 0.0.0.0:* users:(("sshd",pid=13,fd=3))
ESTAB 0 0 192.0.2.5:443 198.51.100.7:50000 users:(("agent",pid=14,fd=5))
TIME-WAIT 0 0 192.0.2.5:443 198.51.100.7:50001
ESTAB 0 0 192.0.2.5:40000 198.51.100.7:443 users:(("curl",pid=15,fd=5))'
check 'staging-lib.sh: who holds a port, by state, reach and process name' \
  'port 443: ESTAB on one address, process: agent;port 443: TIME-WAIT on one address, process: none;port 5000: LISTEN on loopback, process: docker-proxy;port 8080: LISTEN on every address, process: systemd weed;' \
  "$(port_lines '443 5000 8080' <<< "$sockets" | sed 's/^ *1 //' | tr '\n' ';')"
check 'staging-lib.sh: shows the ports before its first service' show_ports \
  "$(sed -n '/^build_images() {$/{n;s/^ *//;p;}' <<< "$staging_lib")"
check 'staging-lib.sh: shows the ports after a failure' 1 \
  "$(sed -n '/^finish() {$/,/^}$/p' <<< "$staging_lib" | grep -c -x ' *show_ports' || true)"
check 'staging-stack.sh: the proxy on the host leaves port 443 of the runner alone' 1 \
  "$(tr -d '\r' < "$ci_dir/staging-stack.sh" | grep -A2 -F -e '--name dayflow-ci-proxy --network host' | grep -c -F '$work/nginx-host.conf:/etc/nginx/conf.d/default.conf:ro' || true)"
check 'staging scripts: no set -x or xtrace' 0 "$(grep -c -E '^[^#]*(set[[:space:]]+-[A-Za-z]*x|xtrace)' <<< "$staging_text" || true)"
check 'staging scripts: no compose config output' 0 "$(grep -E '^[^#]*(live|compose)[[:space:]]+config' <<< "$staging_text" | grep -c -v -e '--quiet' || true)"
check 'staging scripts: no prune and no volume removal' 0 "$(grep -c -E '^[^#]*(docker (system|volume|image|container|network) prune|docker volume rm|down .*(-v|--volumes))' <<< "$staging_text" || true)"
check 'staging scripts: no repository secret' 0 "$(job_block "$backend_wf" staging-stack | cat - <(job_block "$backend_wf" staging-recovery) | grep -c -E 'secrets\.|environment:|id-token' || true)"

# The staging deployment (B10): only a person starts it, on main, and only the approved job gets an
# identity. Its log is public.
deploy_text="$(tr -d '\r' < "$deploy_wf")"
# deploy_keys <job or ''> <block> : the keys directly below a block of a job, or of the workflow.
deploy_keys() {
  local indent='' text="$deploy_text"
  if [[ -n "$1" ]]; then indent='    '; text="$(job_block "$deploy_wf" "$1")"; fi
  awk -v start="$indent$2:" -v child="$indent  " '
    $0 == start { inside = 1; next }
    inside && /^[[:space:]]*(#.*)?$/ { next }
    inside && substr($0, 1, length(child)) != child { inside = 0 }
    inside && substr($0, length(child) + 1, 1) !~ /[[:space:]#]/ { sub(/^[[:space:]]+/, ""); sub(/[[:space:]]+$/, ""); print }
  ' <<< "$text" | tr '\n' ';'
}
check 'deploy-staging.yml: workflow_dispatch is the only trigger' 'workflow_dispatch:;' "$(deploy_keys '' on)"
check 'deploy-staging.yml: inputs are revision and confirm' 'revision;confirm;' \
  "$(grep -E '^      [a-z_]+:$' <<< "$(sed '/^permissions:/,$d' <<< "$deploy_text")" | tr -d ' :' | tr '\n' ';')"
check 'deploy-staging.yml: jobs' 'verify;release;' "$(job_records "$deploy_wf" | awk -F'\t' '$1 == "job" { printf "%s;", $2 }')"
check 'deploy-staging.yml: no permission by default' 1 "$(grep -c -x 'permissions: {}' <<< "$deploy_text" || true)"
check 'deploy-staging.yml: verify only reads' 'actions: read;checks: read;contents: read;' "$(deploy_keys verify permissions)"
check 'deploy-staging.yml: release reads the code and gets an identity' 'contents: read;id-token: write;' "$(deploy_keys release permissions)"
check 'deploy-staging.yml: release needs verify and the protected environment' '1 1' \
  "$(job_block "$deploy_wf" release | grep -c -x '    needs: verify' || true) $(job_block "$deploy_wf" release | grep -c -x '    environment: staging' || true)"
check 'deploy-staging.yml: verify has no environment' 0 "$(job_block "$deploy_wf" verify | grep -c 'environment: ' || true)"
check 'deploy-staging.yml: no condition and no continue-on-error' 0 "$(grep -c -E '^[[:space:]]*(- )?if:|continue-on-error' <<< "$deploy_text" || true)"
check 'deploy-staging.yml: every job has a time limit' 2 "$(grep -c -E '^    timeout-minutes: [0-9]+$' <<< "$deploy_text" || true)"
check 'deploy-staging.yml: one release at a time, never cancelled' 'group: deploy-staging;cancel-in-progress: false;' "$(deploy_keys '' concurrency)"
check 'deploy-staging.yml: inputs reach only variables and the checkout' 0 \
  "$(grep -F 'inputs.' <<< "$deploy_text" | grep -c -v -E '^ +(REVISION|CONFIRM|ref): \$\{\{ inputs\.(revision|confirm) \}\}$' || true)"
check 'deploy-staging.yml: only STAGING_ secrets' 0 "$(grep -o -E 'secrets\.[A-Za-z_]+' <<< "$deploy_text" | grep -c -v '^secrets\.STAGING_' || true)"
check 'deploy-staging.yml: every action pinned by commit SHA with a version comment' \
  "$(grep -c -E '^[[:space:]]*(- )?uses:' <<< "$deploy_text" || true)" \
  "$(grep -c -E '^[[:space:]]*(- )?uses: [A-Za-z0-9_.-]+/[A-Za-z0-9_./-]+@[0-9a-f]{40} # v[0-9]+\.[0-9]+\.[0-9]+$' <<< "$deploy_text" || true)"
check 'deploy-staging.yml: every checkout sets persist-credentials: false' \
  "$(grep -c 'uses: actions/checkout@' <<< "$deploy_text" || true)" "$(grep -c -x '          persist-credentials: false' <<< "$deploy_text" || true)"
check 'deploy-staging.yml: the steps of the script in order' 'verify;settings;image;deploy;' \
  "$(sed -n 's|^        run: bash .github/ci/staging-release.sh ||p' <<< "$deploy_text" | tr '\n' ';')"
check 'deploy-staging.yml: settings are checked before credentials' true \
  "$(grep -n -E 'staging-release.sh settings|uses: aws-actions/' <<< "$deploy_text" | sort -n | head -n 1 | grep -q settings && echo true || echo false)"
release_text="$(tr -d '\r' < "$ci_dir/staging-release.sh")"
check 'staging-release.sh: reads no command output and uses no general document' 0 \
  "$(grep -c -E 'StandardOutput|StandardError|AWS-Run|list-command-invocations' <<< "$release_text" || true)"

# ---------------------------------------------------------------------------------------------
if [[ "$quick" == false ]]; then
  section 'inline guard in temporary git repositories'

  export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1
  unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE
  g() {
    git -c user.name=ci -c user.email=ci@invalid -c commit.gpgsign=false -c core.autocrlf=false \
      -c init.defaultBranch=main "$@"
  }

  repo="$work/repo"
  mkdir -p "$repo"
  cd "$repo"
  g init -q
  mkdir -p docs apps/mobile .github/ci
  echo base > README.md
  echo base > docs/a.md
  echo base > apps/mobile/old.kt
  g add README.md docs/a.md apps/mobile/old.kt
  g commit -q -m base
  base="$(g rev-parse HEAD)"

  # change <branch> <command>: branch from base, run the command, commit everything but .github/ci/changes.sh.
  change() {
    local branch="$1"
    shift
    g checkout -q -b "$branch" "$base"
    "$@"
    g add -A -- . ':(exclude).github/ci/changes.sh'
    g commit -q --allow-empty -m "$branch"
    g rev-parse HEAD
  }
  write() {
    local path
    for path in "$@"; do
      mkdir -p "$(dirname "$path")"
      echo "$path" > "$path"
    done
  }

  use_classifier() { cp "$ci_dir/changes.sh" .github/ci/changes.sh; }
  use_stub() { printf '#!/usr/bin/env bash\n%s\n' "$1" > .github/ci/changes.sh; }
  use_classifier

  # guard <map> <event> <base> <head> [output-file]: prints "<status>:<selected>".
  guard() {
    local map="$1" event="$2" base_sha="$3" head_sha="$4" out="${5:-$work/github-output}"
    if [[ -z "${5-}" ]]; then : > "$out"; fi
    local status=0
    EVENT="$event" BASE_SHA="$base_sha" HEAD_SHA="$head_sha" MAP="$map" \
      PATHS_FILE="$work/changed-paths" GITHUB_OUTPUT="$out" \
      bash "$work/guard-$map.sh" > "$work/guard.log" 2>&1 || status=$?
    local selected=''
    if [[ -f "$out" ]]; then selected="$(sed -n 's/^selected=//p' "$out" | tr '\n' ' ')"; fi
    echo "$status:${selected% }"
  }
  # scenario <name> <android> <backend> <head>
  scenario() {
    check "$1 [android guard]" "0:$2" "$(guard android pull_request "$base" "$4")"
    check "$1 [backend guard]" "0:$3" "$(guard backend pull_request "$base" "$4")"
  }

  h="$(change docs write docs/b.md README.md AGENTS.md)"
  scenario 'S1 docs only' false false "$h"
  h="$(change mobile write apps/mobile/composeApp/A.kt)"
  scenario 'S2 Android only' true false "$h"
  h="$(change backend write apps/backend/src/index.ts pnpm-lock.yaml)"
  scenario 'S3 backend and lockfile' false true "$h"
  h="$(change tools write tools/boundaries/check.ts .npmrc .node-version)"
  scenario 'S3 tools, .npmrc and .node-version' false true "$h"
  h="$(change contracts write packages/contracts/openapi/openapi.yaml)"
  scenario 'S4 shared contracts' true true "$h"
  h="$(change infra write infrastructure/compose.yaml)"
  scenario 'S5 infrastructure' false true "$h"
  h="$(change attributes write .gitattributes)"
  scenario 'S5 .gitattributes' true false "$h"
  write_gitignore() { echo 'build/' > .gitignore; }
  h="$(change gitignore write_gitignore)"
  check 'S5 root .gitignore branch has a non-empty diff' .gitignore "$(g diff --name-only "$base" "$h")"
  scenario 'S5 root .gitignore' true true "$h"
  h="$(change android-workflow write .github/workflows/android-ci.yml)"
  scenario 'S5 android-ci.yml selects both through the guard' true true "$h"
  h="$(change backend-workflow write .github/workflows/backend-ci.yml)"
  scenario 'S5 backend-ci.yml selects both through the guard' true true "$h"
  h="$(change deploy-workflow write .github/workflows/deploy-staging.yml)"
  scenario 'S5 deploy-staging.yml selects both through the guard' true true "$h"
  h="$(change codeowners write .github/CODEOWNERS)"
  scenario 'S5 .github/CODEOWNERS selects both through the guard' true true "$h"
  h="$(change ci-scripts write .github/ci/other.sh)"
  scenario 'S5 .github/ci/ selects both' true true "$h"
  h="$(change mixed write docs/c.md apps/mobile/B.kt infrastructure/x.yaml)"
  scenario 'S6 mixed docs, mobile and infrastructure' true true "$h"
  rename_out() { mkdir -p docs/moved && g mv apps/mobile/old.kt docs/moved/old.kt; }
  h="$(change rename rename_out)"
  scenario 'edge rename out of apps/mobile selects Android' true false "$h"
  h="$(change lookalike write apps/mobilex/A.kt)"
  scenario 'edge apps/mobilex is not apps/mobile' false false "$h"
  h="$(change unicode write $'apps/mobile/\xc3\xbc dir/\xc3\xa4 b.kt')"
  scenario 'edge space and unicode under apps/mobile' true false "$h"
  h="$(change unicode-docs write $'docs/a b \xc3\xbc.md')"
  scenario 'edge space and unicode under docs' false false "$h"
  h="$(change empty true)"
  scenario 'edge empty diff selects everything' true true "$h"

  # The diff starts at the merge base: changes made on main after branching do not count.
  g checkout -q -b advanced "$base"
  write apps/mobile/later.kt
  g add -A -- . ':(exclude).github/ci/changes.sh'
  g commit -q -m 'main moves on'
  moved_base="$(g rev-parse HEAD)"
  h="$(change docs-after write docs/d.md)"
  check 'S1 docs-only branch after main moved [android guard]' '0:false' \
    "$(guard android pull_request "$moved_base" "$h")"

  for event in push workflow_dispatch; do
    check "edge $event selects everything [android guard]" '0:true' "$(guard android "$event" '' '')"
    check "edge $event selects everything [backend guard]" '0:true' "$(guard backend "$event" '' '')"
  done

  docs_head="$(g rev-parse docs)"
  blob="$(echo blob | g hash-object -w --stdin)"
  tree="$(g rev-parse "$base^{tree}")"
  missing=0123456789abcdef0123456789abcdef01234567
  g checkout -q --orphan unrelated
  g rm -q -r --cached . > /dev/null
  write unrelated.md
  g add unrelated.md
  g commit -q -m unrelated
  unrelated="$(g rev-parse HEAD)"
  g checkout -q -f docs

  failing() {
    local result
    result="$(guard "$@")"
    # Failure means a non-zero exit and no selection written.
    [[ "$result" != 0:* && "$result" == *: ]] && echo failed || echo "$result"
  }
  for map in android backend; do
    check "S7 unknown event fails [$map]" failed "$(failing $map pull_request_target "$base" "$docs_head")"
    check "S7 empty event fails [$map]" failed "$(failing $map '' "$base" "$docs_head")"
    check "S7 missing base SHA fails [$map]" failed "$(failing $map pull_request '' "$docs_head")"
    check "S7 missing head SHA fails [$map]" failed "$(failing $map pull_request "$base" '')"
    check "S7 unknown base SHA fails [$map]" failed "$(failing $map pull_request "$missing" "$docs_head")"
    check "S7 unknown head SHA fails [$map]" failed "$(failing $map pull_request "$base" "$missing")"
    check "S7 blob as head fails [$map]" failed "$(failing $map pull_request "$base" "$blob")"
    check "S7 tree as base fails [$map]" failed "$(failing $map pull_request "$tree" "$docs_head")"
    check "S7 git failure (no merge base) fails [$map]" failed "$(failing $map pull_request "$base" "$unrelated")"
    check "S7 unwritable output fails [$map]" failed \
      "$(failing $map pull_request "$base" "$docs_head" "$work/no-such-directory/output")"
  done
  mkdir -p "$work/not-a-repo/.github/ci"
  cp "$ci_dir/changes.sh" "$work/not-a-repo/.github/ci/changes.sh"
  check 'S7 git failure (not a repository) fails' failed \
    "$(cd "$work/not-a-repo" && GIT_CEILING_DIRECTORIES="$work" failing android pull_request "$base" "$docs_head")"

  section 'M1: the inline guard does not trust the classifier'
  codeowners_head="$(g rev-parse codeowners)"
  ci_head="$(g rev-parse ci-scripts)"
  for map in android backend; do
    use_stub 'echo false'
    check "S5 stub false + .github/CODEOWNERS still selects [$map]" '0:true' \
      "$(guard $map pull_request "$base" "$codeowners_head")"
    check "S5 stub false + .github/ci change still selects [$map]" '0:true' \
      "$(guard $map pull_request "$base" "$ci_head")"
    check "S1 stub false + docs only stays unselected (stub is used) [$map]" '0:false' \
      "$(guard $map pull_request "$base" "$docs_head")"
    check "edge stub false + push still selects [$map]" '0:true' "$(guard $map push '' '')"
    use_stub 'exit 1'
    check "S7 classifier exits 1 fails [$map]" failed "$(failing $map pull_request "$base" "$codeowners_head")"
    check "S7 classifier exits 1 on push fails [$map]" failed "$(failing $map push '' '')"
    use_stub 'echo true; exit 1'
    check "S7 classifier prints true and exits 1 fails [$map]" failed "$(failing $map pull_request "$base" "$docs_head")"
    use_stub 'echo maybe'
    check "S7 classifier prints garbage fails [$map]" failed "$(failing $map pull_request "$base" "$docs_head")"
    use_stub ':'
    check "S7 classifier prints nothing fails [$map]" failed "$(failing $map pull_request "$base" "$docs_head")"
    use_stub 'echo true; echo true'
    check "S7 classifier prints two lines fails [$map]" failed "$(failing $map pull_request "$base" "$docs_head")"
    rm -f .github/ci/changes.sh
    check "S7 classifier missing fails [$map]" failed "$(failing $map push '' '')"
    use_classifier
  done
  cd "$repo_root"

  # -------------------------------------------------------------------------------------------
  section 'mobile-boundary.sh against the shared mobile-* boundary cases'

  cases_dir="$tests_dir/fixtures/boundary-cases"
  violations=0
  cleans=0
  for case_dir in "$cases_dir"/mobile-*/; do
    case_dir="${case_dir%/}"
    name="$(basename "$case_dir")"
    expect="$(tr -d '\r' < "$case_dir/expect")"
    case "$expect" in
      violation) expected_status=1; violations=$((violations + 1)) ;;
      clean) expected_status=0; cleans=$((cleans + 1)) ;;
      *) record_fail "$name: expect file must hold 'violation' or 'clean'"; continue ;;
    esac
    case_repo="$work/case-$name"
    mkdir -p "$case_repo"
    cp -R "$case_dir/." "$case_repo/"
    rm "$case_repo/expect"
    (cd "$case_repo" && g init -q && g add -A)
    status=0
    bash "$ci_dir/mobile-boundary.sh" "$case_repo" > "$work/boundary.log" 2>&1 || status=$?
    check "boundary case $name ($expect)" "$expected_status" "$status"
  done
  check 'boundary cases include violations' true "$([[ $violations -gt 0 ]] && echo true || echo false)"
  check 'boundary cases include clean cases' true "$([[ $cleans -gt 0 ]] && echo true || echo false)"

  empty_repo="$work/empty-repo"
  mkdir -p "$empty_repo/docs"
  echo x > "$empty_repo/docs/a.md"
  (cd "$empty_repo" && g init -q && g add -A)
  status=0
  bash "$ci_dir/mobile-boundary.sh" "$empty_repo" > /dev/null 2>&1 || status=$?
  check 'S7 mobile guard refuses an empty scan (exit 2)' 2 "$status"
  status=0
  bash "$ci_dir/mobile-boundary.sh" "$empty_repo/docs" > /dev/null 2>&1 || status=$?
  check 'mobile guard refuses a subdirectory (exit 2)' 2 "$status"
  mkdir -p "$work/plain"
  status=0
  (cd "$work/plain" && GIT_CEILING_DIRECTORIES="$work" bash "$ci_dir/mobile-boundary.sh") > /dev/null 2>&1 || status=$?
  check 'mobile guard refuses a directory outside git (exit 2)' 2 "$status"

  # -------------------------------------------------------------------------------------------
  # shellcheck source=staging-release.sh
  source "$tests_dir/staging-release.sh"
fi

# ---------------------------------------------------------------------------------------------
echo
echo 'Scenario coverage (simulated with fixtures, not observed on GitHub):'
for tag in S1 S2 S3 S4 S5 S6 S7 S8; do
  echo "  $tag: ${tally[$tag]:-0} passing case(s)"
done
mode=full
if [[ "$quick" == true ]]; then mode=quick; fi
echo "CI script tests ($mode): $passed passed, $failed failed."
if ((failed > 0)); then
  exit 1
fi
