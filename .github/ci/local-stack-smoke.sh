#!/usr/bin/env bash
# Local stack smoke test (CI job "Local stack smoke", AC-BE2): runs the commands documented in
# infrastructure/local/README.md from the repository root and probes the result.
#
# Usage: bash .github/ci/local-stack-smoke.sh   (from any directory; needs Docker with Compose v2,
#        curl, and an installed workspace: pnpm install --frozen-lockfile)
#
# 1. docker compose up -d --wait; copy apps/backend/.env.example to .env; db:migrate; build;
#    start the backend in the background.
# 2. Expect /health/live 200 and /health/ready 200, and Mailpit /readyz 200.
# 3. Stop postgres; expect /health/ready 503 with application/problem+json.
# 4. Canary: the backend log must not contain the DATABASE_URL password, read from
#    apps/backend/.env.example (no literal here). The redaction unit tests are the evidence.
# The exit trap stops the backend, prints the last 100 lines of the backend log (on failure only),
# prints `docker compose logs`, runs `down -v` and removes the apps/backend/.env it created. It
# deletes the stack's volume, so it refuses to run unless CI=true, and it never overwrites an
# existing apps/backend/.env.
set -euo pipefail

if [[ "${CI:-}" != true ]]; then
  echo 'local-stack-smoke: refusing to run outside CI (CI=true); it deletes the dayflow-local volume.' >&2
  exit 2
fi

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$repo_root"

compose=(docker compose -f infrastructure/local/compose.yaml)
env_example=apps/backend/.env.example
backend_url=http://127.0.0.1:3000
mailpit_url=http://127.0.0.1:8025

if [[ -e apps/backend/.env ]]; then
  echo 'local-stack-smoke: apps/backend/.env already exists; refusing to overwrite it.' >&2
  exit 2
fi

# The password is taken from the documented example, never written here.
database_url="$(sed -n 's/^DATABASE_URL=//p' "$env_example" | tr -d '\r')"
userinfo="${database_url#*://}"
userinfo="${userinfo%%@*}"
password="${userinfo#*:}"
if [[ -z "$database_url" || "$userinfo" == "$database_url" || "$password" == "$userinfo" || -z "$password" ]]; then
  echo "local-stack-smoke: could not read the DATABASE_URL password from $env_example." >&2
  exit 1
fi

work="$(mktemp -d)"
backend_log="$work/backend.log"
backend_pid=''
created_env=false

cleanup() {
  local status=$?
  set +e
  if [[ -n "$backend_pid" ]]; then
    kill -TERM -- "-$backend_pid" 2> /dev/null || kill -TERM "$backend_pid" 2> /dev/null
    wait "$backend_pid" 2> /dev/null
  fi
  # On failure only: the backend's own output (JSON logs through the redacting logger).
  if [[ "$status" -ne 0 && -s "$backend_log" ]]; then
    echo '::group::Backend log (last 100 lines, printed on failure only)'
    tail -n 100 "$backend_log"
    echo '::endgroup::'
  fi
  echo '== docker compose logs'
  "${compose[@]}" logs --no-color --timestamps
  echo '== docker compose down -v'
  "${compose[@]}" down -v --remove-orphans
  # Only the .env this script copied; a pre-existing file makes the script stop before copying.
  if [[ "$created_env" == true ]]; then rm -f apps/backend/.env; fi
  rm -rf "$work"
  exit "$status"
}
trap cleanup EXIT

fail() {
  echo "local-stack-smoke: FAIL: $1" >&2
  exit 1
}

# probe <url>: prints "<status> <content-type>" and keeps the body in $work/body.
probe() {
  curl -sS --max-time 10 -o "$work/body" -w '%{http_code} %{content_type}' "$1" 2> "$work/curl.err" || echo "000 -"
}

# expect_status <label> <url> <status> [<content-type>]: retries for up to 60 s.
expect_status() {
  local label="$1" url="$2" status="$3" type="${4-}" result=''
  for _ in $(seq 1 60); do
    result="$(probe "$url")"
    if [[ "${result%% *}" == "$status" && ( -z "$type" || "${result#* }" == "$type"* ) ]]; then
      echo "ok: $label -> $result"
      return 0
    fi
    if [[ -n "$backend_pid" ]] && ! kill -0 "$backend_pid" 2> /dev/null; then
      fail "$label: the backend process exited"
    fi
    sleep 1
  done
  echo "last response body:" >&2
  cat "$work/body" >&2 2> /dev/null || true
  fail "$label: expected $status${type:+ $type}, got $result"
}

echo '== docker compose up -d --wait'
"${compose[@]}" up -d --wait

echo "== cp $env_example apps/backend/.env"
cp "$env_example" apps/backend/.env
created_env=true

echo '== pnpm --dir apps/backend run db:migrate'
pnpm --dir apps/backend run db:migrate

echo '== pnpm --dir apps/backend run build'
pnpm --dir apps/backend run build

echo '== pnpm --dir apps/backend run start (background)'
# A new session, so the whole process group (pnpm and node) is stopped at the end.
setsid pnpm --dir apps/backend run start > "$backend_log" 2>&1 &
backend_pid=$!

expect_status 'GET /health/live' "$backend_url/health/live" 200 application/json
expect_status 'GET /health/ready (database up)' "$backend_url/health/ready" 200 application/json
expect_status 'Mailpit GET /readyz' "$mailpit_url/readyz" 200

echo '== docker compose stop postgres'
"${compose[@]}" stop postgres
expect_status 'GET /health/ready (database stopped)' "$backend_url/health/ready" 503 application/problem+json
grep -q -E '"code"[[:space:]]*:[[:space:]]*"not_ready"' "$work/body" || fail 'the 503 problem has no "code": "not_ready"'

# Canary only: redaction is proven by the backend's unit tests.
if grep -q -F -- "$password" "$backend_log"; then
  fail 'the backend log contains the DATABASE_URL password from .env.example'
fi
echo 'ok: the backend log does not contain the DATABASE_URL password (canary)'

echo 'local-stack-smoke: passed'
