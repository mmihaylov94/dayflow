#!/usr/bin/env bash
# Run only on a disposable GitHub runner after building the backend.
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true ]]
root="$PWD/infrastructure/shared-staging"
export DAYFLOW_IMAGE=dayflow-ci-backend:1
export API_IP=172.29.230.3 MIGRATE_IP=172.29.230.4 TRAEFIK_IP=172.29.231.2
export TRAEFIK_ENTRYPOINT=websecure TRAEFIK_RESOLVER=acme
export SMTP_USER=sender@example.invalid REGISTRATION_EMAILS=invitee@example.invalid
export GOOGLE_WEB_CLIENT_ID=123-example.apps.googleusercontent.com
export AUTH_SECRET RUNTIME_PASSWORD MIGRATOR_PASSWORD SMTP_PASSWORD
AUTH_SECRET="$(openssl rand -hex 32)"
RUNTIME_PASSWORD="$(openssl rand -hex 32)"
MIGRATOR_PASSWORD="$(openssl rand -hex 32)"
SMTP_PASSWORD="$(openssl rand -hex 8)"
# Use the repository's pinned upstream PostgreSQL image without any init hooks.
pg="$(awk '/^FROM postgres:/ {print $2}' infrastructure/staging/postgres.Dockerfile)"
docker network create --internal --subnet 172.29.230.0/28 dayflow-db
docker network create --subnet 172.29.231.0/28 --ip-range 172.29.231.8/29 dayflow-proxy

db="$(docker run -d --name postgres --network dayflow-db --ip 172.29.230.2 -e POSTGRES_PASSWORD="$(openssl rand -hex 24)" "$pg")"
psql() { docker exec -i "$db" psql -XAtq -v ON_ERROR_STOP=1 -U postgres "$@"; }
for i in {1..60}; do
  if docker exec "$db" pg_isready -h 127.0.0.1 -U postgres >/dev/null; then break; fi
  sleep 1
done
psql <<< 'CREATE DATABASE neighbour;'
psql -d neighbour <<< 'CREATE TABLE sentinel(i int); INSERT INTO sentinel VALUES (42);'
psql < "$root/postgres/bootstrap.sql"
sed -e 's/<api-db-ip>/172.29.230.3/g' -e 's/<migration-db-ip>/172.29.230.4/g' \
  "$root/postgres/pg_hba.conf.example" | docker exec -i -u postgres "$db" bash -ec 'cat - "$PGDATA/pg_hba.conf" > "$PGDATA/hba.new"; mv "$PGDATA/hba.new" "$PGDATA/pg_hba.conf"; pg_ctl reload'
psql <<EOF
ALTER ROLE dayflow_migrator LOGIN PASSWORD '$MIGRATOR_PASSWORD';
ALTER ROLE dayflow_runtime LOGIN PASSWORD '$RUNTIME_PASSWORD';
EOF
dc() { docker compose -f "$root/compose.yaml" "$@"; }
dc up -d --wait --wait-timeout 180
dc exec -T backend node dist/purge.js
dc down
dc up -d --wait --wait-timeout 180
[[ "$(psql -d dayflow <<< "SELECT has_table_privilege('dayflow_runtime','_prisma_migrations','SELECT') OR has_schema_privilege('dayflow_runtime','public','CREATE')")" == f ]]
[[ "$(psql -d dayflow <<< "SELECT count(*) FROM pg_tables WHERE schemaname='public' AND has_table_privilege('dayflow_runtime',format('%I.%I',schemaname,tablename),'INSERT')")" == 24 ]]
dc down
[[ "$(psql -d neighbour <<< 'SELECT i FROM sentinel')" == 42 ]]
[[ "$(docker inspect -f '{{.RestartCount}}' "$db")" == 0 ]]
docker rm -fv "$db"
docker network rm dayflow-db dayflow-proxy
