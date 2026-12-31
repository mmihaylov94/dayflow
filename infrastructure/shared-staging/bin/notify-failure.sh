#!/usr/bin/env bash
# Sends one alert to the owner. It names the failed operation only; details stay in the journal.
#
# Usage: notify-failure.sh <operation or systemd unit>   (dayflow-failure@.service)
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
load_settings
operation="${1:-unknown}"
operation="${operation//[^A-Za-z0-9@._ -]/?}"
bounded 30 aws sns publish --region "$DAYFLOW_REGION" --topic-arn "$DAYFLOW_ALERT_TOPIC_ARN" \
  --subject 'Dayflow staging: an operation failed' \
  --message "Failed: ${operation:0:100}. See journalctl on the staging host and infrastructure/shared-staging/RECOVERY.md." \
  < /dev/null > /dev/null 2>&1 || die 'the alert could not be sent'
note "alert sent for $operation"
