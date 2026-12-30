# PostgreSQL 18 with pgBackRest. Build from this directory:
#   docker build -f postgres.Dockerfile .
# The base equals POSTGRES_IMAGE of the integration tests (infra:staging:validate checks it).
FROM postgres:18.7@sha256:768da55bc59463b98ff61568830df30af8bd092a37cd58b96de65ce3ceb8b2a1
# PGDG's archive repository keeps every version, so this pin still resolves after the next release.
# apt verifies it with the PGDG key that the base image carries.
ARG PGBACKREST_VERSION=2.60.2-1.pgdg13+1
RUN set -eux; \
  list=/etc/apt/sources.list.d/pgdg-archive.list; \
  apt-get update; \
  apt-get install -y --no-install-recommends ca-certificates; \
  echo 'deb [ signed-by=/usr/local/share/keyrings/postgres.gpg.asc ] https://apt-archive.postgresql.org/pub/repos/apt trixie-pgdg-archive main' > "$list"; \
  apt-get update; \
  apt-get install -y --no-install-recommends "pgbackrest=$PGBACKREST_VERSION"; \
  rm -rf "$list" /var/lib/apt/lists/*; \
  test "$(dpkg-query -W -f '${Version}' "postgresql-$PG_MAJOR")" = "$PG_VERSION"; \
  test "$(pgbackrest version)" = "pgBackRest ${PGBACKREST_VERSION%%-*}"
COPY postgres/postgresql.conf /etc/dayflow/postgresql.conf
COPY --chmod=0755 postgres/app-role.sh /usr/local/bin/dayflow-app-role
COPY --chmod=0755 postgres/init-roles.sh /docker-entrypoint-initdb.d/10-dayflow.sh
USER postgres
CMD ["postgres", "-c", "config_file=/etc/dayflow/postgresql.conf"]
