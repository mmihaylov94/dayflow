#!/usr/bin/env bash
# Measures the stack every 5 minutes and publishes the metrics that aws/monitoring.yaml watches. An
# unreadable value counts as bad, and a missing metric raises its alarm.
#
# Usage: check.sh          Publishes; exits 0 also when something is bad, because the alarms report.
#        check.sh --gate   Publishes nothing; exits 1 unless a deployment could be recovered from.
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
gate=false
if [[ "${1:-}" == --gate ]]; then gate=true; elif (($# > 0)); then die 'usage: check.sh [--gate]'; fi
load_settings
[[ -n "$DAYFLOW_BACKEND_IMAGE" && -n "$DAYFLOW_PG_DIR" ]] || die 'no release is recorded'
now="$(date -u +%s)"
unknown=999

# Archiving. An idle database archives nothing, so the age of the last segment says nothing. Bad is:
# the last attempt failed, or a finished segment has waited for more than 15 minutes.
archive="$(sql <<'SQL' 2> /dev/null || true
SELECT CASE WHEN current_setting('archive_mode') = 'on'
  AND NOT COALESCE(last_failed_time > COALESCE(last_archived_time, '-infinity'), false)
  AND NOT EXISTS (SELECT FROM pg_ls_archive_statusdir()
    WHERE name LIKE '%.ready' AND modification < now() - interval '15 minutes')
  THEN 1 ELSE 0 END FROM pg_stat_archiver;
SQL
)"
[[ "$archive" == 1 ]] || archive=0
wal_bytes="$(sql <<< 'SELECT COALESCE(sum(size), 0) FROM pg_ls_waldir();' 2> /dev/null || true)"
[[ "$wal_bytes" =~ ^[0-9]+$ ]] || wal_bytes=''

# Backups: hours since the last good one, and how far back a restore can reach. A backup with a
# page checksum error does not count.
newest=0 oldest_full=0
while read -r stop type; do
  if [[ -z "$stop" ]]; then continue; fi
  if ((stop > newest)); then newest="$stop"; fi
  if [[ "$type" == full ]] && ((oldest_full == 0 || stop < oldest_full)); then oldest_full="$stop"; fi
done < <({ pgbackrest --output=json info 2> /dev/null || true; } \
  | grep -oE '"error":(true|false)|"timestamp":\{"start":[0-9]+,"stop":[0-9]+\},"type":"(full|diff|incr)"' \
  | awk -F'[:,{}"]+' '$2 == "error" { bad = ($3 == "true") } $2 == "timestamp" { if (!bad) print $6, $8; bad = 0 }')
backup_hours="$unknown"
if ((newest > 0)); then backup_hours=$(((now - newest) / 3600)); fi
window_days=0
if ((oldest_full > 0)); then window_days=$(((now - oldest_full) / 86400)); fi
# The window can only be as long as the stack is old.
expected=$(((now - ${DAYFLOW_INSTALLED_AT:-0}) / 86400 - 1))
if ((expected > 14)); then expected=14; fi
window_ok=0
if ((oldest_full > 0 && window_days >= expected)); then window_ok=1; fi

# Days since the last complete verification; a new stack counts from its installation.
verified="$(cat "$DAYFLOW_STATE_DIR/verified-at" 2> /dev/null || true)"
[[ "$verified" =~ ^[0-9]{10}$ ]] || verified="${DAYFLOW_INSTALLED_AT:-0}"

percent() { df -P "$1" 2> /dev/null | awk 'NR == 2 { sub("%", "", $5); print $5 }'; }
disk="$(percent "$DAYFLOW_DATA_DIR")"
disk="${disk:-100}"

if [[ "$gate" == true ]]; then
  ok=true
  if [[ "$archive" != 1 ]]; then note 'WAL archiving is failing or behind'; ok=false; fi
  if ((backup_hours > 26)); then note 'the last good backup is older than 26 hours'; ok=false; fi
  if ((disk >= 85)); then note "the data file system is $disk% full"; ok=false; fi
  [[ "$ok" == true ]] || exit 1
  exit 0
fi

state() {
  local id
  id="$(compose ps -q "$1" < /dev/null 2> /dev/null || true)"
  if [[ -n "$id" ]]; then bounded 30 docker inspect --format '{{.State.Health.Status}} {{.RestartCount}}' "$id" 2> /dev/null || true; fi
}
read -r backend restarts <<< "$(state backend)" || true
read -r postgres _ <<< "$(state postgres)" || true
metric BackendReady "$([[ "${backend:-}" == healthy ]] && echo 1 || echo 0)" Count
metric BackendRestarts "${restarts:-0}" Count
metric PostgresReady "$([[ "${postgres:-}" == healthy ]] && echo 1 || echo 0)" Count
metric ArchiveHealthy "$archive" Count
if [[ -n "$wal_bytes" ]]; then metric WalBytes "$wal_bytes" Bytes; fi
metric BackupAgeHours "$backup_hours" Count
metric RecoveryWindowDays "$window_days" Count
metric RecoveryWindowOk "$window_ok" Count
metric VerifyAgeDays "$(((now - verified) / 86400))" Count
metric DataDiskUsedPercent "$disk" Percent
root="$(percent /)"
metric RootDiskUsedPercent "${root:-100}" Percent
memory="$(awk '/^MemTotal:/ { total = $2 } /^MemAvailable:/ { free = $2 } END { if (total) printf "%d", 100 - 100 * free / total }' /proc/meminfo 2> /dev/null || true)"
metric MemoryUsedPercent "${memory:-100}" Percent
note 'metrics published'
