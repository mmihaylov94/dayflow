#!/usr/bin/env bash
# CI job "Staging stack rehearsal": the staging stack on a simulated host (staging-lib.sh).
#
# Usage: bash .github/ci/staging-stack.sh   (Linux runner with Docker, sudo and systemd; CI=true)
#
# It builds both images, installs a first release with the real scripts, and checks the network
# boundary, the proxy in both variants, mail over STARTTLS with its failure cases, the purge,
# releases that fail, breaking migrations with a maintenance that fails and is repaired, migrations
# that do not finish, restarts of the Docker daemon and the shutdown. Last, no log may hold a
# secret. staging-recovery.sh does the same for backups and restores.
source "$(dirname "${BASH_SOURCE[0]}")/staging-lib.sh"

in_postgres_image() { docker run --rm --read-only --cap-drop ALL "$@"; }
connection='host=172.30.240.2 user=dayflow dbname=dayflow connect_timeout=5'
ready() { client expect GET /health/ready 200; }

# ------------------------------------------------------------------------------------------------
step 'Images: build'
build_images
step 'Shared staging: release against an independently owned PostgreSQL 18 database'
shared_image="$(publish dayflow-ci-backend:1 127.0.0.1:5000/dayflow-shared 1)"
sudo env GITHUB_ACTIONS="$GITHUB_ACTIONS" bash .github/ci/shared-staging.sh "$shared_image" "$(revision 1)"
# Release 2 is the same code; 3 never starts; 4 brings a migration; 5 brings another one and never
# starts; 6 is 5 repaired; 7 brings a migration that fails in its SQL; 8 is 7 repaired.
derive() { docker build --quiet --tag "dayflow-ci-backend:$1" - > /dev/null; }
derive 2 << EOF
FROM dayflow-ci-backend:1
LABEL org.opencontainers.image.revision=$(revision 2)
EOF
derive 3 << EOF
FROM dayflow-ci-backend:1
LABEL org.opencontainers.image.revision=$(revision 3)
CMD ["node", "-e", "process.exit(1)"]
EOF
derive 4 << EOF
FROM dayflow-ci-backend:1
LABEL org.opencontainers.image.revision=$(revision 4)
USER root
RUN mkdir prisma/migrations/20990101000000_ci_breaking && echo 'CREATE TABLE ci_breaking (id integer);' > prisma/migrations/20990101000000_ci_breaking/migration.sql
USER node
EOF
derive 5 << EOF
FROM dayflow-ci-backend:4
LABEL org.opencontainers.image.revision=$(revision 5)
USER root
RUN mkdir prisma/migrations/20990102000000_ci_second && echo 'CREATE TABLE ci_second (id integer);' > prisma/migrations/20990102000000_ci_second/migration.sql
USER node
CMD ["node", "-e", "process.exit(1)"]
EOF
derive 6 << EOF
FROM dayflow-ci-backend:5
LABEL org.opencontainers.image.revision=$(revision 6)
CMD ["node", "dist/main.js"]
EOF
third=20990103000000_ci_third
derive 7 << EOF
FROM dayflow-ci-backend:6
LABEL org.opencontainers.image.revision=$(revision 7)
USER root
RUN mkdir prisma/migrations/$third && printf 'BEGIN;\nCREATE TABLE ci_third (id integer NOT NULL, CONSTRAINT ci_third_pkey PRIMARY KEY (id));\nSELECT 1 / 0;\nCOMMIT;\n' > prisma/migrations/$third/migration.sql
RUN printf '\nmodel ci_third {\n  id Int @id\n}\n' >> prisma/schema.prisma
USER node
EOF
derive 8 << EOF
FROM dayflow-ci-backend:7
LABEL org.opencontainers.image.revision=$(revision 8)
USER root
RUN sed -i '/^SELECT 1/d' prisma/migrations/$third/migration.sql
USER node
EOF

step 'Images: one backend image, unprivileged, without test tools or secrets (B2)'
[[ "$(docker run --rm --network none dayflow-ci-backend:1 id -u)" == 1000 ]] || fail 'the backend image does not run as node'
if docker run --rm --network none dayflow-ci-backend:1 touch /app/apps/backend/dist/x 2> /dev/null; then fail 'the runtime user can change the code'; fi
found="$(docker run --rm --network none dayflow-ci-backend:1 sh -c '
  ls /app/node_modules/.pnpm | grep -E "^(eslint|typescript|testcontainers|@testcontainers|@redocly|@nestjs.testing)" || true
  find /app -name ".env*" -not -path "*/node_modules/*"
  for path in test dist-test src; do [ ! -e "/app/apps/backend/$path" ] || echo "apps/backend/$path"; done')"
[[ -z "$found" ]] || fail "the backend image holds: $(tr '\n' ' ' <<< "$found")"
ok 'the image holds neither test tools nor .env files nor sources'
docker run --rm --network none --entrypoint pgbackrest dayflow-ci-postgres:1 version

step 'Host: install the bundle, the settings and the test services'
install_host

step 'Preflight: containers that reach instance credentials stop everything'
POSTGRES_IMAGE="$(publish dayflow-ci-postgres:1 127.0.0.1:5000/dayflow-staging-postgres 1)"
setting POSTGRES_IMAGE "$POSTGRES_IMAGE"
docker network create --subnet 172.30.246.0/28 dayflow-egress > /dev/null
start_metadata "$(docker network inspect bridge --format '{{(index .IPAM.Config 0).Subnet}}')" 172.30.246.0/28
host_fails 'on the network bridge can reach the instance metadata service' preflight.sh --first-install

step 'Preflight: the firewall rule of README.md is what keeps containers out'
metadata_rule -I -i docker0
host_fails 'on the network dayflow-egress can reach the instance metadata service' preflight.sh --first-install
metadata_rule -D -i docker0
metadata_rule -I

step 'Programs on the host: the rule by user of README.md lets only root through, and the preflight wants it'
sudo ip rule add to 169.254.169.254/32 iif lo lookup 4200 priority 100
reaches() { sudo -u "$1" curl -s -o /dev/null --max-time 5 http://169.254.169.254/latest/meta-data/; }
reaches nobody || fail 'an ordinary user does not reach the simulated service, so this step would prove nothing'
host_fails 'programs on this host that are not root can reach the instance metadata service' preflight.sh --first-install
sudo systemctl enable --now dayflow-metadata.service > /dev/null 2>&1 || fail 'the unit did not start'
if reaches nobody; then fail 'an ordinary user still reaches the service'; fi
reaches root || fail 'root no longer reaches the service'
host_ok preflight.sh --first-install
sudo systemctl disable --now dayflow-metadata.service > /dev/null 2>&1 || fail 'the unit did not stop'
reaches nobody || fail 'the rule stayed after the unit had stopped'
sudo ip rule del to 169.254.169.254/32 iif lo lookup 4200 priority 100
# It stays on from here, as on the real host.
sudo systemctl enable --now dayflow-metadata.service > /dev/null 2>&1 || fail 'the unit did not start again'
ok 'only root reaches the service'
metadata_rule -D
host_fails 'on the network bridge can reach the instance metadata service' preflight.sh --first-install

step 'Preflight: hop limit 1 passes too, an unclear answer does not'
echo hop-limit > "$work/metadata/mode"
host_ok preflight.sh --first-install
echo failing > "$work/metadata/mode"
host_fails 'no clear answer .*network bridge .*container exit 0, token request: 503, data request: 503' preflight.sh --first-install
stop_metadata
docker network rm dayflow-egress > /dev/null
# From here on the rule keeps containers away from the runner's own service.
metadata_rule -I
host_ok preflight.sh --first-install

step 'Images: only by digest from the registry'
declare -A IMAGES=()
for number in {1..8}; do IMAGES[$number]="$(publish "dayflow-ci-backend:$number" "$BACKEND_REPOSITORY" "$number")"; done
# The proxy test needs one local copy; the releases must come from the registry.
docker tag dayflow-ci-backend:1 dayflow-ci-client:1
docker image rm --force dayflow-ci-backend:{1..8} > /dev/null
for number in {1..8}; do
  if docker image inspect "${IMAGES[$number]}" > /dev/null 2>&1; then fail "release $number is still on the host, so nothing would be pulled"; fi
done
host_fails 'the image must be' deploy.sh "$BACKEND_REPOSITORY:1" "$(revision 1)" --first-install
host_fails 'not built from this revision' deploy.sh "${IMAGES[1]}" "$(revision 2)" --first-install

step 'Configuration: a wrong value stops before anything is written (B5)'
sudo mv /run/dayflow-ci/parameters/smtp-password "$work/smtp-password"
host_fails 'smtp-password \(missing\)' render-config.sh
sudo mv "$work/smtp-password" /run/dayflow-ci/parameters/smtp-password
sudo test ! -e /run/dayflow/backend.env || fail 'a configuration file was written'

step 'First installation'
host_ok deploy.sh "${IMAGES[1]}" "$(revision 1)" --first-install
[[ "$(recorded BACKEND_IMAGE)" == "${IMAGES[1]}" ]] || fail 'the release is not recorded'
client expect GET /health/live 200
ready

step 'Migrations: nothing pending on repeat, no drift (B4)'
live run --rm -T migrate > "$work/migrate" 2>&1 || { sanitize < "$work/migrate"; fail 'the repeated migration failed'; }
grep -q 'No pending migrations to apply' "$work/migrate" || fail 'the repeated migration found pending migrations'
live run --rm -T migrate node node_modules/prisma/build/index.js migrate diff --from-config-datasource --to-schema prisma/schema.prisma --exit-code \
  > "$work/migrate" 2>&1 || { sanitize < "$work/migrate"; fail 'the database differs from the schema'; }
ok 'the schema is complete'

step 'Containers: hardening as declared'
for service in postgres backend; do
  settings="$(docker inspect --format '{{.HostConfig.ReadonlyRootfs}} {{.HostConfig.Privileged}} {{.HostConfig.CapDrop}} {{.HostConfig.SecurityOpt}} {{.Config.User}}' "dayflow-staging-$service-1")"
  [[ "$settings" == "true false [ALL] [no-new-privileges:true] "* && "$settings" != *' ' && "$settings" != *' 0:0' ]] || fail "$service runs with: $settings"
done
ok 'read-only, without capabilities, unprivileged'

step 'PostgreSQL is reachable for the backend and its jobs only (B3)'
[[ "$(docker inspect --format '{{len .HostConfig.PortBindings}}' dayflow-staging-postgres-1)" == 0 ]] || fail 'PostgreSQL publishes a port'
[[ "$(ss -Hltn 'sport = :3180' | awk '{ print $4 }')" == 127.0.0.1:3180 ]] || fail 'the backend listens on more than the loopback'
rejected() {
  local answer
  answer="$(in_postgres_image "$@" --entrypoint psql "$POSTGRES_IMAGE" "$connection" -c 'SELECT 1' 2>&1)" && fail 'a stranger could connect'
  grep -q 'pg_hba.conf rejects connection' <<< "$answer" || fail "expected a rejection by pg_hba.conf, got: $(sanitize <<< "$answer" | tail -n 2)"
}
rejected --network host
ok 'the host is refused'
rejected --network dayflow-private --ip 172.30.240.5
ok 'another container on the private network is refused'
for network in bridge dayflow-edge; do
  status=0
  in_postgres_image --network "$network" --entrypoint pg_isready "$POSTGRES_IMAGE" -h 172.30.240.2 -t 5 > /dev/null || status=$?
  ((status == 2)) || fail "on the network $network pg_isready ended with $status, expected 2 (no answer)"
  ok "unreachable from the network $network"
done
# The private network is internal: a job on it has no way out.
gateway="$(docker network inspect bridge --format '{{(index .IPAM.Config 0).Gateway}}')"
# probe <network>: can a container there reach the S3 test service on the runner?
probe() {
  docker run --rm --network "$1" dayflow-ci-client:1 node -e "const end = (text) => { console.log(text); process.exit(0); };
    require('node:net').connect({ host: '$gateway', port: 8443, timeout: 4000 }).on('connect', () => end('open')).on('timeout', () => end('closed')).on('error', () => end('closed'));"
}
[[ "$(probe dayflow-edge)" == open ]] || fail 'the test service is not reachable at all, so this check would prove nothing'
[[ "$(probe dayflow-private)" == closed ]] || fail 'the private network has a way out'
ok 'the private network has no way out'

step 'Readiness follows the database'
live stop postgres > /dev/null 2>&1
client expect GET /health/ready 503 not_ready
client expect GET /health/live 200
live up -d --wait --wait-timeout 120 postgres > /dev/null 2>&1
ready

# ------------------------------------------------------------------------------------------------
step 'Proxy on the host: the example configuration on a port of the loopback'
# Only the listener differs: port 443 of the runner is not ours and can be taken. The proxy in a
# container (below) runs the unchanged listener, this one the unchanged upstream.
sed 's/listen 443 ssl;/listen 127.0.0.1:9443 ssl;/' "$bundle/proxy/nginx.conf.example" > "$work/nginx-host.conf"
grep -q 'listen 127\.0\.0\.1:9443 ssl;' "$work/nginx-host.conf" || fail 'the listen line of the example changed'
proxy_files=(--volume "$tls/proxy.pem:/etc/nginx/dayflow/fullchain.pem:ro" --volume "$tls/proxy.key:/etc/nginx/dayflow/privkey.pem:ro")
docker run --detach --name dayflow-ci-proxy --network host --restart unless-stopped "${proxy_files[@]}" \
  --volume "$work/nginx-host.conf:/etc/nginx/conf.d/default.conf:ro" "$NGINX" > /dev/null
export CLIENT_URL="$API:9443" CLIENT_ADDRESS=127.0.0.1
ready
client bodies
client forged
CLIENT_SOURCE=127.0.0.2 client expect GET /v1/auth/account 401
ok 'another client keeps its own budget'

step 'Mail: a registration code over STARTTLS with authentication (B6)'
client register "$work/one" invitee1@example.invalid
client verify "$work/one"
client mailbox 1 "$SENDER"

# mail_fails <name> <address> <certificate or none> <password of the server>
mail_fails() {
  step "Mail failure: $1 (B6)"
  local before
  start_mail "$3" "$4"
  before="$(backend_log | grep -Fc '"msg":"Authentication mail delivery failed"' || true)"
  client register "$work/failed" "$2"
  one_more() { [[ "$(backend_log | grep -Fc '"msg":"Authentication mail delivery failed"')" == $((before + 1)) ]]; }
  until_true 30 'one fixed line in the backend log' one_more
  client mailbox 0
}
mail_fails 'wrong password' invitee2@example.invalid services "$(openssl rand -hex 8)"
mail_fails 'untrusted authority' invitee3@example.invalid untrusted "$smtp_password"
mail_fails 'wrong host name' invitee4@example.invalid wrong-name "$smtp_password"
mail_fails 'no STARTTLS' invitee5@example.invalid none "$smtp_password"
start_mail services "$smtp_password"

# ------------------------------------------------------------------------------------------------
step 'Purge: an account whose grace period is over, through systemd'
# shellcheck disable=SC2024 # the file is this user's
sudo systemd-analyze verify --recursive-errors=no /etc/systemd/system/dayflow-* > "$work/units" 2>&1 || { cat "$work/units"; fail 'a unit is not valid'; }
[[ "$(db "WITH due AS (UPDATE accounts SET purge_at = now() - interval '1 minute' WHERE email = 'invitee1@example.invalid' RETURNING 1) SELECT count(*) FROM due;")" == 1 ]] || fail 'the account is missing'
sudo systemctl start dayflow-purge.service || fail 'the purge failed'
journal --unit=dayflow-purge.service > "$work/purge.log"
grep -Fq '{"event":"account_purge","count":1}' "$work/purge.log" || fail 'the purge did not report one account'
[[ "$(db 'SELECT count(*) FROM accounts;')" == 0 ]] || fail 'the account still exists'
expect_metric PurgeSuccess 1

step 'Purge: a failure is an event and an alert (B8)'
live stop postgres > /dev/null 2>&1
if sudo systemctl start dayflow-purge.service; then fail 'the purge should have failed'; fi
journal --unit=dayflow-purge.service > "$work/purge.log"
grep -Fq '{"event":"account_purge_failed"}' "$work/purge.log" || fail 'the failure event is missing'
until_true 60 'the owner was alerted' alerted dayflow-purge.service
health() { [[ "$(docker inspect --format '{{.State.Health.Status}}' dayflow-staging-backend-1)" == "$1" ]]; }
until_true 120 'the healthcheck of the backend fails' health unhealthy
measure
expect_metric BackendReady 0
expect_metric PostgresReady 0
live up -d --wait --wait-timeout 120 postgres > /dev/null 2>&1
ready
until_true 60 'the healthcheck of the backend passes' health healthy
measure
expect_metric BackendReady 1
expect_metric PostgresReady 1

# ------------------------------------------------------------------------------------------------
step 'Release 2 replaces release 1 (B9)'
client register "$work/two" invitee6@example.invalid
client verify "$work/two"
client push "$work/two" kept
host_ok deploy.sh "${IMAGES[2]}" "$(revision 2)"
[[ "$(recorded PREVIOUS_IMAGE)" == "${IMAGES[1]}" ]] || fail 'the previous release is not recorded'
client synced "$work/two" kept

step 'Release 3 does not start: release 2 returns with its data (B9)'
# As the deployment document runs it: the output goes to the journal, and the exit code comes back.
if "${as_root[@]}" systemd-cat --identifier=dayflow-deploy bash "$bundle/bin/deploy.sh" "${IMAGES[3]}" "$(revision 3)"; then
  fail 'release 3 should have failed'
fi
journal --identifier=dayflow-deploy > "$work/deploy.log"
cat "$work/deploy.log" >> "$work/scripts.log"
sanitize < "$work/deploy.log" | sed 's/^/  | /'
grep -Fq 'the old version is serving again' "$work/deploy.log" || fail 'the journal does not say how the release ended'
[[ "$(recorded BACKEND_IMAGE)" == "${IMAGES[2]}" ]] || fail 'the failed release is recorded'
alerted "deploy $(revision 3 | cut -c1-12)" || fail 'the failed release raised no alert'
client synced "$work/two" kept

step 'Rollback to release 1 (B9)'
host_ok rollback.sh
[[ "$(recorded BACKEND_IMAGE)" == "${IMAGES[1]}" ]] || fail 'the rollback is not recorded'
client synced "$work/two" kept

step 'Release 4 brings a migration: unclassified, breaking, then in maintenance (B19)'
host_fails '20990101000000_ci_breaking is not classified' deploy.sh "${IMAGES[4]}" "$(revision 4)"
echo 'breaking 20990101000000_ci_breaking' | sudo tee -a "$bundle/schema-compat.txt" > /dev/null
host_fails 'cannot work with this schema' deploy.sh "${IMAGES[4]}" "$(revision 4)"
[[ -z "$(db "SELECT to_regclass('public.ci_breaking');")" ]] || fail 'a refused release changed the schema'
host_ok deploy.sh "${IMAGES[4]}" "$(revision 4)" --maintenance
[[ "$(db "SELECT to_regclass('public.ci_breaking');")" == ci_breaking ]] || fail 'the migration was not applied'
host_fails 'cannot work with the current schema' rollback.sh
client synced "$work/two" kept

step 'Release 5 fails in its maintenance: nothing starts release 4 on the new schema (B19)'
echo 'breaking 20990102000000_ci_second' | sudo tee -a "$bundle/schema-compat.txt" > /dev/null
host_fails 'the backend is stopped' deploy.sh "${IMAGES[5]}" "$(revision 5)" --maintenance
[[ "$(db "SELECT to_regclass('public.ci_second');")" == ci_second ]] || fail 'the migration was not applied, so this step would prove nothing'
[[ "$(recorded BACKEND_IMAGE)" == "${IMAGES[4]}" && "$(recorded MAINTENANCE)" == "$(revision 5)" ]] || fail 'the unfinished maintenance is not recorded'
alerted "deploy $(revision 5 | cut -c1-12)" || fail 'the failed maintenance raised no alert'
expect_no_backend 'after the failure'
host_ok stack.sh apply-config
expect_no_backend 'after apply-config'
host_fails 'a maintenance did not finish' rollback.sh
enable_unit
restart_docker
expect_no_backend 'after a restart of Docker'
# The archiver may have met the S3 test service before that one was up again.
until_true 180 'the archive is in order again' "${as_root[@]}" bash "$bundle/bin/check.sh" --gate
host_fails 'the backend is stopped' deploy.sh "${IMAGES[5]}" "$(revision 5)"
expect_no_backend 'after a normal release that does not start either'

step 'Release 6 repairs it with a normal deployment (B19)'
host_ok deploy.sh "${IMAGES[6]}" "$(revision 6)"
[[ "$(recorded BACKEND_IMAGE)" == "${IMAGES[6]}" && -z "$(recorded MAINTENANCE)" ]] || fail 'the repair is not recorded'
client synced "$work/two" kept
host_fails 'cannot work with the current schema' deploy.sh "${IMAGES[1]}" "$(revision 1)" --maintenance
client synced "$work/two" kept

# RECOVERY.md, "A migration did not finish", as an operator does it.
has_third() { [[ "$(db "SELECT to_regclass('public.ci_third');")" == ci_third ]]; }
lacks_third() { grep -Eq '^ *- ci_third$' "$work/output"; }
fail_third() {
  host_fails 'the migration failed; the backend is stopped' deploy.sh "${IMAGES[7]}" "$(revision 7)" --maintenance
  if has_third; then fail 'a part of the failed migration stayed'; fi
  expect_no_backend 'after the failed migration'
}
step 'Release 7 fails in the SQL of its migration: the way out, back to the recorded release (B19)'
echo "breaking $third" | sudo tee -a "$bundle/schema-compat.txt" > /dev/null
fail_third
host_fails "$third did not finish" deploy.sh "${IMAGES[6]}" "$(revision 6)"
host_ok migration.sh "${IMAGES[7]}"
grep -Fq '[+] Added tables' "$work/output" && lacks_third || fail 'the comparison does not show the missing table'
host_ok migration.sh "${IMAGES[7]}" --rolled-back "$third"
host_ok deploy.sh "${IMAGES[6]}" "$(revision 6)"
[[ -z "$(recorded MAINTENANCE)" ]] || fail 'the maintenance is still open'
client synced "$work/two" kept

step 'Release 7 fails once more: the way out, forward with release 8 as from GitHub (B19)'
fail_third
host_ok migration.sh "${IMAGES[7]}" --rolled-back "$third"
host_ok deploy.sh "${IMAGES[8]}" "$(revision 8)"
has_third || fail 'the corrected migration was not applied'
[[ "$(recorded BACKEND_IMAGE)" == "${IMAGES[8]}" && -z "$(recorded MAINTENANCE)" ]] || fail 'the repair is not recorded'
client synced "$work/two" kept

step 'A migration that was applied, but whose end was not recorded: the other answer (B19)'
# What a crash between the COMMIT of the migration and the note of Prisma leaves.
db "UPDATE _prisma_migrations SET finished_at = NULL WHERE migration_name = '$third' AND rolled_back_at IS NULL;"
host_fails "$third did not finish" deploy.sh "${IMAGES[8]}" "$(revision 8)"
ready
host_ok migration.sh "${IMAGES[8]}"
if lacks_third; then fail 'the comparison misses a table that is there'; fi
host_ok migration.sh "${IMAGES[8]}" --applied "$third"
host_ok deploy.sh "${IMAGES[8]}" "$(revision 8)"
client synced "$work/two" kept

# ------------------------------------------------------------------------------------------------
step 'A restart of the Docker daemon with empty /run, as after a reboot'
enable_unit
started="$(docker inspect --format '{{.State.StartedAt}}' dayflow-staging-postgres-1)"
restart_docker
[[ "$(docker inspect --format '{{.State.StartedAt}}' dayflow-staging-postgres-1)" != "$started" ]] || fail 'PostgreSQL was not restarted'
sudo test -s /run/dayflow/backend.env || fail 'the configuration was not rendered again'
ready
client synced "$work/two" kept

step 'Shutdown: the backend ends by itself on SIGTERM'
docker stop --time 75 dayflow-staging-backend-1 > /dev/null
state="$(docker inspect --format '{{.State.ExitCode}} {{.State.OOMKilled}}' dayflow-staging-backend-1)"
[[ "$state" == '0 false' || "$state" == '143 false' ]] || fail "the backend was killed: $state"
ok "exit code ${state% *}"
docker rm --force dayflow-ci-proxy > /dev/null

# ------------------------------------------------------------------------------------------------
step 'Proxy in a container: a dedicated network with a fixed proxy address'
docker network create --subnet 172.30.243.0/28 --ip-range 172.30.243.8/29 dayflow-proxy > /dev/null
docker network create --subnet 172.30.244.0/28 dayflow-ci-clients > /dev/null
setting PROXY_MODE network
setting PROXY_NETWORK dayflow-proxy
setting PROXY_ADDRESS 172.30.243.2
host_fails 'no container has the proxy address' preflight.sh
host_ok stack.sh apply-config
[[ -z "$(ss -Hltn 'sport = :3180')" ]] || fail 'the backend still publishes a port'
sed 's/server 127\.0\.0\.1:3180;/server dayflow-backend:3000;/' "$bundle/proxy/nginx.conf.example" > "$work/nginx.conf"
grep -q 'server dayflow-backend:3000;' "$work/nginx.conf" || fail 'the upstream line of the example changed'
docker create --name dayflow-ci-proxy --network dayflow-proxy --ip 172.30.243.2 "${proxy_files[@]}" \
  --volume "$work/nginx.conf:/etc/nginx/conf.d/default.conf:ro" "$NGINX" > /dev/null
docker network connect --ip 172.30.244.2 dayflow-ci-clients dayflow-ci-proxy
docker start dayflow-ci-proxy > /dev/null
host_ok preflight.sh
# contained <address> <client arguments...>: a client on a network of its own.
contained() {
  docker run --rm --network dayflow-ci-clients --ip "$1" --env CI=true --env "CLIENT_URL=$API" --env CLIENT_ADDRESS=172.30.244.2 --env CLIENT_CA=/ca.pem \
    --volume "$tls/ca.pem:/ca.pem:ro" --volume "$ci/client.mjs:/client.mjs:ro" dayflow-ci-client:1 node /client.mjs "${@:2}" || fail "client ${*:2} failed"
}
contained 172.30.244.10 expect GET /health/ready 200
contained 172.30.244.10 forged
contained 172.30.244.11 expect GET /v1/auth/account 401
ok 'another client keeps its own budget'

step 'Proxy in a container: a backend with another address is found after a reload of nginx'
backend_address() { docker inspect --format '{{(index .NetworkSettings.Networks "dayflow-proxy").IPAddress}}' dayflow-staging-backend-1; }
before="$(backend_address)"
# A stranger takes the address while the backend is away, so the new container needs another one.
live rm --stop --force backend > /dev/null 2>&1
docker run --detach --name dayflow-ci-stranger --network dayflow-proxy --ip "$before" dayflow-ci-client:1 node -e 'setTimeout(() => {}, 600000)' > /dev/null
host_ok stack.sh apply-config
[[ "$(backend_address)" != "$before" ]] || fail 'the backend kept its address, so this step would prove nothing'
contained 172.30.244.11 expect GET /health/ready 502
docker exec dayflow-ci-proxy nginx -s reload > /dev/null 2>&1 || fail 'nginx could not reload'
contained 172.30.244.11 expect GET /health/ready 200
ok 'nginx answers 502 for the old address and finds the new one after a reload'
host_fails 'dayflow-ci-stranger must not join dayflow-proxy' preflight.sh
docker rm --force dayflow-ci-stranger > /dev/null

check_redaction
