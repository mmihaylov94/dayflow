#!/usr/bin/env bash
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
load_settings
id="$(compose ps -q backend)"
health=missing restarts=0
if [[ -n "$id" ]]; then
  read -r health restarts < <(bounded 30 docker inspect --format '{{.State.Health.Status}} {{.RestartCount}}' "$id")
fi
metric BackendReady "$([[ "$health" == healthy ]] && echo 1 || echo 0)" Count
metric BackendRestarts "$restarts" Count
metric RootDiskUsedPercent "$(df -P / | awk 'NR==2 {sub("%","",$5);print $5}')" Percent
metric MemoryUsedPercent "$(awk '/^MemTotal:/ {t=$2} /^MemAvailable:/ {a=$2} END {print int(100-100*a/t)}' /proc/meminfo)" Percent
[[ "$health" == healthy ]]
