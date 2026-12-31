# Private staging

One Dayflow backend and one PostgreSQL 18 container on an existing Linux host that also runs other
applications. Nothing here is deployed yet: this directory is prepared and checked without a host.
Restores and every failure procedure are in [RECOVERY.md](RECOVERY.md). The owner's steps, with every
command in order, are in the [staging runbook](../../docs/STAGING_RUNBOOK.md).

- Check it with `pnpm run infra:staging:validate`. It needs neither Docker nor AWS nor a secret.
- No live value belongs in this directory; the repository is public. Secrets are only in Parameter
  Store ([parameters.tsv](parameters.tsv)), host settings only in `/etc/dayflow/host.env`.

| Path | Content |
| --- | --- |
| `compose*.yaml` | The stack, one overlay per kind of proxy, CloudWatch logs, the isolated restore |
| `*.Dockerfile` | The backend image (serves, migrates, purges) and PostgreSQL with pgBackRest |
| `bin/` | Everything an operator or the deployment runs; each script starts with its usage |
| `systemd/` | Start after a boot, backups, hourly purge, measurements, failure alerts |
| `aws/` | CloudFormation: `foundation`, `monitoring`, and `uptime` (us-east-1 only) |
| `schema-compat.txt` | For each migration: can the previous backend version work with it? |
| `VERSION` | Raise it when an image needs another version of these files; deployments then stop until the host has them |

## Networks and trust

- `dayflow-private` is internal. Only the backend and the two jobs may connect to PostgreSQL, from
  fixed addresses (`pg_hba.conf`). PostgreSQL publishes no port.
- `dayflow-egress` holds only PostgreSQL, for S3. `dayflow-edge` holds only the backend, for the
  proxy, mail and Google.
- The backend believes `X-Forwarded-For` only from one address: the gateway of `dayflow-edge` when
  the proxy runs on the host, or `DAYFLOW_PROXY_ADDRESS` when it is a container.
- Remaining risk: with a host proxy, every process on the host can reach `127.0.0.1` and the
  gateway, so it can call the backend directly and choose the address that the rate limits count.
  It still needs a valid session.
- **Who can read every secret:** root on the host, and anybody in the `docker` group. Without more
  protection also **every other process on the host**, and every container with `network_mode: host`:
  the metadata service gives them the credentials of the instance role, and hop limit 1 does not stop
  them. That role reads all parameters, so also the backup key and `backup-cipher-pass`, and with them
  the whole history of the database. One attacked application on the host is enough. So only root may reach
  the metadata service (D-210), and that must be in force before the role gets its policy (adaptation point 4).

## Adaptation points

Decide these from the audit of the existing host, before anything is changed there:

1. **Proxy.** On the host: `DAYFLOW_PROXY_MODE=host`. In a container: `network`, with a dedicated
   network that only the proxy and the backend join, and a fixed proxy address. Create it with a range
   for the other addresses, so the backend can never take the one of the proxy: `docker network create
   --subnet 172.30.243.0/28 --ip-range 172.30.243.8/29 dayflow-proxy`. nginx looks up the backend's
   name only when it starts or reloads: if it answers 502 after a release, reload it. Copy the server
   block of [proxy/nginx.conf.example](proxy/nginx.conf.example) into the existing proxy and keep its limits. If a CDN or
   another proxy stands in front, stop: the client address then needs a new decision.
2. **Networks.** Three unused private `/28` networks (`DAYFLOW_*_PREFIX`).
3. **Storage.** A separate file system for `DAYFLOW_DATA_DIR`. `preflight.sh` refuses the root disk.
   Images stay on Docker's disk, which the other applications share: `preflight.sh` wants 3 GiB free there.
4. **Instance role.** Attach the managed policy `<prefix>-instance` to the role that the instance
   already has; never replace that role. **Stop condition:** containers must not reach the instance
   metadata service, because the role can read Dayflow's secrets. Require IMDSv2 with hop limit 1.
   If another application needs a larger limit or IMDSv1, do not deploy: that needs a decision.
   One remedy to decide on is a firewall rule for all containers, which also cuts off every other
   application's containers: `iptables -I DOCKER-USER -d 169.254.169.254 -p tcp -j REJECT
   --reject-with tcp-reset`. It is lost at a reboot, so it needs a unit that sets it before Docker
   starts containers. `preflight.sh` tests this from a container on `bridge`, `dayflow-egress` and
   `dayflow-edge`. It stops when the service is reachable, and also when the answer is unclear; the
   message then names the two results.
   **On the host itself only root may reach the service** (D-210, [rule by AWS](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/instance-metadata-limiting-access.html)).
   Otherwise every program without root, and every container with `network_mode: host`, would reach it.
   `systemd/dayflow-metadata.service` sets that rule at every start, once it is enabled (runbook, step B9).
   `preflight.sh` asks the service as the user `nobody` and stops if it gets any answer. The rule cuts off
   every other program that uses the role without being root, so look for those first (runbook, step A5). It does not
   stop a host-network container that runs as root. It covers only IPv4: the IPv6 endpoint must stay
   [disabled](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/configuring-IMDS-existing-instances.html), its default. Another firewall
   program may remove the rule, so check it after each reboot and every month.
5. **Memory.** The containers may use up to 768 MB each. Check that the host has it to spare.

### Exceptions to the metadata rule

Only for another application that needs the instance role, does not run as root and cannot get credentials of its own. One user
for each exception, never a group, never a user that Dayflow uses and never `nobody`, which the checks use. That user can then read all of Dayflow's
secrets, so write down who it is and why (runbook, step A5).

`sudo systemctl edit dayflow-metadata.service` opens a file that survives a new version of the unit:

```ini
[Service]
ExecStart=/usr/sbin/iptables --wait 10 --insert OUTPUT --proto tcp --destination 169.254.169.254 --match owner --uid-owner <user> --jump ACCEPT
ExecStop=-/usr/sbin/iptables --wait 10 --delete OUTPUT --proto tcp --destination 169.254.169.254 --match owner --uid-owner <user> --jump ACCEPT
```

Then `sudo systemctl restart dayflow-metadata.service` and the check of step B9. During the restart every program can reach the
service for a moment: do it before the role gets its policy, or detach the policy first.

To take an exception back, remove its two lines with the same command, but leave the line `[Service]`: systemd does not save an
empty file, and the exception would return at the next start. `systemctl cat dayflow-metadata.service` must no longer show the
two lines. Then delete only the exception's own rule. Do not stop the unit: the rule that keeps everybody else out must stay in
force. Then check as in step B9, and that this user now gets `000` too. CI does not rehearse exceptions or an active ufw.

```bash
sudo iptables --wait 10 --delete OUTPUT --proto tcp --destination 169.254.169.254 --match owner --uid-owner <user> --jump ACCEPT
```

## First installation

Every step needs the owner's approval at the time. Nothing below has been run. This is the outline; the
[staging runbook](../../docs/STAGING_RUNBOOK.md) has the exact commands and the way back for each step.

1. Create the protected GitHub environment, then deploy `aws/foundation.yaml`, confirm the alert
   mail, and create the backup user's access key by hand.
2. Create every parameter of `parameters.tsv`. Generate the 64-digit values on a trusted machine and
   store them without putting them into a command line or the shell history. Keep an offline copy of
   `backup-cipher-pass`: without it no backup can be read.
3. Install Docker Engine with Compose 2.30 or later, AWS CLI v2 and util-linux on the host if they are
   missing. Installing or restarting Docker may interrupt other applications: agree on a time.
4. Copy this directory to `/opt/dayflow/staging` (owned by root) and `host.env.example` to
   `/etc/dayflow/host.env` (mode 0600), and replace every placeholder.
5. Build the PostgreSQL image (below) and push the first backend image. *Deploy staging* does the second:
   on a host without a release its last step fails, and the image is in the registry.
6. Install and enable `systemd/dayflow-metadata.service` (adaptation point 4), without which the preflight stops. Then
   `bash /opt/dayflow/staging/bin/deploy.sh <image@digest> <revision> --first-install`. It creates
   the database and the backup repository, migrates, starts the backend and makes a full backup.
7. Copy `systemd/*` to `/etc/systemd/system`, then enable `dayflow-staging.service` and every timer.
8. Add the server block to the proxy, test its configuration, then reload it.
9. Deploy `aws/monitoring.yaml` and `aws/uptime.yaml`. Stop one timer to see a real alert arrive.
10. Rehearse a restore ([RECOVERY.md](RECOVERY.md)) before the first real data.

## Releases

- `deploy.sh <image@digest> <revision>` checks the image, the configuration, the host, the backups
  and the migrations while the old version keeps serving. If the new version does not become ready,
  the old one returns. It never reverses a migration. It prints a restore point with the time for
  `restore.sh`.
- `rollback.sh` returns to the previous release if that version can work with the schema.
- Both refuse while a stored database password is not applied: it would lock out every version.
- **From GitHub:** start the workflow *Deploy staging* on `main` with a merged revision, then approve
  it. It builds the image, or uses the one that exists, and runs `deploy.sh` on the host. To roll back,
  start it with an earlier revision or run `rollback.sh` on the host. What `deploy.sh` printed is in the
  journal of the host: `journalctl -t dayflow-deploy`. `--first-install` and
  `--maintenance` work only on the host. The workflow stops unless both required checks succeeded on
  the revision, the environment `staging` has a required reviewer and allows only `main`, and these
  repository secrets exist: `STAGING_REGION`, `STAGING_DEPLOY_ROLE_ARN`, `STAGING_BACKEND_REPOSITORY`,
  `STAGING_INSTANCE_ID`, `STAGING_DEPLOY_DOCUMENT` (outputs of `foundation.yaml`). They are identifiers;
  they are secrets because the log is public. The image is built for x86-64.
- **Classify every new migration** in `schema-compat.txt`, honestly: `compatible` means that the
  previous backend version keeps working on the new schema.
- **Maintenance procedure** for a `breaking` migration: announce a short interruption, take
  `backup.sh diff`, then run `deploy.sh … --maintenance` on the host. The backend goes before the
  migration, and the old version does not return after a failure. `release.env` records the open
  maintenance first, so also a reboot, `stack.sh` and a failed later release start only PostgreSQL, the
  purge waits and `rollback.sh` refuses. To end it, deploy a corrected version, also from GitHub and
  without `--maintenance`. If the migration was never applied, the old version is accepted again:
  deploy its image and revision from `release.env`. Otherwise restore ([RECOVERY.md](RECOVERY.md)).
- **A migration that failed or was interrupted** stops every later release until you have said what
  happened to it: [A migration did not finish](RECOVERY.md#a-migration-did-not-finish).
- **Write every migration as one transaction**: `BEGIN;` first, `COMMIT;` last. Prisma sends the statements
  one by one, so without it a failure leaves a part of them. `infra:staging:validate` checks it.
- **Old images** stay on the disk. Look at them now and then, and remove all but the two of `release.env`
  one by one. Never use `docker system prune` here, because it also takes from the other applications:

```
grep IMAGE= /var/lib/dayflow/release.env
docker image ls --digests <BackendRepositoryUri>
docker image rm <BackendRepositoryUri>@sha256:<digest>
```

**PostgreSQL image.** Built and installed by hand, because it restarts the database. Build
`postgres.Dockerfile`, push it, set `DAYFLOW_POSTGRES_IMAGE` to the new digest, run `backup.sh full`,
then `stack.sh apply-config`. Only within PostgreSQL 18; another major version needs its own plan.

## Secrets

Store the new value, then run `bin/stack.sh apply-config` at once. Each row of `parameters.tsv` names its
rotation. A wrong value stops the script before anything restarts, and the message names only the
parameter. The rendered files are in memory (`/run/dayflow`), readable by root or by the one container
that needs them. `docker inspect` shows root the backend's environment.

## Monitoring

`check.sh` publishes measurements every 5 minutes and `monitoring.yaml` holds the limits. A missing
measurement is an alarm, so a stopped host reports itself. Log filters compare the whole message. The
Route 53 check does not validate the certificate, so monitor its renewal where it is issued.

## What is proven, and where

| Claim | Evidence |
| --- | --- |
| Structure, inventory, classification, exact log filters, no live value in the files | `infra:staging:validate` |
| Order and failure paths of the scripts | The same command, with fake Docker and AWS commands |
| Reopening after a restore | Backend integration tests on PostgreSQL |
| Images, networks, both proxies, mail over STARTTLS, releases, a failed maintenance and its repair, a migration that did not finish, purge, restart | CI job *Staging stack rehearsal*, on a simulated host |
| Backups, restore to a moment and to the newest state, promotion, a restart while closed, a failed maintenance left by a restore, backup failure | CI job *Staging recovery rehearsal*, against a local S3 service |
| The deployment workflow stops without its protections | `ci-lint`, with fake commands. It never ran against AWS |
| Real mail, AWS permissions, certificate, phone, alerts | Not yet: only the live system can show them |
