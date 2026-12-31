#!/usr/bin/env bash
# Checks the host before a deployment and changes nothing. Any finding stops with a message.
#
# Usage: preflight.sh <backend image by digest>
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
[[ $# == 1 ]] || die 'usage: preflight.sh <backend image by digest>'
image="$1"
load_settings

for tool in docker aws flock timeout awk comm runuser; do
  command -v "$tool" > /dev/null || die "$tool is not installed"
done
version="$(bounded 30 docker compose version --short < /dev/null)" || die 'Docker Compose v2 is not installed'
version="${version#v}"
major="${version%%.*}" minor="${version#*.}"
minor="${minor%%.*}"
# env_file `format: raw` keeps a secret with $ or quotes unchanged; it needs Compose 2.30.
((major > 2 || (major == 2 && minor >= 30))) || die 'Docker Compose 2.30 or later is required'

require_image_space
[[ "$(bounded 30 docker network inspect -f '{{.Internal}}' "$DAYFLOW_DB_NETWORK")" == true ]] || die 'use an internal DB bridge'
for network in "$DAYFLOW_PROXY_NETWORK" "$DAYFLOW_DB_NETWORK"; do
  members="$(bounded 30 docker network inspect --format '{{range .Containers}}{{.Name}} {{.IPv4Address}}{{println}}{{end}}' "$network")"
  peer=false
  while read -r name address; do
    [[ -n "$name" ]] || continue
    if [[ "$network" == "$DAYFLOW_PROXY_NETWORK" && "${address%/*}" == "$DAYFLOW_PROXY_ADDRESS" && "$name" == traefik ]]; then peer=true
    elif [[ "$network" == "$DAYFLOW_DB_NETWORK" && "${address%/*}" == "$DAYFLOW_DB_ADDRESS" && "$name" == postgres ]]; then peer=true
    elif [[ "$name" != dayflow-shared-backend-* ]]; then die "unexpected $name on $network"; fi
  done <<< "$members"
  [[ "$peer" == true ]] || die "missing peer on $network"
done

# The instance role can read Dayflow's secrets, so no container may obtain its credentials: neither
# with a token (hop limit above 1) nor without one (IMDSv1). The probe reports one word for each of
# the two requests, never what the service answered. Only a clear "blocked" passes.
probe='
export LC_ALL=C
request() {
  local target="/dev/tcp/$1/$2" start="$3" line="" code=0
  shift 3
  exec 3<> "$target" || return 1
  echo connected
  { printf "%s HTTP/1.1\r\nHost: metadata\r\nConnection: close\r\nContent-Length: 0\r\n" "$start"
    if (($# > 0)); then printf "%s\r\n" "$@"; fi
    printf "\r\n"; } >&3
  IFS= read -r -t 4 line <&3 || code=$?
  if [[ "$line" =~ ^HTTP/1\.[01]\ ([0-9][0-9][0-9]) ]]; then echo "status=${BASH_REMATCH[1]}"
  elif ((code > 128)); then echo status=silent
  else echo status=garbled; fi
}
export -f request
report() {
  local name="$1" reply code=0
  shift
  reply="$(timeout 6 bash -c "request \"\$@\"" _ "$@" 2>&1)" || code=$?
  case "$reply" in
    *status=*) reply="${reply##*status=}" ;;
    *connected*) reply=interrupted ;;
    *"Connection refused"*) reply=refused ;;
    *"No route to host"* | *"etwork is unreachable"*) reply=unreachable ;;
    *"Connection timed out"*) reply=timeout ;;
    *) if ((code == 124)); then reply=timeout; else reply="error$code"; fi ;;
  esac
  echo "$name $reply"
}
report token "$1" "$2" "PUT /latest/api/token" "X-aws-ec2-metadata-token-ttl-seconds: 60"
report data "$1" "$2" "GET /latest/meta-data/"'
for network in bridge "$DAYFLOW_PROXY_NETWORK" "$DAYFLOW_DB_NETWORK"; do
  status=0
  answer="$(bounded 120 docker run --rm --network "$network" --read-only --cap-drop ALL --security-opt no-new-privileges \
    --entrypoint bash "$image" -c "$probe" _ 169.254.169.254 80 < /dev/null)" || status=$?
  token="$(sed -nE 's/^token ([a-z0-9]+)$/\1/p' <<< "$answer")" data="$(sed -nE 's/^data ([a-z0-9]+)$/\1/p' <<< "$answer")"
  if [[ "$token" == 2?? || "$data" == 2?? ]]; then
    die "containers on the network $network can reach the instance metadata service (README.md, instance role)"
  fi
  # With hop limit 1 the connection opens and the token never arrives. Without a token the service
  # must refuse; silence there explains nothing.
  [[ "$status" == 0 && "$token" =~ ^(refused|unreachable|timeout|silent|400|401|403|404|405)$ \
    && "$data" =~ ^(refused|unreachable|timeout|400|401|403|404|405)$ ]] \
    || die "no clear answer whether containers on the network $network can reach the instance metadata service (container exit $status, token request: ${token:-none}, data request: ${data:-none}); README.md, instance role"
done
# The same two requests from the host, as a user who is neither root nor an accepted exception (D-210).
# The rule refuses the connection. Any answer of the service, even a refusal of its own, means that it is missing.
status=0
answer="$(bounded 60 runuser -u nobody -- bash -c "$probe" _ 169.254.169.254 80 < /dev/null)" || status=$?
token="$(sed -nE 's/^token ([a-z0-9]+)$/\1/p' <<< "$answer")" data="$(sed -nE 's/^data ([a-z0-9]+)$/\1/p' <<< "$answer")"
if [[ "$token" =~ ^([0-9]+|silent|garbled|interrupted)$ || "$data" =~ ^([0-9]+|silent|garbled|interrupted)$ ]]; then
  die 'programs on this host that are not root can reach the instance metadata service: is dayflow-metadata.service active? (README.md, instance role)'
fi
[[ "$status" == 0 && "$token" =~ ^(refused|unreachable|timeout)$ && "$data" =~ ^(refused|unreachable|timeout)$ ]] \
  || die "no clear answer whether programs on this host can reach the instance metadata service (exit $status, token request: ${token:-none}, data request: ${data:-none}); README.md, instance role"
note 'preflight passed'
