#!/usr/bin/env bash
# Checks the host before a deployment and changes nothing. Any finding stops with a message.
#
# Usage: preflight.sh [--first-install]
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
first=false
if [[ "${1:-}" == --first-install ]]; then first=true; elif (($# > 0)); then die 'usage: preflight.sh [--first-install]'; fi
load_settings

for tool in docker aws flock timeout mountpoint awk comm; do
  command -v "$tool" > /dev/null || die "$tool is not installed"
done
version="$(bounded 30 docker compose version --short < /dev/null)" || die 'Docker Compose v2 is not installed'
version="${version#v}"
major="${version%%.*}" minor="${version#*.}"
minor="${minor%%.*}"
# env_file `format: raw` keeps a secret with $ or quotes unchanged; it needs Compose 2.30.
((major > 2 || (major == 2 && minor >= 30))) || die 'Docker Compose 2.30 or later is required'

# Storage: a file system of its own, so another application cannot fill it and Dayflow cannot fill
# the root disk.
mountpoint -q "$DAYFLOW_DATA_DIR" || die "$DAYFLOW_DATA_DIR is not a mounted file system"
used="$(df -P "$DAYFLOW_DATA_DIR" | awk 'NR == 2 { sub("%", "", $5); print $5 }')"
((used < 85)) || die "$DAYFLOW_DATA_DIR is $used% full"
if [[ "$first" == false ]]; then
  [[ -n "$DAYFLOW_PG_DIR" ]] || die 'no database is recorded on this host (use --first-install)'
  # Without this check PostgreSQL would start with a new, empty database.
  [[ -s "$DAYFLOW_PG_DIR/18/docker/PG_VERSION" ]] || die "$DAYFLOW_PG_DIR holds no PostgreSQL 18 database"
fi

# The proxy boundary. A published port or a trusted address that belongs to something else stops.
if [[ "$DAYFLOW_PROXY_MODE" == host ]]; then
  command -v ss > /dev/null || die 'ss is not installed'
  if [[ -n "$(ss -Hltn "sport = :$DAYFLOW_BACKEND_PORT")" ]] && ! backend_running; then
    die "port $DAYFLOW_BACKEND_PORT is used by another application"
  fi
else
  members="$(bounded 30 docker network inspect --format '{{range .Containers}}{{.Name}} {{.IPv4Address}}{{println}}{{end}}' "$DAYFLOW_PROXY_NETWORK")" \
    || die "the network $DAYFLOW_PROXY_NETWORK does not exist"
  proxy=false
  while read -r name address; do
    if [[ -z "$name" ]]; then continue; fi
    if [[ "${address%/*}" == "$DAYFLOW_PROXY_ADDRESS" ]]; then proxy=true
    elif [[ "$name" != dayflow-staging-backend-* ]]; then die "$name must not join $DAYFLOW_PROXY_NETWORK"; fi
  done <<< "$members"
  [[ "$proxy" == true ]] || die "no container has the proxy address DAYFLOW_PROXY_ADDRESS on $DAYFLOW_PROXY_NETWORK"
fi

# The instance role can read Dayflow's secrets, so no container may obtain its credentials: neither
# with a token (hop limit above 1) nor without one (IMDSv1). Anything but a clear "blocked" stops.
probe='
request() {
  local line="" start="$1"
  shift
  exec 3<> /dev/tcp/169.254.169.254/80 || return 0
  { printf "%s HTTP/1.1\r\nHost: 169.254.169.254\r\nConnection: close\r\nContent-Length: 0\r\n" "$start"
    if (($# > 0)); then printf "%s\r\n" "$@"; fi
    printf "\r\n"; } >&3
  IFS= read -r -t 4 line <&3 || true
  if [[ "$line" == *" 200 "* ]]; then echo reachable; fi
}
export -f request
found="$(timeout 6 bash -c "request \"\$@\"" _ "PUT /latest/api/token" "X-aws-ec2-metadata-token-ttl-seconds: 60" 2> /dev/null
  timeout 6 bash -c "request \"\$@\"" _ "GET /latest/meta-data/" 2> /dev/null)"
if [[ -z "$found" ]]; then echo blocked; fi'
for network in bridge dayflow-egress dayflow-edge; do
  if [[ "$network" != bridge ]] && ! bounded 30 docker network inspect "$network" > /dev/null 2>&1; then continue; fi
  answer="$(bounded 120 docker run --rm --network "$network" --read-only --cap-drop ALL --security-opt no-new-privileges \
    --entrypoint bash "$DAYFLOW_POSTGRES_IMAGE" -c "$probe" < /dev/null)" || true
  [[ "$answer" == blocked ]] || die "containers on the network $network can reach the instance metadata service (README.md, instance role)"
done
note 'preflight passed'
