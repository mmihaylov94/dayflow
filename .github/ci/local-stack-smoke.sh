#!/usr/bin/env bash
# Local stack smoke test (CI job "Local stack smoke", AC-BE2): runs the commands documented in
# infrastructure/local/README.md from the repository root and probes the result.
#
# Usage: bash .github/ci/local-stack-smoke.sh   (from any directory; needs Docker with Compose v2,
#        curl, and an installed workspace: pnpm install --frozen-lockfile)
#
# 1. docker compose up -d --wait; DATABASE_URL comes from
#    `node tools/infra/check-local.ts --compose-database-url` (built from compose.yaml, captured
#    without echoing it) and is exported, so db:migrate, build and start use it. No .env is
#    created or read: the script refuses to run when apps/backend/.env exists.
# 2. Start the backend in the background; expect /health/live 200 and /health/ready 200, and
#    Mailpit /readyz 200.
# 3. Stop postgres; expect /health/ready 503 with application/problem+json.
# 4. Canary: the backend log must not contain the password from that URL (no literal here). The
#    redaction unit tests are the evidence.
# The exit trap stops the backend, prints the last 100 lines of the backend log (on failure only),
# prints `docker compose logs` and runs `down -v`. It deletes the stack's volume, so the script
# refuses to run unless CI=true.
set -euo pipefail

if [[ "${CI:-}" != true ]]; then
  echo 'local-stack-smoke: refusing to run outside CI (CI=true); it deletes the dayflow-local volume.' >&2
  exit 2
fi

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$repo_root"

compose=(docker compose -f infrastructure/local/compose.yaml)
backend_url=http://127.0.0.1:3000
mailpit_url=http://127.0.0.1:8025

if [[ -e apps/backend/.env ]]; then
  # db:migrate and start would also read it; the smoke must use only the Compose database.
  echo 'local-stack-smoke: apps/backend/.env exists; refusing to run (it must not be read).' >&2
  exit 2
fi

# The Compose database URL, built from compose.yaml; never echoed. Exported, so db:migrate, build
# and start use it; the backend's defaults (127.0.0.1:3000) apply to HOST and PORT.
database_url="$(node tools/infra/check-local.ts --compose-database-url)"
export DATABASE_URL="$database_url"
AUTH_SECRET="$(node -p "require('node:crypto').randomBytes(32).toString('hex')")"
export AUTH_SECRET
export REGISTRATION_EMAILS=smoke@example.invalid SMTP_HOST=127.0.0.1 SMTP_PORT=1025
export SMTP_SECURITY=plain SMTP_FROM=dayflow@example.invalid
password="$(node -e 'process.stdout.write(decodeURIComponent(new URL(process.env.DATABASE_URL).password))')"
if [[ -z "$password" ]]; then
  echo 'local-stack-smoke: the Compose database URL has no password.' >&2
  exit 1
fi

work="$(mktemp -d)"
backend_log="$work/backend.log"
backend_pid=''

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

node .github/ci/mailpit-smoke.mjs

echo '== docker compose stop postgres'
"${compose[@]}" stop postgres
expect_status 'GET /health/ready (database stopped)' "$backend_url/health/ready" 503 application/problem+json
grep -q -E '"code"[[:space:]]*:[[:space:]]*"not_ready"' "$work/body" || fail 'the 503 problem has no "code": "not_ready"'

# Canary only: redaction is proven by the backend's unit tests.
if grep -q -F -- "$password" "$backend_log"; then
  fail 'the backend log contains the DATABASE_URL password'
fi
echo 'ok: the backend log does not contain the DATABASE_URL password (canary)'

echo 'local-stack-smoke: passed'
