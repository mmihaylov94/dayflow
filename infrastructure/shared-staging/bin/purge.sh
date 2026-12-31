#!/usr/bin/env bash
# The hourly account purge (accounts whose 30-day grace period has ended). After a restore it stays
# off until the operator has checked every pending deletion, because the restore may have brought a
# cancelled deletion back (RECOVERY.md).
#
# Usage: purge.sh                        Runs the purge once (dayflow-purge.timer).
#        purge.sh --list-pending         Lists every pending deletion: account, address, deadline.
#        purge.sh --keep <account-id>    Removes the pending deletion of one account.
#        purge.sh --confirm-pending <n>  States that the n pending deletions are right; the purge
#                                        starts again.
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
load_settings
[[ -n "$DAYFLOW_BACKEND_IMAGE" ]] || die 'no release is recorded'
take_lock
hold="$DAYFLOW_STATE_DIR/purge-hold"

case "${1:-}" in
  '')
    [[ ! -e "$DAYFLOW_STATE_DIR/closed" ]] || die "closed for recovery"
    # No success metric, so the alarm for a missing purge reminds the operator.
    if [[ -e "$hold" ]]; then note 'held after a restore; nothing was purged (purge.sh --list-pending)'; exit 0; fi
    if [[ -n "$DAYFLOW_MAINTENANCE" ]]; then note 'a maintenance did not finish; nothing was purged'; exit 0; fi
    compose run --rm -T purge < /dev/null || die 'the account purge failed'
    metric PurgeSuccess 1 Count
    ;;
  --list-pending)
    # For the operator's terminal only: the output holds addresses.
    [[ -t 1 ]] || die '--list-pending prints addresses and needs a terminal'
    sql <<< 'SELECT id, email, purge_at FROM accounts WHERE purge_at IS NOT NULL ORDER BY purge_at;'
    ;;
  --keep)
    [[ "${2:-}" =~ ^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$ ]] || die 'usage: purge.sh --keep <account-id>'
    # What a cancellation by the user does (Sessions.cancelDeletion).
    changed="$(sql <<SQL
WITH kept AS (UPDATE accounts SET purge_at = NULL, updated_at = now() WHERE id = '$2' AND purge_at IS NOT NULL RETURNING id),
  proofs AS (DELETE FROM cancellations WHERE account_id IN (SELECT id FROM kept)),
  markers AS (DELETE FROM deleted_sessions WHERE account_id IN (SELECT id FROM kept))
SELECT count(*) FROM kept;
SQL
)"
    [[ "$changed" == 1 ]] || die 'this account has no pending deletion'
    note 'the pending deletion was removed'
    ;;
  --confirm-pending)
    [[ -e "$hold" ]] || die 'the purge is not held'
    [[ ! -e "$DAYFLOW_STATE_DIR/closed" ]] || die 'open the stack first (stack.sh open)'
    pending="$(sql <<< 'SELECT count(*) FROM accounts WHERE purge_at IS NOT NULL;')"
    [[ "${2:-}" == "$pending" ]] || die "$pending deletions are pending; check them, then confirm that number"
    rm -f "$hold"
    bounded 60 systemctl start dayflow-purge.timer
    note 'the hourly purge runs again'
    ;;
  *) die 'usage: purge.sh [--list-pending | --keep <account-id> | --confirm-pending <n>]' ;;
esac
