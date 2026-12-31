#!/usr/bin/env bash
# Disposable GitHub runner only. Neither external network belongs to Compose.
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "$1" == 127.0.0.1:5000/dayflow-shared@sha256:* ]]
root="$PWD/infrastructure/shared-staging"
for f in "$root"/bin/*.sh; do bash -n "$f"; done
cmp "$root/VERSION" infrastructure/staging/VERSION
cmp "$root/schema-compat.txt" infrastructure/staging/schema-compat.txt
work="$(mktemp -d)"
export DAYFLOW_HOST_ENV="$work/host.env" PATH="$work:$PATH"
cat > "$DAYFLOW_HOST_ENV" <<EOF
DAYFLOW_REGION=us-east-1
DAYFLOW_PARAMETER_PREFIX=/dayflow/staging
DAYFLOW_ALERT_TOPIC_ARN=arn:aws:sns:us-east-1:123456789012:test
DAYFLOW_AWS_LOGS=off
DAYFLOW_LOG_GROUP=/dayflow/staging/backend
DAYFLOW_BACKEND_REPOSITORY=127.0.0.1:5000/dayflow-shared
DAYFLOW_STATE_DIR=$work/state
DAYFLOW_RUNTIME_DIR=$work/runtime
DAYFLOW_SMTP_HOST=smtp.gmail.com
DAYFLOW_PROXY_NETWORK=ci-shared-proxy
DAYFLOW_PROXY_ADDRESS=172.29.231.2
DAYFLOW_ENTRYPOINT=websecure
DAYFLOW_RESOLVER=acme
DAYFLOW_DB_NETWORK=ci-shared-db
DAYFLOW_DB_ADDRESS=172.29.230.2
DAYFLOW_API_ADDRESS=172.29.230.3
DAYFLOW_MIGRATE_ADDRESS=172.29.230.4
DAYFLOW_PURGE_ADDRESS=172.29.230.5
EOF
cat > "$work/aws" <<'EOF'
#!/usr/bin/env bash
set -eu
case "$1 $2" in
  'ssm get-parameters-by-path')
    for f in "$(dirname "$0")"/params/*; do printf '/dayflow/staging/%s\t%s\n' "${f##*/}" "$(< "$f")"; done ;;
  'cloudwatch put-metric-data'|'sns publish') ;;
  *) exit 1 ;;
esac
EOF
chmod 700 "$work/aws"
mkdir "$work/params"
for key in runtime-password migrator-password auth-secret; do openssl rand -hex 32 > "$work/params/$key"; done
for key in smtp-user smtp-from registration-emails; do echo sender@example.invalid > "$work/params/$key"; done
openssl rand -hex 8 > "$work/params/smtp-password"
run() { bash "$root/bin/$1.sh" "${@:2}"; }
cp "$work/params/runtime-password" "$work/params/migrator-password"
if run render-config; then exit 1; fi
[[ ! -e "$work/runtime/backend.env" ]]
openssl rand -hex 32 > "$work/params/migrator-password"
run render-config
grep -q '^DATABASE_URL=postgresql://dayflow_runtime:' "$work/runtime/backend.env"
grep -q '^DATABASE_URL=postgresql://dayflow_migrator:' "$work/runtime/migrate.env"
[[ "$(wc -l < "$work/runtime/migrate.env")" == 1 ]]
if grep -qFf "$work/params/migrator-password" "$work/runtime/backend.env"; then exit 1; fi
# Use the repository's pinned upstream PostgreSQL image without any init hooks.
pg="$(awk '/^FROM postgres:/ {print $2}' infrastructure/staging/postgres.Dockerfile)"
docker network create --internal --subnet 172.29.230.0/28 ci-shared-db
docker network create --subnet 172.29.231.0/28 --ip-range 172.29.231.8/29 ci-shared-proxy
docker run -d --name traefik --network ci-shared-proxy --ip 172.29.231.2 --entrypoint sleep "$pg" 1800
db="$(docker run -d --name postgres --network ci-shared-db --ip 172.29.230.2 -e POSTGRES_PASSWORD="$(openssl rand -hex 24)" "$pg")"
psql() { docker exec -i "$db" psql -XAtq -v ON_ERROR_STOP=1 -U postgres "$@"; }
for i in {1..60}; do
  if docker exec "$db" pg_isready -h 127.0.0.1 -U postgres >/dev/null; then break; fi
  sleep 1
done
psql <<< 'CREATE DATABASE neighbour;'
psql -d neighbour <<< 'CREATE TABLE sentinel(i int); INSERT INTO sentinel VALUES (42);'
psql < "$root/postgres/bootstrap.sql"
sed -e 's/<api-db-ip>/172.29.230.3/g' -e 's/<migration-db-ip>/172.29.230.4/g' -e 's/<purge-db-ip>/172.29.230.5/g' \
  "$root/postgres/pg_hba.conf.example" | docker exec -i -u postgres "$db" bash -ec 'cat - "$PGDATA/pg_hba.conf" > "$PGDATA/hba.new"; mv "$PGDATA/hba.new" "$PGDATA/pg_hba.conf"; pg_ctl reload'
psql <<EOF
ALTER ROLE dayflow_migrator LOGIN PASSWORD '$(< "$work/params/migrator-password")';
ALTER ROLE dayflow_runtime LOGIN PASSWORD '$(< "$work/params/runtime-password")';
EOF
# Block the runner's real metadata endpoints during the preflight probes.
containers=(DOCKER-USER -d 169.254.169.254 -p tcp -j REJECT --reject-with tcp-reset)
host=(OUTPUT -d 169.254.169.254 -p tcp -m owner --uid-owner nobody -j REJECT --reject-with tcp-reset)
iptables -w 10 -I "${containers[@]}"
iptables -w 10 -I "${host[@]}"
trap 'iptables -w 10 -D "${containers[@]}"; iptables -w 10 -D "${host[@]}"' EXIT
run deploy "$1" "$2" --first-install
run deploy "$1" "$2"
run check
run purge
run stack stop
run stack start
run check
[[ "$(psql -d dayflow <<< "SELECT has_table_privilege('dayflow_runtime','_prisma_migrations','SELECT') OR has_schema_privilege('dayflow_runtime','public','CREATE')")" == f ]]
[[ "$(psql -d dayflow <<< "SELECT count(*) FROM pg_tables WHERE schemaname='public' AND has_table_privilege('dayflow_runtime',tablename,'INSERT')")" == 24 ]]
run stack close
if run stack start; then exit 1; fi
[[ "$(psql -d neighbour <<< 'SELECT i FROM sentinel')" == 42 ]]
[[ "$(docker inspect -f '{{.RestartCount}}' "$db")" == 0 ]]
docker rm -fv "$db" traefik
docker network rm ci-shared-db ci-shared-proxy
rm -rf -- "$work"
