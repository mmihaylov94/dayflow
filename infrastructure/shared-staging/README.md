# Dayflow on the shared EC2 host

Use this directory under `/opt/dayflow`. The only long-running Dayflow container is the API.
Compose runs migrations and applies table grants first. PostgreSQL 18 and Traefik stay in their
own projects. No AWS credentials, public database port, second cluster or notification service.

## Once

1. After merge, run **Publish Dayflow backend** on `main` in GitHub Actions. The workflow pushes
   `ghcr.io/mmihaylov94/dayflow-backend` with both the commit SHA and `latest`. Make the package
   public for anonymous pulls or use `docker login ghcr.io` with package read access if private.
2. In Cloudflare, point `dayflow-api.mihaylov.io` at the server, DNS only. Traefik terminates TLS.
3. Copy this directory including `.env.example`. Choose unused bridge ranges. Example for the
   supplied addresses (containers named `postgres` and `traefik`):

```sh
cd /opt/dayflow
docker network create --internal --subnet 172.30.240.0/28 dayflow-db
docker network connect --ip 172.30.240.2 --alias postgres dayflow-db postgres
docker network create --subnet 172.30.243.0/28 --ip-range 172.30.243.8/29 dayflow-proxy
docker network connect --ip 172.30.243.2 dayflow-proxy traefik
install -m 600 .env.example .env
```

   Keep these network attachments in the existing projects when recreating their containers.
   Keep the original networks. Traefik needs its Docker provider enabled.
4. Fill `.env` once. Use independent random hex values for both passwords and the auth secret.
   Set the Gmail account and app password, comma-separated invited addresses, Google Web client
   ID and the existing Traefik HTTPS entrypoint and resolver names. Never commit `.env`.
5. For a fresh database run `postgres/bootstrap.sql` once as cluster admin through psql in the
   maintenance database. If already provisioned, check the same ownership and grants instead.
   Put the rules in `postgres/pg_hba.conf.example` before general host rules, substituting
   `API_IP` and `MIGRATE_IP`. Reload PostgreSQL. From a local admin psql session use
   `\password dayflow_runtime` and `\password dayflow_migrator` with the corresponding values,
   then `ALTER ROLE dayflow_runtime LOGIN;` and `ALTER ROLE dayflow_migrator LOGIN;`.

## Start

```sh
cd /opt/dayflow
docker compose pull
docker compose up -d
docker compose ps -a
```

Expect `migrate` to exit with code 0 and `backend` to become healthy. For an update, pull,
then `docker compose stop backend` before `docker compose up -d` so migration and API memory
limits do not overlap. Set `DAYFLOW_IMAGE` to the full
image with a commit tag to pin a release. Use an earlier image only with a compatible schema.
Existing host snapshots are the only backup. Recover Dayflow separately from an isolated snapshot
copy, never roll back the shared cluster for one application.

For expired account deletions add one host cron entry (user with Docker access):
```cron
17 * * * * cd /opt/dayflow && docker compose exec -T backend node dist/purge.js
```

## Releasing 3.1.0

Follow the [3.1.0 release steps](../../docs/STAGING_RUNBOOK.md#310): backup, backend first, then the phone. Once the phone is
updated, neither should go back.

## Update the phone

Register `app.dayflow` and the original debug signing certificate SHA-1 in the Google project.
Use the same public Web client ID as the backend. On the original laptop export the planner,
keep the existing keystore, then run in `apps/mobile` from Command Prompt:

```bat
gradlew.bat :androidApp:assembleEverydayDebug -Pdayflow.everyday.googleServerClientId=<web-client-id>
adb install -r androidApp\build\outputs\apk\everyday\debug\androidApp-everyday-debug.apk
```

Replace the entire placeholder. If the signature differs, stop. Uninstalling erases the planner.
From 3.1.0 a signed-in app needs no further step. A planner that belongs to no account is added after sign-in, or the
app asks whose tasks they are. In 3.0.0, review the data transfer choice before confirming an upload or replacement.
