# shellcheck shell=bash
# Shared by staging-stack.sh and staging-recovery.sh (CI jobs "Staging stack rehearsal" and "Staging
# recovery rehearsal"). It turns the runner into a staging host: the bundle in /opt/dayflow/staging,
# its settings in /etc/dayflow, a file system of its own at /srv/dayflow, and the real scripts and
# systemd units. Simulated are only AWS (staging/fake-aws.sh), S3 (SeaweedFS), the mail server
# (Mailpit), the registry and the certificates. Every credential is generated here and masked.
set -euo pipefail
if [[ "${CI:-}" != true ]]; then
  echo 'staging rehearsal: refusing to run outside CI (CI=true); it installs a host and deletes its containers.' >&2
  exit 2
fi

name="$(basename "$0" .sh)"
repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$repo_root"
ci="$repo_root/.github/ci/staging"
bundle=/opt/dayflow/staging
calls=/run/dayflow-ci/calls
work="$(mktemp -d)"
tls="$work/tls"
mkdir "$tls"
: > "$work/secrets"
: > "$work/scripts.log"

# Confirmed on Docker Hub on 2026-12-30. Mailpit equals the pin of the local stack.
SEAWEEDFS=chrislusf/seaweedfs:4.59@sha256:99e4fa17c0e5e449e75faa67957a6216b4c342f9c5ab868474c25d5f028c3aef
NGINX=nginx:1.30.9@sha256:3365b0811db5367912f2591c660ec6b4ec3795f3a9e02f675104d1bd25bbb652
REGISTRY=registry:3.1.4@sha256:5899cc96578f6bebce9d7cf8a910ced5f15b42ca5914544d2552ba8e89cfb92a
MAILPIT="$(sed -nE 's/^ *image: (axllent\/mailpit:[^ ]+)$/\1/p' infrastructure/local/compose.yaml | tr -d '\r')"
BACKEND_REPOSITORY=127.0.0.1:5000/dayflow-staging-backend
API=https://dayflow-api.mihaylov.io
SENDER=sender@example.invalid
BUCKET=dayflow-ci-backups

current=start
set -E
step() { current="$*"; printf '\n== %s\n' "$*"; }
ok() { echo "ok: $*"; }
fail() {
  echo "::error::$name: step \"$current\": $*" >&2
  exit 1
}

# ---- Secrets and diagnostics --------------------------------------------------------------------

# keep <value>: masks a secret in the public log and remembers it for the redaction check.
keep() {
  printf '%s\n' "$1" >> "$work/secrets"
  echo "::add-mask::$1"
}

# Replaces every known secret. They hold no character that is special in this sed expression.
sanitize() {
  sort -u "$work/secrets" | sed -e '/^$/d' -e 's/[][\.*^$|]/\\&/g' -e 's/.*/s|&|[hidden]|g/' > "$work/sanitize.sed"
  sed -f "$work/sanitize.sed"
}

journal() { sudo journalctl --sync; sudo journalctl --quiet --no-pager --output=cat "$@"; }
backend_log() { journal CONTAINER_NAME=dayflow-staging-backend-1; }

# What the rehearsals bind on the runner itself: the registry, SeaweedFS (S3, master, volume and
# filer, with gRPC at +10000), Mailpit, the backend and the proxy. 443 is not needed. It stays in the
# list because something on a runner held it on 2026-12-30, and the log could not say what.
host_ports='5000 8443 8333 18333 9333 19333 8080 18080 8888 18888 587 8025 3180 9443 443'
# port_lines <ports>: reads `ss -Htanp`. All states, because a closing connection can block a port
# too. It prints no address and no process ID.
port_lines() {
  awk -v wanted=" $1 " '{
    parts = split($4, part, ":"); port = part[parts]
    if (!index(wanted, " " port " ")) next
    address = substr($4, 1, length($4) - length(port) - 1)
    reach = "one address"
    if (address ~ /^(127[.]|[[]::1[]]|[[]::ffff:127[.])/) reach = "loopback"
    if (address == "0.0.0.0" || address == "*" || address == "[::]") reach = "every address"
    names = ""; rest = $0
    while (match(rest, /[(]"[^"]+"/)) { names = names " " substr(rest, RSTART + 2, RLENGTH - 3); rest = substr(rest, RSTART + RLENGTH) }
    print "port " port ": " $1 " on " reach ", process:" (names == "" ? " none" : names)
  }' | LC_ALL=C sort | uniq -c
}
show_ports() {
  echo "Who holds the ports $host_ports (count, port, state, process):"
  sudo ss -Htanp | port_lines "$host_ports"
  echo '(end of the list)'
}

finish() {
  local status=$?
  trap - EXIT ERR
  set +e
  if ((status != 0)); then
    echo "::error::$name failed in step \"$current\""
    {
      echo '::group::Containers'
      docker ps --all --format '{{.Names}}: {{.Status}}'
      echo '::endgroup::'
      echo '::group::Ports'
      show_ports
      echo '::endgroup::'
      echo '::group::Container logs (last 80 lines, sanitized)'
      journal --lines=80 CONTAINER_TAG=dayflow-ci
      echo '::endgroup::'
      echo '::group::Dayflow units (last 60 lines, sanitized)'
      journal --lines=60 --unit='dayflow-*'
      echo '::endgroup::'
      echo '::group::Test services (last 25 lines each, sanitized)'
      for container in dayflow-ci-s3 dayflow-ci-mail dayflow-ci-proxy; do
        echo "-- $container"
        docker logs --tail 25 "$container" 2>&1
      done
      echo '-- simulated metadata service'
      if [[ -e "$work/metadata.log" ]]; then tail -n 10 "$work/metadata.log"; fi
      echo '-- calls of the fake AWS CLI'
      sudo tail -n 20 "$calls"
      echo '::endgroup::'
    } 2>&1 | sanitize
  fi
  stop_metadata > /dev/null 2>&1
  while metadata_rule -D > /dev/null 2>&1; do :; done
  metadata_rule -D -i docker0 > /dev/null 2>&1
  # Only what this rehearsal created; the runner itself is discarded afterwards.
  sudo systemctl stop 'dayflow-*' > /dev/null 2>&1
  for project in dayflow-staging dayflow-restore; do
    docker ps --all --quiet --filter "label=com.docker.compose.project=$project" | xargs --no-run-if-empty docker rm --force > /dev/null 2>&1
  done
  docker ps --all --quiet --filter name='^dayflow-ci-' | xargs --no-run-if-empty docker rm --force --volumes > /dev/null 2>&1
  sudo umount /srv/dayflow > /dev/null 2>&1
  sudo rm -rf "$work"
  if ((status == 0)); then echo "$name: passed"; fi
  exit "$status"
}
trap finish EXIT
trap 'echo "::error::$name: step \"$current\": line $LINENO failed" >&2' ERR

# until_true <seconds> <what> <command...>
until_true() {
  local limit="$1" what="$2" deadline
  shift 2
  deadline=$((SECONDS + limit))
  until "$@" > /dev/null 2>&1; do
    ((SECONDS < deadline)) || fail "$what: not within $limit s"
    sleep 1
  done
  ok "$what"
}

# ---- The host -----------------------------------------------------------------------------------

as_root=(sudo env CI=true "DAYFLOW_CI_OVERLAY=$ci/overlay.yaml" "DAYFLOW_CI_RESTORE_OVERLAY=$ci/restore-overlay.yaml" "DAYFLOW_CI_TLS=$tls")

# host <script> <arguments...>: runs a script of the bundle as an operator would.
host() {
  local status=0
  "${as_root[@]}" bash "$bundle/bin/$1" "${@:2}" > "$work/output" 2>&1 < /dev/null || status=$?
  cat "$work/output" >> "$work/scripts.log"
  sanitize < "$work/output" | sed 's/^/  | /'
  return "$status"
}
host_ok() { host "$@" || fail "$1 failed"; }
# host_fails <regular expression> <script> <arguments...>
host_fails() {
  local expected="$1"
  shift
  if host "$@"; then fail "$1 should have failed"; fi
  grep -Eq -- "$expected" "$work/output" || fail "$1 failed for another reason than: $expected"
  ok "refused: $expected"
}

# The functions of bin/lib.sh with the settings of this host.
library() { "${as_root[@]}" bash -c 'source /opt/dayflow/staging/bin/lib.sh; load_settings; "$@"' _ "$@"; }
live() { library compose "$@" < /dev/null; }
db() { library sql <<< "$1"; }
# copy <label> <compose arguments...>: the isolated restore of that label.
copy() {
  local -a as_root=("${as_root[@]}" "DAYFLOW_RESTORE_DIR=/srv/dayflow/pg-$1")
  library restore_compose "${@:2}" < /dev/null
}

# setting <name> <value>: edits host.env, which starts as the unchanged example.
setting() {
  sudo sed -i -E "s|^#?DAYFLOW_$1=.*|DAYFLOW_$1=$2|" /etc/dayflow/host.env
  sudo grep -q "^DAYFLOW_$1=" /etc/dayflow/host.env || fail "host.env.example has no DAYFLOW_$1"
}
parameter() { printf '%s' "$2" | sudo tee "/run/dayflow-ci/parameters/$1" > /dev/null; }
secret_parameter() { keep "$2"; parameter "$1" "$2"; }

recorded() { sudo sed -n "s/^DAYFLOW_$1=//p" /var/lib/dayflow/release.env; }
last_metric() { sudo awk -v name="$1" '$1 == "metric" && $2 == name { value = $3 } END { print value }' "$calls"; }
measure() { host_ok check.sh; }
expect_metric() { [[ "$(last_metric "$1")" == "$2" ]] || fail "the metric $1 is $(last_metric "$1"), expected $2"; ok "metric $1 = $2"; }
alerted() { sudo grep -Fq "alert Failed: $1." "$calls"; }

# Where no backend may run, there is no container that Docker could start again.
expect_no_backend() {
  [[ -z "$(docker ps --all --quiet --filter name='^dayflow-staging-backend-1$')" ]] || fail 'a backend container exists'
  [[ "$(docker inspect --format '{{.State.Health.Status}}' dayflow-staging-postgres-1)" == healthy ]] || fail 'PostgreSQL does not run'
  ok "$1: PostgreSQL runs, a backend does not exist"
}

# restart_docker: stops and starts the Docker daemon with empty /run/dayflow, as a reboot does.
# dayflow-staging.service is enabled and running before.
restart_docker() {
  sudo systemctl stop docker.service docker.socket
  if sudo systemctl is-active --quiet dayflow-staging.service; then fail 'the unit did not stop with Docker'; fi
  sudo find /run/dayflow -type f -delete
  sudo systemctl start docker.service
  until_true 240 'the unit started the stack again' sudo systemctl is-active --quiet dayflow-staging.service
}
enable_unit() {
  sudo systemctl enable dayflow-staging.service > /dev/null 2>&1
  sudo systemctl start dayflow-staging.service || fail 'the unit did not start'
}

client() {
  CLIENT_SECRETS="$work/secrets" CLIENT_CA="$tls/ca.pem" CLIENT_URL="${CLIENT_URL:-http://127.0.0.1:3180}" \
    timeout 180 node "$ci/client.mjs" "$@" || fail "client $1 failed"
}

# ---- Certificates and test services --------------------------------------------------------------

authority() {
  openssl req -x509 -newkey rsa:2048 -nodes -days 2 -subj "/CN=$1" -keyout "$tls/$1.key" -out "$tls/$1.pem" 2> /dev/null
}
# certificate <name> <authority> <subject alternative names>
certificate() {
  openssl req -newkey rsa:2048 -nodes -subj "/CN=$1" -keyout "$tls/$1.key" -out "$tls/$1.csr" 2> /dev/null
  printf 'subjectAltName=%s\nextendedKeyUsage=serverAuth\n' "$3" > "$tls/$1.ext"
  openssl x509 -req -in "$tls/$1.csr" -CA "$tls/$2.pem" -CAkey "$tls/$2.key" -CAcreateserial -days 2 \
    -extfile "$tls/$1.ext" -out "$tls/$1.pem" 2> /dev/null
}

# The test services use the runner's network, so containers reach them as host-gateway.
start_s3() {
  jq -n --arg id "$s3_id" --arg key "$s3_key" \
    '{identities: [{name: "ci", credentials: [{accessKey: $id, secretKey: $key}], actions: ["Admin", "Read", "List", "Tagging", "Write"]}]}' > "$tls/s3.json"
  chmod 0644 "$tls"/*
  docker run --detach --name dayflow-ci-s3 --network host --restart unless-stopped --volume "$tls:/etc/dayflow-ci:ro" "$SEAWEEDFS" \
    server -dir=/data -ip=127.0.0.1 -ip.bind=0.0.0.0 -volume.max=100 -master.volumeSizeLimitMB=256 -s3 -s3.config=/etc/dayflow-ci/s3.json \
    -s3.port.https=8443 -s3.cert.file=/etc/dayflow-ci/services.pem -s3.key.file=/etc/dayflow-ci/services.key -s3.port.iceberg=0 -s3.port.lance=0 > /dev/null
  until_true 90 'the S3 service has its bucket' s3 create-bucket --bucket "$BUCKET"
}
# The real AWS CLI, against the local service only.
s3() {
  AWS_ACCESS_KEY_ID="$s3_id" AWS_SECRET_ACCESS_KEY="$s3_key" AWS_DEFAULT_REGION=us-east-1 AWS_CA_BUNDLE="$tls/ca.pem" AWS_EC2_METADATA_DISABLED=true \
    timeout 60 /usr/local/bin/aws --endpoint-url https://127.0.0.1:8443 s3api "$@"
}

# start_mail <certificate or none> <password>
start_mail() {
  local options=(--smtp 0.0.0.0:587 --listen 127.0.0.1:8025 --smtp-auth-file /etc/dayflow-ci/mail-auth --smtp-disable-rdns)
  if [[ "$1" == none ]]; then
    options+=(--smtp-auth-allow-insecure)
  else
    options+=(--smtp-tls-cert "/etc/dayflow-ci/$1.pem" --smtp-tls-key "/etc/dayflow-ci/$1.key" --smtp-require-starttls)
  fi
  printf '%s:%s\n' "$SENDER" "$2" > "$tls/mail-auth"
  chmod 0644 "$tls"/*
  docker rm --force dayflow-ci-mail > /dev/null 2>&1 || true
  docker run --detach --name dayflow-ci-mail --network host --restart unless-stopped --env MP_DISABLE_VERSION_CHECK=true \
    --volume "$tls:/etc/dayflow-ci:ro" "$MAILPIT" "${options[@]}" > /dev/null
  until_true 30 'the mail server is ready' curl -fsS --max-time 5 http://127.0.0.1:8025/readyz
}

# ---- Instance metadata ---------------------------------------------------------------------------

# GitHub's runners are cloud machines (Azure or AWS), and on AWS containers reach the metadata
# service of the runner. So this service is blocked with the firewall rule of README.md, and what
# preflight.sh finds without the rule is tested against a simulated one.

# metadata_rule -I|-D [<more conditions>]: adds or removes the rule.
metadata_rule() {
  sudo iptables --wait 10 "$1" DOCKER-USER "${@:2}" -d 169.254.169.254 -p tcp -j REJECT --reject-with tcp-reset
}

metadata_net=dayflow-ci-md
# start_metadata <container subnet...>: these containers reach the simulated service through the
# runner's routing, like the real one. The runner itself keeps its own.
start_metadata() {
  local subnet
  mkdir "$work/metadata"
  keep "$(openssl rand -hex 16)"
  tail -n 1 "$work/secrets" > "$work/metadata/body"
  echo open > "$work/metadata/mode"
  sudo ip netns add "$metadata_net"
  sudo ip link add "$metadata_net" type veth peer name eth0 netns "$metadata_net"
  sudo ip address add 172.30.245.1/30 dev "$metadata_net"
  sudo ip link set "$metadata_net" up
  sudo ip -n "$metadata_net" address add 172.30.245.2/30 dev eth0
  sudo ip -n "$metadata_net" address add 169.254.169.254/32 dev lo
  sudo ip -n "$metadata_net" link set lo up
  sudo ip -n "$metadata_net" link set eth0 up
  sudo ip route add 169.254.169.254/32 via 172.30.245.2 table 4200
  for subnet in "$@"; do sudo ip rule add from "$subnet" to 169.254.169.254/32 lookup 4200 priority 100; done
  # shellcheck disable=SC2024 # the log is this user's
  sudo ip netns exec "$metadata_net" env CI=true "$(command -v node)" "$ci/metadata.mjs" "$work/metadata" > "$work/metadata.log" 2>&1 &
  until_true 15 'the simulated metadata service answers' sudo ip netns exec "$metadata_net" curl -fsS --max-time 2 http://169.254.169.254/
}
stop_metadata() {
  while sudo ip rule del lookup 4200 priority 100 2> /dev/null; do :; done
  sudo ip netns pids "$metadata_net" 2> /dev/null | xargs --no-run-if-empty sudo kill
  sudo ip netns del "$metadata_net" 2> /dev/null || true
}

# ---- Images --------------------------------------------------------------------------------------

revision() { printf "$1%.0s" {1..40}; }

# publish <local tag> <repository> <tag>: prints the reference by digest.
publish() {
  local digest types='application/vnd.oci.image.index.v1+json, application/vnd.docker.distribution.manifest.list.v2+json, application/vnd.oci.image.manifest.v1+json, application/vnd.docker.distribution.manifest.v2+json'
  docker tag "$1" "$2:$3"
  docker push --quiet "$2:$3" >&2
  digest="$(curl -fsSI --max-time 20 --header "Accept: $types" "http://${2%%/*}/v2/${2#*/}/manifests/$3" | tr -d '\r' | awk 'tolower($1) == "docker-content-digest:" { print $2 }')"
  [[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]] || fail "the registry returned no digest for $2:$3"
  # No reference by tag or digest stays, so a release really comes from the registry.
  docker image rm "$2:$3" >&2
  docker image rm "$2@$digest" > /dev/null 2>&1 || true
  printf '%s@%s' "$2" "$digest"
}

build_images() {
  show_ports
  docker run --detach --name dayflow-ci-registry --restart unless-stopped --publish 127.0.0.1:5000:5000 "$REGISTRY" > /dev/null
  until_true 30 'the registry answers' curl -fsS --max-time 5 http://127.0.0.1:5000/v2/
  docker build --progress plain --file infrastructure/staging/backend.Dockerfile --build-arg "REVISION=$(revision 1)" \
    --build-arg "BUNDLE=$(< infrastructure/staging/VERSION)" --tag dayflow-ci-backend:1 .
  docker build --progress plain --file infrastructure/staging/postgres.Dockerfile --tag dayflow-ci-postgres:1 infrastructure/staging
}

# ---- Installation -------------------------------------------------------------------------------

install_host() {
  [[ -x /usr/local/bin/aws ]] || fail 'the runner has no AWS CLI at /usr/local/bin/aws'
  if [[ -e /opt/dayflow || -e /etc/dayflow || -e /srv/dayflow ]]; then fail 'this runner is already a Dayflow host'; fi

  # Files: the bundle, its settings from the unchanged example, the units and the fake AWS CLI.
  sudo mkdir -p /opt/dayflow /etc/dayflow /srv/dayflow /run/dayflow-ci/parameters
  sudo chmod 0700 /run/dayflow-ci
  sudo cp -R infrastructure/staging "$bundle"
  sudo install -m 0600 infrastructure/staging/host.env.example /etc/dayflow/host.env
  sudo install -m 0644 infrastructure/staging/systemd/* /etc/systemd/system/
  sudo install -m 0755 "$ci/fake-aws.sh" /usr/local/sbin/aws
  sudo touch "$calls"

  # The database gets a file system of its own.
  truncate --size 8G "$work/data.img"
  mkfs.ext4 -q -F "$work/data.img"
  sudo mount -o loop "$work/data.img" /srv/dayflow

  authority ca
  authority other-ca
  certificate services ca 'DNS:s3.dayflow.test,DNS:smtp.dayflow.test,IP:127.0.0.1'
  certificate wrong-name ca 'DNS:other.dayflow.test'
  certificate untrusted other-ca 'DNS:smtp.dayflow.test'
  certificate proxy ca 'DNS:dayflow-api.mihaylov.io'

  s3_id="CI$(openssl rand -hex 8 | tr '[:lower:]' '[:upper:]')"
  s3_key="$(openssl rand -hex 20)"
  smtp_password="$(openssl rand -hex 8)"
  secret_parameter database-password "$(openssl rand -hex 32)"
  secret_parameter auth-secret "$(openssl rand -hex 32)"
  secret_parameter backup-cipher-pass "$(openssl rand -hex 32)"
  secret_parameter backup-access-key-id "$s3_id"
  secret_parameter backup-secret-access-key "$s3_key"
  secret_parameter smtp-password "$smtp_password"
  parameter smtp-user "$SENDER"
  parameter smtp-from "$SENDER"
  parameter registration-emails "$(printf 'invitee%s@example.invalid,' {1..7} | sed 's/,$//')"

  setting REGION us-east-1
  setting ALERT_TOPIC_ARN "arn:aws:sns:us-east-1:$(printf '0%.0s' {1..12}):dayflow-ci"
  setting AWS_LOGS off
  setting BACKEND_REPOSITORY "$BACKEND_REPOSITORY"
  setting SMTP_HOST smtp.dayflow.test
  setting BACKUP_BUCKET "$BUCKET"
  setting BACKUP_ENDPOINT s3.dayflow.test
  setting BACKUP_PORT 8443
  setting BACKUP_URI_STYLE path
  setting BACKUP_CA_FILE /etc/dayflow-ci/ca.pem

  start_s3
  start_mail services "$smtp_password"

  # systemd starts the same scripts with the same overlays.
  sudo systemctl set-environment CI=true "DAYFLOW_CI_OVERLAY=$ci/overlay.yaml" "DAYFLOW_CI_RESTORE_OVERLAY=$ci/restore-overlay.yaml" "DAYFLOW_CI_TLS=$tls"
  sudo systemctl daemon-reload
}

# ---- Redaction ----------------------------------------------------------------------------------

# No secret in any container log, unit log, script output or argument of the fake AWS CLI. The
# backend also masks addresses.
check_redaction() {
  step 'Redaction: no secret in any log'
  { journal CONTAINER_TAG=dayflow-ci; journal --unit='dayflow-*'; cat "$work/scripts.log"; sudo cat "$calls"; } > "$work/all.log"
  [[ "$(wc -l < "$work/all.log")" -gt 50 ]] || fail 'the collected logs are nearly empty, so this check would prove nothing'
  sort -u "$work/secrets" | sed '/^$/d' > "$work/patterns"
  if grep -Fq -f "$work/patterns" "$work/all.log"; then
    fail "$(grep -Fc -f "$work/patterns" "$work/all.log") log line(s) hold a secret"
  fi
  backend_log > "$work/backend.log"
  if grep -Eq 'invitee[0-9]@' "$work/backend.log"; then fail 'the backend log holds a full mail address'; fi
  ok "$(wc -l < "$work/patterns") secrets are absent from $(wc -l < "$work/all.log") log lines"
}
