#!/usr/bin/env bash
# Reads every parameter of parameters.tsv from Parameter Store, checks all of them, then writes the
# configuration files to DAYFLOW_RUNTIME_DIR (memory, gone after a reboot). Nothing is written when
# one value is wrong; messages name the parameter, never its value.
#
# Usage: render-config.sh
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
load_settings

declare -A stored=() fill=()
if ! listing="$(bounded 60 aws ssm get-parameters-by-path --region "$DAYFLOW_REGION" --path "$DAYFLOW_PARAMETER_PREFIX" \
  --recursive --with-decryption --query 'Parameters[].[Name,Value]' --output text < /dev/null 2> /dev/null)"; then
  die 'Parameter Store could not be read (check the instance role, the region and the prefix)'
fi
while IFS=$'\t' read -r name value; do
  if [[ -n "$name" ]]; then stored["${name#"$DAYFLOW_PARAMETER_PREFIX/"}"]="$value"; fi
done < <(printf '%s\n' "$listing")
unset listing

wrong=()
while IFS=$'\t' read -r name _type required variable _consumers pattern _rest; do
  if [[ -z "$name" || "$name" == \#* ]]; then continue; fi
  value="${stored[$name]:-}"
  unset "stored[$name]"
  fill[$variable]="$value"
  if [[ -z "$value" ]]; then
    if [[ "$required" == yes ]]; then wrong+=("$name (missing)"); fi
  elif [[ ! "$value" =~ $pattern ]]; then
    wrong+=("$name (invalid)")
  fi
done < "$BUNDLE_DIR/parameters.tsv"
for name in "${!stored[@]}"; do wrong+=("${name//[^A-Za-z0-9._\/-]/?} (unknown)"); done
# Gmail refuses or rewrites another sender than the authenticated account.
if [[ "${fill[SMTP_FROM]}" != "${fill[SMTP_USER]}" ]]; then wrong+=('smtp-from (must equal smtp-user)'); fi
if ((${#wrong[@]} > 0)); then
  printf 'dayflow: parameter %s\n' "${wrong[@]}" >&2
  die 'the configuration is not valid; nothing was changed'
fi

fill[SMTP_HOST]="$DAYFLOW_SMTP_HOST"
fill[TRUSTED_PROXY]="$DAYFLOW_PROXY_ADDRESS"
fill[DB_ADDRESS]="$DAYFLOW_DB_ADDRESS"
[[ "${fill[RUNTIME_PASSWORD]}" != "${fill[MIGRATOR_PASSWORD]}" ]] || die 'use distinct database passwords'

# render <template> <file> <owner>: replaces each @NAME@ once, without looking at inserted values
# again. A line whose optional value is absent is left out.
render() {
  local line text skip target="$DAYFLOW_RUNTIME_DIR/$2.new"
  : > "$target"
  while IFS= read -r line || [[ -n "$line" ]]; do
    text='' skip=false
    while [[ "$line" =~ ^([^@]*)@([A-Z_]+)@(.*)$ ]]; do
      [[ -v "fill[${BASH_REMATCH[2]}]" ]] || die "$1 uses the unknown variable ${BASH_REMATCH[2]}"
      if [[ -z "${fill[${BASH_REMATCH[2]}]}" ]]; then skip=true; fi
      text+="${BASH_REMATCH[1]}${fill[${BASH_REMATCH[2]}]}"
      line="${BASH_REMATCH[3]}"
    done
    if [[ "$skip" == false ]]; then printf '%s\n' "$text$line" >> "$target"; fi
  done < <(if [[ "$1" == - ]]; then printf '%s\n' "$4"; else cat "$BUNDLE_DIR/$1"; fi)
  chown "$3" "$target"
  chmod 0400 "$target"
}

mkdir -p "$DAYFLOW_RUNTIME_DIR"
chmod 0700 "$DAYFLOW_RUNTIME_DIR"
render config/backend.env.template backend.env 0:0
render config/migrate.env.template migrate.env 0:0
for name in backend.env migrate.env; do
  # -T: never into a directory of that name.
  mv -fT "$DAYFLOW_RUNTIME_DIR/$name.new" "$DAYFLOW_RUNTIME_DIR/$name"
done
note 'the configuration was read, checked and written'
