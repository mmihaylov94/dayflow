#!/usr/bin/env bash
# Runs once, when the image initializes an empty data directory: the application role, its database,
# and no password for the superuser, which only connects through the container's local socket.
set -euo pipefail

dayflow-app-role
psql -X -q -v ON_ERROR_STOP=1 -U postgres -d postgres <<'SQL'
CREATE DATABASE dayflow OWNER dayflow;
REVOKE CONNECT, TEMPORARY ON DATABASE dayflow FROM PUBLIC;
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
ALTER ROLE postgres PASSWORD NULL;
SQL
