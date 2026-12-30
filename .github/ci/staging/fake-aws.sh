#!/usr/bin/env bash
# CI only: stands in for the AWS CLI on the staging rehearsal's host (/usr/local/sbin/aws). It holds
# no credential and contacts nothing. Parameters are the files in /run/dayflow-ci/parameters; every
# metric and alert becomes a line of /run/dayflow-ci/calls. Any other command fails, so a script
# that starts to need another AWS call is noticed.
set -euo pipefail
store=/run/dayflow-ci

# option <name>: the value after that option.
option() {
  local want="$1" previous='' argument
  for argument in "${arguments[@]}"; do
    if [[ "$previous" == "$want" ]]; then printf '%s' "$argument"; return 0; fi
    previous="$argument"
  done
  echo "fake aws: $want is missing" >&2
  exit 64
}
arguments=("$@")

case "${1:-} ${2:-}" in
  'ssm get-parameters-by-path')
    prefix="$(option --path)"
    [[ " $* " == *' --with-decryption '* && " $* " == *' --recursive '* ]] || { echo 'fake aws: secure parameters need --with-decryption and --recursive' >&2; exit 64; }
    for file in "$store"/parameters/*; do
      printf '%s/%s\t%s\n' "$prefix" "${file##*/}" "$(< "$file")"
    done
    ;;
  'cloudwatch put-metric-data') printf 'metric %s %s\n' "$(option --metric-name)" "$(option --value)" >> "$store/calls" ;;
  'sns publish') printf 'alert %s\n' "$(option --message)" >> "$store/calls" ;;
  *) echo "fake aws: unexpected command ${1:-} ${2:-}" >&2; exit 64 ;;
esac
