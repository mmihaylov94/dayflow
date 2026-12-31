#!/usr/bin/env bash
# Creates the application role `dayflow` when it is missing and sets its password from the mounted
# file. Used by the first start, by a password rotation and after a restore, which brings back the
# password of the restore point. The password reaches psql through the environment and is not logged
# (log_statement is none, log_min_error_statement is panic).
set -euo pipefail

DAYFLOW_ROLE_PASSWORD="$(< /etc/dayflow/database-password)"
[[ "$DAYFLOW_ROLE_PASSWORD" =~ ^[0-9a-f]{64}$ ]] || { echo 'app-role: the database password file is invalid.' >&2; exit 1; }
export DAYFLOW_ROLE_PASSWORD

psql -X -q -v ON_ERROR_STOP=1 -U postgres -d postgres <<'SQL'
\getenv password DAYFLOW_ROLE_PASSWORD
SELECT 'CREATE ROLE dayflow' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'dayflow') \gexec
ALTER ROLE dayflow LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD :'password';
SQL
