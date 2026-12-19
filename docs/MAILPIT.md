# Mailpit for Dayflow development

The Lenovo hosts only the mail catcher for this procedure. PostgreSQL stays where it is. Use the existing Linux Docker engine on the Windows 10 server, with Ubuntu 24.04 under WSL. Run **only** the Mailpit container below. Do not start the repository's two-service Compose stack on this server.

## Server setup

In Command Prompt on the Lenovo, check which engine handles the commands. Use the context that runs Linux containers. If Docker runs inside Ubuntu without the Windows CLI, run these same single-line Docker commands inside Ubuntu.

```bat
docker context show
docker version
docker ps -a --filter name=dayflow-mailpit
```

If a container already exists, inspect its ports and image first. Start it with `docker start dayflow-mailpit` only if they match. For a new installation use the [official image](https://mailpit.axllent.org/docs/install/docker/) pinned to the same digest as the CI stack. The [default SMTP port](https://mailpit.axllent.org/docs/configuration/smtp/) is 1025 and the [web interface and API](https://mailpit.axllent.org/docs/configuration/runtime-options/) use 8025.

```bat
docker pull axllent/mailpit:v1.35.1@sha256:1f1a10999bb1ff72519f4d2693b1e08d878dd90f3beeb6abb5ecf1889f960721
docker run -d --name dayflow-mailpit --restart unless-stopped -p 127.0.0.1:1025:1025 -p 127.0.0.1:8025:8025 axllent/mailpit:v1.35.1@sha256:1f1a10999bb1ff72519f4d2693b1e08d878dd90f3beeb6abb5ecf1889f960721
docker port dayflow-mailpit
docker exec dayflow-mailpit /mailpit readyz
curl.exe -fsS http://127.0.0.1:8025/readyz
```

Keep both bindings on loopback. Use [Docker Engine 28 or newer](https://docs.docker.com/engine/network/port-publishing/), since older releases could expose localhost ports on the same LAN. Do not publish these ports on every interface, forward them from the router, enable forwarding or relay in Mailpit, or add public firewall rules. Mail and codes are sensitive. The [restart policy](https://docs.docker.com/engine/containers/start-containers-automatically/) keeps the service across Docker restarts unless explicitly stopped. Leave message storage temporary so that restarting Mailpit clears the inbox.

**After reboot**, the engine itself must start. For Docker Desktop enable **Settings → General → Start Docker Desktop when you sign in**, sign in and repeat the readiness probes. For a standalone Docker Engine in Ubuntu with systemd, enable its existing service inside Ubuntu with `sudo systemctl enable --now docker.service`. WSL must also be running. For unattended startup, the server owner can create a Windows Task Scheduler task triggered **At startup** under the Windows account that owns the distribution, select **Run whether user is logged on or not**, and run `wsl.exe` with arguments `-d Ubuntu-24.04 --exec /usr/bin/sleep infinity`. Verify the distribution name with `wsl -l -v` first. Disable the task's execution time limit. Do not enable a second engine when using Desktop integration. A Desktop sign-in launch alone does not provide pre-login service. Confirm the probes from Windows after reboot before relying on automatic startup.

## Development PC

Use an existing, authorized SSH connection to the Lenovo that can reach both loopback ports. Verify the server host key with the owner. Restrict SSH to the development PC on the private LAN. If SSH is unavailable, have the server owner arrange a private tunnel before proceeding. No inbound Mailpit rules are needed. In Command Prompt replace `user@lenovo` with the SSH destination and keep the window open.

```bat
ssh -NT -o ExitOnForwardFailure=yes -L 127.0.0.1:1025:127.0.0.1:1025 -L 127.0.0.1:8025:127.0.0.1:8025 user@lenovo
```

In another Command Prompt check both ports. Open <http://127.0.0.1:8025> in a browser. Generate a secret locally, copy it into the ignored backend file and clear the clipboard. Do not paste it in chat or commit it.

```bat
curl.exe -fsS http://127.0.0.1:8025/readyz
powershell -NoProfile -Command "Test-NetConnection 127.0.0.1 -Port 1025 -InformationLevel Quiet"
node -e "process.stdout.write(require('node:crypto').randomBytes(32).toString('hex'))" | clip
notepad apps\backend\.env
```

Append these settings once, preserving both database URLs. Replace the secret placeholder and set the comma-separated invitations to addresses you control. For development mail capture use reserved test addresses. Sender and recipients must be bare addresses.

```dotenv
AUTH_SECRET=<paste-64-random-hex-digits>
REGISTRATION_EMAILS=invitee@example.invalid
SMTP_HOST=127.0.0.1
SMTP_PORT=1025
SMTP_SECURITY=plain
SMTP_FROM=dayflow@example.invalid
```

The required settings are `AUTH_SECRET`, `REGISTRATION_EMAILS`, `SMTP_HOST`, `SMTP_FROM` and the existing `DATABASE_URL`. Port defaults to 1025. Security defaults to required STARTTLS. Use explicit `plain` only over the local tunnel or isolated loopback. For a TLS-enabled catcher, set `SMTP_HOST` to the verified certificate hostname, use `starttls` or implicit `tls` and set both `SMTP_USER` and `SMTP_PASSWORD` if authentication is enabled. Never disable certificate validation. Keep the same secret across restarts. Changing it invalidates outstanding code proofs and resets keyed limit history.

After merge, follow the [development migration and startup procedure](../apps/backend/AGENTS.md#databases) on main. The health probes do not insert data. To check mail separately without adding a development account, run the following from the repository root with the tunnel open and the backend built. This sends a synthetic notice only to the loopback catcher using explicit settings. It does not read a database or the local environment file.

```bat
pnpm --dir apps/backend run mail:probe
```

Look for a Dayflow verification lock notice in Mailpit. The CI smoke separately registers a disposable identity and verifies its code against the API. External integration tests always use an isolated mail double.

## Troubleshooting

- If the ports are occupied, check `netstat -ano | findstr ":1025 :8025"` on both hosts. Avoid a collision with the optional local Compose stack. Change the local SSH port and matching backend setting together if necessary. The standalone `mail:probe` always uses `127.0.0.1:1025`. Confirm that this port reaches Mailpit before running it. Skip the probe if another service owns that port.
- If Linux readiness works but the Windows probe fails, check the selected engine, WSL localhost forwarding and the SSH destination's loopback access. Verify the Windows probe before opening the tunnel. Keep the ports private.
- If mail is missing, verify the tunnel, the exact invitation and the sender. A generic accepted response also covers capped requests and ineligible addresses. A fixed delivery failure log contains no message contents. Check the security mode, then request a new code within the limits. Only the latest code works.
- If the service stays down after a restart, check `docker ps -a`, the Docker startup method and `docker inspect --format "{{.HostConfig.RestartPolicy.Name}}" dayflow-mailpit`. Start an intentionally stopped container explicitly. Do not share mail, credentials, private host details or raw container logs.
