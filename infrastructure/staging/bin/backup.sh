#!/usr/bin/env bash
# Encrypted off-host backups with pgBackRest. Expired backups leave the repository only through its
# own retention (14 days, pgbackrest.conf.template).
#
# Usage: backup.sh init     Creates the repository entry (first installation; safe to repeat).
#        backup.sh full     A full backup (weekly).
#        backup.sh diff     The changes since the last full backup (daily).
#        backup.sh check    Forces a WAL segment through the archive and waits for it (daily).
#        backup.sh verify   Reads the repository and checks every file's checksum (weekly).
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
load_settings
take_lock
case "${1:-}" in
  init)
    COMPOSE_LIMIT=300 pgbackrest stanza-create || die 'the backup repository could not be created'
    COMPOSE_LIMIT=300 pgbackrest check || die 'the WAL archive check failed'
    ;;
  full | diff)
    COMPOSE_LIMIT=7200 pgbackrest --type="$1" backup || die "the $1 backup failed"
    metric BackupSuccess 1 Count
    ;;
  check)
    COMPOSE_LIMIT=300 pgbackrest check || die 'the WAL archive check failed'
    metric ArchiveCheckSuccess 1 Count
    ;;
  verify)
    # Without --verbose it prints nothing when all is well, which also a failed read would do.
    report="$(COMPOSE_LIMIT=7200 pgbackrest --output=text --verbose verify)" || die 'the repository verification failed'
    printf '%s\n' "$report"
    if ! grep -Eq '^status: ok' <<< "$report" || grep -Eq 'status: (error|invalid|manifest missing)' <<< "$report"; then
      die 'the repository verification found errors'
    fi
    date -u +%s > "$DAYFLOW_STATE_DIR/verified-at"
    ;;
  *) die 'usage: backup.sh init | full | diff | check | verify' ;;
esac
note "backup.sh $1 finished"
