# Staging runbook

> **Current staging (31 December 2026).** [Shared EC2 setup](../infrastructure/shared-staging/README.md) supersedes the dedicated AWS deployment and separate activation gate. GitHub Packages, Compose, local `.env` and shared PostgreSQL are the deployment path. Everyday now connects over HTTPS. Earlier rollout steps below are historical wherever they differ.

The steps of the release stage: from the existing server to a connected Dayflow on your own phone.
You run them yourself, one stage at a time. **Nothing here has been run.** The files are in the
repository, and CI rehearses them on a simulated host. Every sentence that says what you should see
is an expectation, not a result.

| Stage | What it does | Ends with |
| --- | --- | --- |
| [A](#stage-a-host-preflight) | Looks at the server. Changes nothing | A decision: suitable or not |
| [B](#stage-b-private-staging-provisioning) | Prepares AWS, storage, secrets, HTTPS, the host | Everything in place, nothing running |
| [C](#stage-c-deployment-and-verification) | Starts Dayflow and checks it | A staging you can sign in to |
| [D](#stage-d-recovery-and-end-to-end-checks) | Proves recovery and synchronization with invented data | The evidence for activation |
| [E](#stage-e-everyday-activation) | Turns accounts on in the everyday app | One verified APK |
| [F](#stage-f-phone-upgrade) | Upgrades the app on your phone | Your planner, connected |
| [G](#stage-g-rollback) | How to go back, at any time | The previous state, data kept |

The design, the parameters and the meaning of each script are in the
[staging README](../infrastructure/staging/README.md). Restores and alarms are in
[RECOVERY](../infrastructure/staging/RECOVERY.md). This document does not repeat them. The choices behind them are P-103 and
P-104 in [DECISIONS](DECISIONS.md#proposed-defaults-for-review), approved as D-215 and D-216.

## How to use it

- **One step, one decision.** Read the step, then decide. Commands never decide for you: a command
  that shows a plan is separate from the command that carries it out.
- **Marks.** A step with one of these marks needs your go-ahead at that moment, not earlier:
  - **[COST]** creates something that AWS bills. Look up the price for your region first.
  - **[DNS]** changes a public name.
  - **[HOST]** changes or loads the server that also runs your other applications.
  - **[ACCESS]** changes who or what may read or do something.
- **Stop** means: do not improvise, do not continue. Nothing gets better by going on.
- **Where to type.** `bat` blocks belong in *Windows Command Prompt* on your computer. `bash` blocks
  belong in the *Linux server*, after `ssh`. They are never mixed.
- **Placeholders** are in angle brackets. Replace the whole placeholder, brackets included.
- **Secrets** never go into a command, a chat, a screenshot or this repository. Where one is needed,
  the step says how to enter it.
- **Notes.** Keep a private file with the date, what you saw and every value you replaced. Each stage
  ends with what to record. Do not commit it: the repository is public.

### What CI proves, and what only you can prove

The CI jobs *Staging stack rehearsal* and *Staging recovery rehearsal* run the real scripts and
images with a fake AWS, a local S3 service, a local mail server and a test certificate. The table
[What is proven, and where](../infrastructure/staging/README.md#what-is-proven-and-where) has the details.

No simulation can show: the state of your server, AWS permissions, the DNS name, the real
certificate, delivery by Gmail, Google sign-in, alerts in your mailbox, the deploy workflow against
AWS, and your phone.

### Your computer

You need Git, the [GitHub CLI](https://cli.github.com/), OpenSSH, the Android SDK, Android Studio's
Java and [AWS CLI version 2](https://docs.aws.amazon.com/cli/latest/userguide/getting-started-install.html).
Sign in to AWS with your own administrator identity, not with an access key of the root user.

Open a new Command Prompt for each session and fill this in once. `REVISION` is the commit on `main`
that you release; you find it in [step B1](#b1-choose-the-revision).

```bat
cd /d "%USERPROFILE%\Programming\Dayflow"
set "AWS_REGION=<aws-region>"
set "INSTANCE_ID=<instance-id>"
set "SSH_HOST=<ssh-user>@<host-address>"
set "REVISION=<40-hex-commit-id>"
```

```bat
aws --version
aws sts get-caller-identity
gh auth status
ssh %SSH_HOST% "uname -a"
```

- **Expect:** version 2 of the AWS CLI, your own identity, your GitHub account, one line from the
  server.
- **Stop** if the AWS identity ends with `:root` or belongs to another account.

## Stage A: Host preflight

Goal: know the server before you change it. Every command here only reads. Some output shows private
details of your other applications: keep it in your notes.

### A1. System and container runtime

Linux server:

```bash
cat /etc/os-release
uname -m
uptime
sudo docker version
sudo docker compose version
sudo sh -c 'for tool in docker aws flock timeout mountpoint awk comm ss curl; do command -v "$tool" || echo "MISSING $tool"; done'
getent group docker
```

- **Expect:** a supported Linux, `x86_64`, Docker Engine, Compose 2.30 or later, no `MISSING` line, and
  no user or application in the group `docker` that you do not trust like root.
- **Stop** if `uname -m` is not `x86_64`: the images are built and rehearsed only for x86-64.
- A missing or old tool is not a stop. You add it in [step B8](#b8-tools-on-the-host).

### A2. Proxy and the other applications

Linux server:

```bash
sudo ss -ltnp
sudo docker ps --format 'table {{.Names}}\t{{.Image}}\t{{.Status}}\t{{.Ports}}'
systemctl list-units --type=service --state=running --no-pager
systemctl list-timers --all --no-pager
```

Find what listens on port 443. If it is nginx on the host, read its whole configuration:

```bash
sudo nginx -T
```

Write down: the proxy and whether it runs on the host or in a container, its configuration files, how
its certificates are issued and renewed, and every other application with its address.

Then record how the other applications answer today. Repeat this command for each public address.

Windows Command Prompt:

```bat
curl.exe -sS -I https://<other-application-host>/
```

- **Expect:** a proxy that you know and can edit. The staging files hold an example for **nginx**.
- **Stop** if a CDN or a second proxy stands in front: the client address then needs a new decision
  ([Adaptation points](../infrastructure/staging/README.md#adaptation-points)).
- **Stop** if the proxy is not nginx: the example must be rewritten and reviewed first.

### A3. Storage and resources

Linux server:

```bash
nproc
free -h
df -hT
lsblk -f
sudo docker stats --no-stream
sudo docker system df
```

- **Expect:** at least 1.5 GB of memory that nothing else needs. The backend and PostgreSQL may use up
  to 768 MB each; a restore drill needs up to 768 MB more while it runs. Those are limits, not
  measurements. Expect at least 3 GiB of free space on the disk that Docker uses, also later: the scripts
  stop below that, a starting value.
- **Stop** if the memory is not there. A larger instance is a decision with a cost and a restart.

### A4. Networks and ports

Linux server:

```bash
ip -brief address
ip route
sudo docker network inspect $(sudo docker network ls -q) --format '{{.Name}} {{range .IPAM.Config}}{{.Subnet}} {{end}}'
sudo ss -ltn 'sport = :3180'
```

- **Expect:** no use of `172.30.240.0/28`, `172.30.241.0/28` and `172.30.242.0/28`, and nothing on
  port 3180. If one is taken, choose other values for `host.env` in [step B10](#b10-files-and-settings-on-the-host).

Windows Command Prompt:

```bat
aws ec2 describe-instances --instance-ids %INSTANCE_ID% --query "Reservations[].Instances[].{Type:InstanceType,Arch:Architecture,Zone:Placement.AvailabilityZone,Role:IamInstanceProfile.Arn,Tokens:MetadataOptions.HttpTokens,Hops:MetadataOptions.HttpPutResponseHopLimit,Ipv6:MetadataOptions.HttpProtocolIpv6,Groups:SecurityGroups[].GroupId,Address:PublicIpAddress}"
aws ec2 describe-addresses --filters "Name=instance-id,Values=%INSTANCE_ID%"
aws ec2 describe-security-groups --group-ids <security-group-id> --query "SecurityGroups[].IpPermissions"
```

- **Expect:** an Elastic IP address, so the address survives a stop; ports 443 and 80 open; SSH only
  from addresses that you know. Ports 5432 and 3180 must not be open.
- **Expect** `Ipv6` to be `disabled`, the default. `enabled` opens the metadata service at a second address, which the rule
  of A5 and the tests of Dayflow do not cover. B7 turns it off; ask in A5 whether something needs it.
- Write down `Tokens`, `Hops`, `Ipv6` and `Role`. You need them to go back in step B7.

### A5. Who uses the metadata service

The server's role will be able to read Dayflow's secrets. Containers must therefore not reach the
instance metadata service, and [step B7](#b7-close-the-metadata-service-to-containers) closes it. Find
out first whether something uses the old, token-free form. AWS counts it in the metric
[`MetadataNoToken`](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/instance-metadata-transition-to-version-2.html).

Windows Command Prompt:

```bat
aws cloudwatch get-metric-statistics --namespace AWS/EC2 --metric-name MetadataNoToken --dimensions Name=InstanceId,Value=%INSTANCE_ID% --start-time <yyyy-mm-dd-two-weeks-ago>T00:00:00Z --end-time <yyyy-mm-dd-today>T00:00:00Z --period 86400 --statistics Sum
```

- **Expect:** a sum of 0 on every day. Also ask yourself whether another container uses AWS through the
  server's role: this metric does not show that.
- **Stop** if there are calls, or if another container needs the role. Then decide between changing
  that application and the firewall rule for containers in the
  [README](../infrastructure/staging/README.md#adaptation-points).

Step B7 closes the service to containers with a network of their own. It does **not** close it to the
server's own programs, also those without root, nor to containers in the host's network. Each of them
could take the server's role, read every Dayflow secret and with the backup key the whole history of the
database. So it is decided (D-210) that **only root may use the service**, with a firewall rule that you install in
[step B9](#b9-give-the-server-its-permissions). The preflight stops without it. CI rehearses the rule, not your server.

Before that, find out what the rule would break. First what runs without root, or in the host's network. Linux server:

```bash
ps -eo user:32,comm --no-headers | grep -v '^root ' | sort | uniq -c
sudo docker ps -q | xargs -r sudo docker inspect --format '{{.Name}} network={{.HostConfig.NetworkMode}} user={{.Config.User}}'
```

- **Expect:** in the first list only services of the system itself, in the second no `network=host`.
- For every application of yours, the proxy, a database and every `network=host` container, look in its settings for
  AWS: a bucket, a region, an AWS library, the `aws` command in a script. One that uses AWS **without** keys of its own
  uses the server's role. Look at the scheduled jobs of ordinary users too. Write down each application and what you found.
- **An application that needs the role** should preferably get another way: keys of its own for only what it needs. If that
  is not possible, make an exception for the one user it runs as
  ([README](../infrastructure/staging/README.md#exceptions-to-the-metadata-rule)). That user can then read
  everything that Dayflow stores. Write down the user, the application, the reason and the date.
- **Stop** if you cannot find out what an application uses, or if a `network=host` container runs as root: the rule does
  not hold that container. Change it, or give Dayflow a server of its own.

### A6. A way back for the server itself

Dayflow's scripts never touch your other applications. You can still damage the server by mistake, for
example in the proxy configuration. Check that you have a recent copy that you could restore, and that
you know how.

**[COST]** If you have none, create a snapshot of the root volume. Go-ahead first.

Windows Command Prompt:

```bat
aws ec2 create-snapshot --volume-id <root-volume-id> --description "Before Dayflow staging"
aws ec2 describe-snapshots --snapshot-ids <snapshot-id> --query "Snapshots[].[State,Progress]" --output text
```

- **Expect:** `completed 100%`. A snapshot of a running server is like a copy after a power cut: good
  as a last resort, not a replacement for the backups of your applications.

**Record for stage A:** the answers above and one line: suitable, or not and why.

## Stage B: Private staging provisioning

Goal: everything is in place and nothing runs. Do the steps in order; some protect later ones.

### B1. Choose the revision

Windows Command Prompt:

```bat
git switch main
git pull --ff-only
git status --short
git rev-parse HEAD
```

Put the 40 digits into `REVISION`, then look at its checks:

```bat
gh run list --commit %REVISION%
```

- **Expect:** no local changes, and *Android CI* and *Backend CI* both successful on this commit.
- **Stop** if a run failed or is missing. The deploy workflow would refuse the revision too.

This commit is what staging runs; scripts and workflow know it only by its 40 digits and by the image digest. Once you
have approved it as a candidate, it also gets a **release tag** (D-211): `v3.0.0-rc.1` for the first one. Every later
revision on staging gets the next number. A tag is never moved or used again. It starts no workflow. The commands, on the
branch `main`:

```bat
git tag -a v3.0.0-rc.1 %REVISION% -m "Dayflow 3.0.0, first staging candidate"
git push origin v3.0.0-rc.1
```

### B2. Protect the GitHub environment

**[ACCESS]** Do this before B3: the AWS role of B3 trusts this environment.

In the repository on GitHub: *Settings → Environments → New environment*, name `staging`.

1. Turn on *Required reviewers* and add yourself. Leave *Prevent self-review* off, or you can never
   approve your own release.
2. Under *Deployment branches and tags* choose *Selected branches and tags*, then add the branch `main`
   and nothing else.
3. Turn **off** *Allow administrators to bypass configured protection rules*. It is on by default, and you are
   an administrator: with it, one click releases without the approval.
4. Save. ([GitHub's description](https://docs.github.com/en/actions/how-tos/deploy/configure-and-manage-deployments/manage-environments))

Windows Command Prompt:

```bat
gh api repos/mmihaylov94/dayflow/environments/staging --jq "[.protection_rules[].type]"
gh api repos/mmihaylov94/dayflow/environments/staging --jq ".can_admins_bypass"
gh api repos/mmihaylov94/dayflow/environments/staging/deployment-branch-policies --jq "[.branch_policies[].name]"
```

- **Expect:** a list with `required_reviewers`, then `false`, then exactly `["main"]`. The deploy workflow checks
  the first and the last by itself, but not the second.
- **Go back:** delete the environment on the same page.

### B3. The AWS foundation

**[COST] [ACCESS]** This creates two image repositories, the backup bucket, a log group, an alert topic,
a backup user, a policy for the server and a role for GitHub. It changes nothing that exists.

An AWS account can hold only one identity provider for GitHub. Look whether you have one:

Windows Command Prompt:

```bat
aws iam list-open-id-connect-providers
aws cloudformation validate-template --template-body file://infrastructure/staging/aws/foundation.yaml
```

If the list has an entry that ends with `token.actions.githubusercontent.com`, copy its ARN and add
`GitHubOidcProviderArn=<oidc-provider-arn>` at the end of the next command. This command only writes a
plan:

```bat
aws cloudformation deploy --stack-name dayflow-staging-foundation --template-file infrastructure\staging\aws\foundation.yaml --capabilities CAPABILITY_NAMED_IAM --no-execute-changeset --parameter-overrides BackupBucketName=<new-bucket-name> AlertEmail=<alert-address> InstanceId=%INSTANCE_ID% GitHubRepository=mmihaylov94/dayflow
```

It prints a command with the name of the change set. Read the plan:

```bat
aws cloudformation describe-change-set --change-set-name <change-set-arn> --query "Changes[].ResourceChange.[Action,ResourceType,LogicalResourceId]" --output table
```

- **Expect:** only `Add`.
- **Stop** if anything says `Modify` or `Remove`.

Go-ahead. Then carry it out:

```bat
aws cloudformation execute-change-set --change-set-name <change-set-arn>
aws cloudformation wait stack-create-complete --stack-name dayflow-staging-foundation
aws cloudformation describe-stacks --stack-name dayflow-staging-foundation --query "Stacks[].Outputs[].[OutputKey,OutputValue]" --output table
```

- **Expect:** eight outputs. Copy them to your notes.
- AWS sends a mail to confirm the alert address. Open it and confirm. Without that no alert arrives.
- **Go back:** `aws cloudformation delete-stack --stack-name dayflow-staging-foundation`. The bucket, the
  image repositories and the log group stay on purpose; remove them by hand only when you are sure.

### B4. Gmail and Google

**Gmail.** An app password needs
[2-Step Verification](https://support.google.com/accounts/answer/185833) on the sending account. Create
one in the Google account and keep the page open for the next step. It has 16 characters; the spaces do not
belong to it. A personal account may send
[500 messages a day](https://support.google.com/mail/answer/22839), which is far more than invited
testing needs.

**Google sign-in.** Follow [Configure Google Cloud](GOOGLE_SETUP.md#configure-google-cloud) in a **new**
project for staging. Create its Web client and an Android client for `app.dayflow.dev`.

- **Stop** if Google refuses the Android client because the application ID and SHA-1 are in use. The
  pair is then still in the development project. Moving it means deleting it there, and Google sign-in
  in the local development build stops until you decide what to do
  ([Staging clients](GOOGLE_SETUP.md#staging-clients)). Google keeps a deleted client
  [restorable for 30 days](https://support.google.com/cloud/answer/15549257).
- You can postpone Google: without its parameter, only Google sign-in is off.

### B5. Secrets

**[ACCESS]** Create an access key for the user `dayflow-staging-backup`: AWS console, *IAM → Users →
dayflow-staging-backup → Security credentials → Create access key*. Leave the page open. The secret
half is shown only once.

Create the parameters in *Systems Manager → Parameter Store → Create parameter*, in the region of the
server. The full list with formats is [parameters.tsv](../infrastructure/staging/parameters.tsv). The name is
`/dayflow/staging/` plus the first column, for example `/dayflow/staging/auth-secret`.

- Type *SecureString* with the default key `alias/aws/ssm`. Only `google-web-client-id` is a *String*.
- Three values are 64 random digits: `database-password`, `auth-secret` and `backup-cipher-pass`. Make a
  new one for each. This puts one on the clipboard without showing it:

Windows Command Prompt:

```bat
"C:\Program Files\Git\usr\bin\openssl.exe" rand -hex 32 | clip
```

- Paste it, then delete the empty line that follows it. Windows can keep and synchronize a clipboard
  history (*Settings → System → Clipboard*): turn both off before, or clear it afterwards.
- `registration-emails`: separated by commas, no spaces. Each account is new only once, so plan them now:
  - your own address. Use it for nothing before [step F6](#f6-your-account-and-whose-data-it-is);
  - at least five test addresses for stages C and D. One is a Google account (C5); one is used for nothing before
    [step D6](#d6-a-copy-of-your-real-data); [step D3](#d3-migration-and-account-wide-restore) needs a new, empty account for each of its parts;
  - one more **Google** account for [step E6](#e6-the-new-apk-on-an-emulator), used for nothing before. Each repetition of
    E6 needs another one. To add an address later, store the longer list, then run `stack.sh apply-config`.
- **Write `backup-cipher-pass` down and keep it away from AWS**, for example in your password manager and
  on paper. Without it no backup can ever be read.

Check the names. This command shows no value:

```bat
aws ssm get-parameters-by-path --path /dayflow/staging --query "Parameters[].[Name,Type]" --output table
```

- **Expect:** ten names, or nine without Google.
- **Go back:** delete the parameters and the access key.

### B6. Storage

**[COST] [HOST]** Dayflow's database needs a file system of its own; the scripts refuse the root disk.
Choose a size with room for two copies of the database plus its log. For one person 20 GiB is a
generous **starting value, not a measurement**; a volume can grow later.

Go-ahead. Windows Command Prompt (the zone is in your notes from A4):

```bat
aws ec2 create-volume --availability-zone <availability-zone> --size <size-in-gib> --volume-type gp3 --encrypted --tag-specifications "ResourceType=volume,Tags=[{Key=Name,Value=dayflow-staging-data}]"
aws ec2 wait volume-available --volume-ids <volume-id>
```

Linux server, before attaching:

```bash
lsblk
```

Windows Command Prompt:

```bat
aws ec2 attach-volume --volume-id <volume-id> --instance-id %INSTANCE_ID% --device /dev/sdf
```

Linux server. The new line in `lsblk` is the volume; its name is often not `sdf`:

```bash
lsblk
sudo file -s /dev/<new-device>
```

- **Expect:** exactly `/dev/<new-device>: data`, which means empty.
- **Stop** if it names a file system. You are looking at the wrong disk, and the next command would
  erase it.

Go-ahead for formatting this one device:

```bash
sudo mkfs.ext4 /dev/<new-device>
```

Mount it at every start. `nofail` lets the server start even without this disk
([AWS description](https://docs.aws.amazon.com/ebs/latest/userguide/ebs-using-volumes.html)):

```bash
sudo mkdir -p /srv/dayflow
sudo cp -a /etc/fstab /etc/fstab.before-dayflow
sudo blkid -s UUID -o value /dev/<new-device>
sudo nano /etc/fstab
```

Add this line at the end, with the printed number:

```text
UUID=<uuid> /srv/dayflow ext4 defaults,nofail 0 2
```

```bash
sudo systemctl daemon-reload
sudo mount -a
mountpoint /srv/dayflow
df -h /srv/dayflow
```

- **Expect:** `/srv/dayflow is a mountpoint` and your size.
- **Go back:** `sudo umount /srv/dayflow`, restore `/etc/fstab.before-dayflow`, detach and delete the
  volume.

### B7. Close the metadata service to containers

**[HOST]** This can break another application that uses the server's role. Do it at a quiet time, and only
after A5 was clear. It must happen **before** B9.

Windows Command Prompt:

```bat
aws ec2 modify-instance-metadata-options --instance-id %INSTANCE_ID% --http-tokens required --http-put-response-hop-limit 1 --http-protocol-ipv6 disabled
```

Then open each of your other applications and use it for a moment.

- **Expect:** they work as before.
- **Go back:** the same command with the three values from your notes (`optional` or `required`, the
  old number, `enabled` or `disabled`). Then stop: without this protection, Dayflow must not be deployed.

### B8. Tools on the host

**[HOST]** Only for what was missing in A1. Installing or updating Docker can restart every container on
the server, so agree on a time with yourself and check every application afterwards.

Use the instructions for the exact system from A1: [Docker Engine](https://docs.docker.com/engine/install/)
with the Compose plugin, and the [AWS CLI](https://docs.aws.amazon.com/cli/latest/userguide/getting-started-install.html).
Repeat A1 afterwards.

- **Stop** if Docker comes from an unofficial package and cannot simply be updated.

### B9. Give the server its permissions

**[ACCESS]** From here the server can read Dayflow's parameters. So can everything that runs as root on it, and
every user with an exception from A5.

- **Stop** if the findings of A5 are not written down yet, or if B7 is not done.

Install the rule that lets only root use the metadata service now, before the server gets its permissions (D-210).
**[HOST]** It cuts off every program that uses the server's role without being root, unless A5 found it. Windows Command Prompt:

```bat
git show %REVISION%:infrastructure/staging/systemd/dayflow-metadata.service > "%TEMP%\dayflow-metadata.service"
scp "%TEMP%\dayflow-metadata.service" %SSH_HOST%:dayflow-metadata.service
```

Linux server. The first two commands make the rule permanent, the last two are **the check of the rule**:

```bash
sudo install -m 0644 ~/dayflow-metadata.service /etc/systemd/system/dayflow-metadata.service
sudo systemctl daemon-reload && sudo systemctl enable --now dayflow-metadata.service
sudo -u nobody curl -s -m 5 -o /dev/null -w '%{http_code}\n' http://169.254.169.254/latest/meta-data/
sudo curl -s -m 5 -o /dev/null -w '%{http_code}\n' http://169.254.169.254/latest/meta-data/
```

- **Expect:** `000`, then `401`. `200` for root means that B7 is not done.
- An exception from A5: install it now as in the [README](../infrastructure/staging/README.md#exceptions-to-the-metadata-rule),
  and repeat the third command with `sudo -u <that-user>`. Expect `401` for that user and still `000` for `nobody`.
- Use each of your other applications once. **Stop** if one no longer works, go back as described below and return to A5.
- **Stop** at any other answer, and do not attach the policy below.
- **Keep this session open** and log in to the server once more in a second window. EC2 Instance Connect may need the service
  that the rule closes; normal `ssh` with your key does not. If the second login fails, go back as described below, do **not** attach
  the policy, and look again at [A5](#a5-who-uses-the-metadata-service).
- **Repeat the check** after every reboot and [every month](#every-month): another firewall program can remove the rule. If it
  prints something else than `000`, detach the policy (below) until the rule holds again.
- **Go back:** `sudo systemctl disable --now dayflow-metadata.service`, after detaching the policy.

`Role` from A4 ends with the name of the *instance profile*. Windows Command Prompt:

```bat
aws iam get-instance-profile --instance-profile-name <instance-profile-name> --query "InstanceProfile.Roles[].RoleName" --output text
```

- **Stop** if the server has no role. It then needs a new one, which is a decision of its own. Never
  replace a role that exists.

Go-ahead:

```bat
aws iam attach-role-policy --role-name <role-name> --policy-arn <InstancePolicyArn>
```

Linux server. This prints names only:

```bash
sudo aws ssm get-parameters-by-path --region <aws-region> --path /dayflow/staging --query 'Parameters[].Name' --output text
```

- **Expect:** the names from B5. A new permission can need a minute.
- **Go back:** `aws iam detach-role-policy --role-name <role-name> --policy-arn <InstancePolicyArn>`.

**Optional: the agent for releases from GitHub.** The deploy workflow reaches the server through the
Systems Manager agent. Check it in Windows Command Prompt:

```bat
aws ssm describe-instance-information --filters "Key=InstanceIds,Values=%INSTANCE_ID%" --query "InstanceInformationList[].PingStatus" --output text
```

- `Online`: the workflow can release.
- Nothing: the agent or its permission is missing. AWS offers the policy `AmazonSSMManagedInstanceCore`,
  but it also lets the server read **every** parameter of the account, not only Dayflow's. Decide. Without
  it, everything still works: you release with `deploy.sh` over SSH, as in [step C2](#c2-first-installation).

### B10. Files and settings on the host

**[HOST]** Pack the files of exactly this revision. Windows Command Prompt:

```bat
git -c core.autocrlf=false -c tar.umask=0022 archive --format=tar.gz --output "%TEMP%\dayflow-staging.tar.gz" %REVISION% infrastructure/staging
scp "%TEMP%\dayflow-staging.tar.gz" %SSH_HOST%:dayflow-staging.tar.gz
```

Linux server:

```bash
sudo mkdir -p /opt/dayflow
sudo tar -xzf ~/dayflow-staging.tar.gz -C /opt/dayflow --strip-components=1
sudo ls -l /opt/dayflow/staging
sudo install -d -m 0700 /etc/dayflow
sudo install -m 0600 /opt/dayflow/staging/host.env.example /etc/dayflow/host.env
sudo nano /etc/dayflow/host.env
```

Replace every placeholder. The values come from the outputs of B3 and from A2 and A4. For now leave
`DAYFLOW_POSTGRES_IMAGE`; B11 gives it. If the proxy runs in a container, read
[Adaptation points](../infrastructure/staging/README.md#adaptation-points) before you set `DAYFLOW_PROXY_MODE`.

```bash
sudo grep -nE '^[^#].*<' /etc/dayflow/host.env
```

- **Expect:** only the line of `DAYFLOW_POSTGRES_IMAGE`.
- **Go back:** nothing uses these files yet; move them away.

### B11. The PostgreSQL image

**[COST] [HOST]** Built on the server, because your computer has no Docker. It downloads packages and uses
the processor for some minutes.

Linux server. `<registry>` is the part of `PostgresRepositoryUri` before the first slash:

```bash
cd /opt/dayflow/staging
sudo docker build --provenance=false -f postgres.Dockerfile -t <registry>/dayflow-staging-postgres:<image-tag> .
```

Choose a tag that you never used, for example `18.7-1`; a tag cannot be overwritten. The server itself
may not push images. Lend it a login that ends after 12 hours, without showing it. Windows Command Prompt:

```bat
aws ecr get-login-password | ssh %SSH_HOST% "sudo docker login --username AWS --password-stdin <registry>"
```

Linux server:

```bash
sudo docker push <registry>/dayflow-staging-postgres:<image-tag>
sudo docker logout <registry>
```

Windows Command Prompt:

```bat
aws ecr describe-images --repository-name dayflow-staging-postgres --query "imageDetails[].[imageTags[0],imageDigest]" --output text
```

Put `<registry>/dayflow-staging-postgres@sha256:<digest>` into `DAYFLOW_POSTGRES_IMAGE`, then check the host.
This starts short-lived test containers and changes nothing else.

```bash
sudo nano /etc/dayflow/host.env
sudo bash /opt/dayflow/staging/bin/preflight.sh --first-install
```

- **Expect:** `dayflow: preflight passed`.
- **Stop** at any other message. In particular *can reach the instance metadata service* and *no clear answer
  whether containers …* both mean: find out why, never go around the check.
- **Stop** if `docker login` asks for a password: `sudo` on this server wants one, and the login cannot
  be passed this way.

### B12. Name, certificate and proxy

**[DNS]** First find out who answers for the domain. Windows Command Prompt:

```bat
nslookup -type=NS mihaylov.io
nslookup dayflow-api.mihaylov.io
```

- **Expect:** the provider where you edit the domain, and no answer for the second name.
- **Stop** if the name exists already.

Go-ahead. In that provider's console add one record: type `A`, name `dayflow-api`, value the Elastic IP
from A4, a short lifetime such as 300 seconds. Add no `AAAA` record. Repeat the second `nslookup` until it
shows your address.

**[HOST]** Get the certificate the way the server already does (A2). If that is certbot with nginx, first a
trial, which issues nothing ([certbot documentation](https://eff-certbot.readthedocs.io/en/stable/using.html)):

```bash
sudo certbot certonly --nginx -d dayflow-api.mihaylov.io --dry-run
```

Then, when the trial succeeded:

```bash
sudo certbot certonly --nginx -d dayflow-api.mihaylov.io
sudo certbot renew --dry-run
```

**[HOST]** Now the proxy. Copy the whole configuration first, because this file set serves your other
applications too. The paths are for nginx on the host; use yours from A2.

```bash
sudo cp -a /etc/nginx /root/nginx-before-dayflow
sudo install -m 0644 /opt/dayflow/staging/proxy/nginx.conf.example /etc/nginx/conf.d/dayflow-api.conf
sudo nano /etc/nginx/conf.d/dayflow-api.conf
```

Change only the two certificate paths, and the port if you changed it in `host.env`. Then test, which
applies nothing:

```bash
sudo nginx -t
```

- **Expect:** `syntax is ok` and `test is successful`.
- **Stop** otherwise. Move the new file away and test again before you do anything else.

Go-ahead. Then apply it:

```bash
sudo systemctl reload nginx
```

Windows Command Prompt:

```bat
curl.exe -sS -I https://dayflow-api.mihaylov.io/health/live
```

- **Expect:** `502` with a valid certificate. The proxy works and nothing is behind it yet. Your other
  applications answer as in A2.
- **Go back:** `sudo mv /etc/nginx/conf.d/dayflow-api.conf /root/`, `sudo nginx -t`,
  `sudo systemctl reload nginx`. Then delete the DNS record.

The certificate's renewal is watched where it is issued. Dayflow's monitoring does **not** notice an
expired certificate.

**Record for stage B:** the outputs, both image names with digests, the two copies you made
(`fstab`, `nginx`) and where the offline copy of `backup-cipher-pass` is. Not the values of secrets.

Monitoring and the timers come in stage C: before that every alarm would fire.

## Stage C: Deployment and verification

Goal: the reviewed revision runs, and you have seen each protection work.

### C1. The backend image

**[COST]** The workflow *Deploy staging* builds the image from the merged revision. It needs five
settings. `gh` asks for each value, so it does not appear in a command. Windows Command Prompt:

```bat
gh secret set STAGING_REGION --repo mmihaylov94/dayflow
gh secret set STAGING_DEPLOY_ROLE_ARN --repo mmihaylov94/dayflow
gh secret set STAGING_BACKEND_REPOSITORY --repo mmihaylov94/dayflow
gh secret set STAGING_INSTANCE_ID --repo mmihaylov94/dayflow
gh secret set STAGING_DEPLOY_DOCUMENT --repo mmihaylov94/dayflow
gh secret list --repo mmihaylov94/dayflow
```

The values are the region, `DeployRoleArn`, `BackendRepositoryUri`, the instance ID and
`DeployDocumentName`.

Start the workflow. It waits for your approval, so this command releases nothing:

```bat
gh workflow run deploy-staging.yml --repo mmihaylov94/dayflow --ref main -f revision=%REVISION% -f confirm=deploy-staging
gh run list --repo mmihaylov94/dayflow --workflow deploy-staging.yml --limit 1
```

Open the run on GitHub, read the job *Verify the revision and the protection*, then approve.

- **Expect this first run to end red.** The step *Build and push the image, or find the existing one* succeeds and
  prints `Image digest: sha256:…`. The next step, *Deploy on the host*, fails: the server has no release
  yet, or no agent. Nothing changes on the server.
- **Stop** if an earlier step fails. Its message says what is missing.

### C2. First installation

**[HOST]** Creates the empty database and the backup repository, applies the migrations, starts the
backend and makes a full backup. Go-ahead. Linux server:

```bash
sudo bash /opt/dayflow/staging/bin/deploy.sh '<BackendRepositoryUri>@sha256:<digest>' '<40-hex-commit-id>' --first-install
```

- **Expect**, at the end: `revision … is serving`, then `backup.sh full finished`.
- **Stop** at an error. The message says what happened. If the connection was lost or the first start was
  interrupted, run the same command again: it continues with the same directory. *This host already has
  a release* means the start worked and only the backup may be missing: `sudo bash
  /opt/dayflow/staging/bin/backup.sh full`.
- **Go back:** `sudo bash /opt/dayflow/staging/bin/stack.sh stop`. The data stays.

Install the services, so that everything also starts after a reboot:

```bash
sudo cp /opt/dayflow/staging/systemd/* /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now dayflow-staging.service
sudo systemctl enable --now dayflow-backup-full.timer dayflow-backup-diff.timer dayflow-backup-check.timer dayflow-backup-verify.timer dayflow-purge.timer dayflow-check.timer
systemctl list-timers 'dayflow-*' --no-pager
```

- **Expect:** six timers with a next time.

### C3. Reachable, and only where it should be

Windows Command Prompt:

```bat
curl.exe -sS https://dayflow-api.mihaylov.io/health/live
curl.exe -sS https://dayflow-api.mihaylov.io/health/ready
curl.exe -sS -I http://dayflow-api.mihaylov.io/health/ready
curl.exe -v --connect-timeout 5 telnet://<elastic-ip>:5432
curl.exe -v --connect-timeout 5 telnet://<elastic-ip>:3180
```

- **Expect:** `{"status":"ok"}` twice. Plain HTTP is redirected or refused, never `{"status":"ok"}`. The
  last two end with *Failed to connect* or a timeout.
- **Stop** if one of the last two says *Connected* and waits (end it with Ctrl+C): the port is open. Run
  `sudo bash /opt/dayflow/staging/bin/stack.sh stop` on the server and find the open door.

Linux server:

```bash
sudo docker ps --filter name=dayflow --format 'table {{.Names}}\t{{.Status}}\t{{.Ports}}'
sudo ss -ltn 'sport = :3180 or sport = :5432'
sudo docker exec dayflow-staging-postgres-1 psql -X -U postgres -d dayflow -c "SELECT migration_name, finished_at IS NOT NULL AS finished FROM _prisma_migrations ORDER BY migration_name;"
```

- **Expect:** two healthy containers. PostgreSQL shows no published address, and the backend only
  `127.0.0.1:3180` (nothing with a proxy in a container). Every migration is `t`.

### C4. Monitoring

**[COST]** Create the plans, read them as in [step B3](#b3-the-aws-foundation), then carry them out. The second
stack belongs in `us-east-1`, because Route 53 publishes its measurements only there.

Windows Command Prompt:

```bat
aws cloudformation deploy --stack-name dayflow-staging-monitoring --template-file infrastructure\staging\aws\monitoring.yaml --no-execute-changeset --parameter-overrides AlertTopicArn=<AlertTopicArn> InstanceId=%INSTANCE_ID%
aws cloudformation deploy --region us-east-1 --stack-name dayflow-staging-uptime --template-file infrastructure\staging\aws\uptime.yaml --no-execute-changeset --parameter-overrides AlertEmail=<alert-address>
```

Go-ahead, once for each:

```bat
aws cloudformation execute-change-set --change-set-name <monitoring-change-set-arn>
aws cloudformation wait stack-create-complete --stack-name dayflow-staging-monitoring
```

```bat
aws cloudformation execute-change-set --region us-east-1 --change-set-name <uptime-change-set-arn>
aws cloudformation wait stack-create-complete --region us-east-1 --stack-name dayflow-staging-uptime
```

Confirm the second subscription mail. Then make two alarms ring on purpose. Linux server:

```bash
sudo systemctl start dayflow-failure@test.service
sudo systemctl stop dayflow-check.timer
```

- **Expect:** a mail *Dayflow staging: an operation failed* within minutes, and after about 15 minutes alarm
  mails, because the measurements stopped.
- **Stop** if none arrives. A staging without alerts must not hold real data.

Then turn the measurements on again:

```bash
sudo systemctl start dayflow-check.timer
```

Windows Command Prompt:

```bat
aws cloudwatch describe-alarms --alarm-name-prefix dayflow-staging --query "MetricAlarms[].[AlarmName,StateValue]" --output table
aws cloudwatch describe-alarms --region us-east-1 --alarm-name-prefix dayflow-staging --query "MetricAlarms[].[AlarmName,StateValue]" --output table
aws logs tail /dayflow/staging/backend --since 10m
```

- **Expect:** all `OK` in the end. `retention-missing`, `cleanup-missing`, `purge-missing` and
  `archive-check-missing` can ring until each job has succeeded once; the slowest runs daily. The log shows requests, but no address,
  code or token.
- **Go back:** delete the two stacks.

### C5. Accounts, mail and Google

Use invented people only: addresses that you control and that are on the invitation list. Use an
emulator without any real data. Build the development app against staging. Windows Command Prompt:

```bat
cd /d "%USERPROFILE%\Programming\Dayflow\apps\mobile"
set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
set "PATH=%LOCALAPPDATA%\Android\Sdk\platform-tools;%PATH%"
gradlew.bat :androidApp:assembleDevDebug -Pdayflow.dev.backendUrl=https://dayflow-api.mihaylov.io -Pdayflow.dev.googleServerClientId=<staging-web-client-id>.apps.googleusercontent.com
adb devices
adb -s <emulator-serial> install -r androidApp\build\outputs\apk\dev\debug\androidApp-dev-debug.apk
adb -s <emulator-serial> shell am start -n app.dayflow.dev/app.dayflow.MainActivity
```

| Try | Expect |
| --- | --- |
| Register an invited address | A real mail with a code, not in spam; the code works once |
| Register an address that is not invited | *Dayflow registration is invite-only for now.* and no mail |
| Sign in with a wrong password, then the right one | Refused, then signed in |
| Reset the password by mail | The new password works, the old one does not |
| Sign in with Google, invited account | Signed in |
| Sign in with Google, account not invited | The invite-only message |
| Create a task and synchronize | No error |

- **Stop** if an uninvited person gets an account, or if a mail shows wrong or missing data.
- No mail: look for `Authentication mail delivery failed` in the log. The usual cause is the app password.
  Correct the parameter, then `sudo bash /opt/dayflow/staging/bin/stack.sh apply-config`. This restarts
  Dayflow's two containers.

### C6. Backups, restart and your other applications

Linux server:

```bash
sudo bash /opt/dayflow/staging/bin/backup.sh check
sudo bash /opt/dayflow/staging/bin/backup.sh verify
sudo bash /opt/dayflow/staging/bin/check.sh --gate; echo "result $?"
sudo docker exec dayflow-staging-postgres-1 pgbackrest --stanza=dayflow info
sudo systemctl restart dayflow-staging.service
sudo systemctl start dayflow-purge.service
systemctl --failed --no-pager
```

- **Expect:** both backup commands say `finished`, `result 0`, one full backup with the cipher
  `aes-256-cbc`, and no failed `dayflow` unit.

Repeat the `curl.exe -I` commands of A2 and use each of your applications.

- **Expect:** the same answers as before Dayflow. **Stop** and go to [stage G](#stage-g-rollback) otherwise.

A reboot of the whole server is a stronger test. It interrupts all your applications: only with a separate
go-ahead. Repeat [the check of the metadata rule](#b9-give-the-server-its-permissions) after every reboot.

**Record for stage C:** the revision, the digest, the time of the first backup, each table row with its
result, and the two alert mails.

## Stage D: Recovery and end-to-end checks

Goal: see the recovery work while only invented data exists. **Never use your own account or your
phone here.** Do not skip D1 or D4: a backup that was never restored is not proven.

### D1. Restore to a moment, in isolation

1. In the emulator create the task *before the drill* and synchronize.
2. Wait two minutes. Linux server, write the time down:

```bash
date -u +'%Y-%m-%d %H:%M:%S+00'
```

3. Wait two minutes. Create the task *after the drill* and synchronize. This later change is needed:
   PostgreSQL finds a moment only if something was written after it.
4. **[HOST]** Restore the copy. It uses another database directory and another network; the running
   Dayflow does not notice.

```bash
sudo bash /opt/dayflow/staging/bin/backup.sh check
sudo bash /opt/dayflow/staging/bin/restore.sh drill-<yyyymmdd> --time '<yyyy-mm-dd hh:mm:ss+00>'
sudo docker exec dayflow-restore-postgres-1 psql -X -U postgres -d dayflow -c "SELECT title FROM tasks WHERE title LIKE '%the drill';"
```

- **Expect:** `last_change` is not later than your moment, and the list has *before the drill* only.
- **Stop** if *after the drill* is there, or *before the drill* is not.

Stop the copy, and record how long the restore took:

```bash
sudo bash /opt/dayflow/staging/bin/restore.sh --stop
```

The directory of the copy stays. To free the space, first make sure that it is not the live one:

```bash
sudo grep DAYFLOW_PG_DIR /var/lib/dayflow/release.env
sudo docker ps --filter name=dayflow-restore
sudo ls -d /srv/dayflow/pg-*
```

Only if the first line names **another** directory and the second shows no container:

```bash
sudo rm -r /srv/dayflow/pg-drill-<yyyymmdd>
```

### D2. Two devices

Use two emulators with the development app from C5 and the same invented account. The checks are in
[V3_ACCEPTANCE](V3_ACCEPTANCE.md): two-way changes, conflicts, an offline queue with a lost answer,
sign-out, revocation.

- **Stop** at the first lost or doubled entry. Keep both emulators as they are and report it.

### D3. Migration and account-wide restore

Also from [V3_ACCEPTANCE](V3_ACCEPTANCE.md), with invented accounts only:

- a device with existing data moves it into an empty account, and into one that has data;
- one device restores a backup for the whole account while it keeps writing, and is killed in between;
- the other device follows without losing its own unsent changes.

### D4. The whole recovery, once

This replaces the live database with the copy, as in a real emergency. **Do it now, because later it would
cost real data.** Read [Before you decide](../infrastructure/staging/RECOVERY.md#before-you-decide) and
[Promote the copy](../infrastructure/staging/RECOVERY.md#promote-the-copy) completely. Turn on flight mode in both
emulators, change one task on the second one, and export on both. Then go-ahead. **[HOST]** Linux server:

```bash
sudo bash /opt/dayflow/staging/bin/restore.sh rehearsal-<yyyymmdd> --latest
```

Compare the printed values. Then, as a separate decision:

```bash
sudo bash /opt/dayflow/staging/bin/promote-restore.sh rehearsal-<yyyymmdd> --devices-exported
```

- **Expect:** `promoted and still closed`. The app cannot synchronize now. Why it stays closed until the next
  command: P-104.

```bash
sudo bash /opt/dayflow/staging/bin/stack.sh open
sudo bash /opt/dayflow/staging/bin/purge.sh --list-pending
```

Check every line. If all are right, confirm their number:

```bash
sudo bash /opt/dayflow/staging/bin/purge.sh --confirm-pending <number>
```

Turn off flight mode on both emulators and sign in with the same account.

- **Expect:** the app asks nothing about its data. Both load everything from the account, with no doubled
  entries, and the task that you changed offline arrives.
- Then restore one of the two exports on one emulator, signed in, as the last step of a real recovery.
  **Expect:** the other one follows. In a real recovery only a file without the damage may be used.
- If a step fails, correct the cause and run the **same** command again. Do not start the old directory.

### D5. Going back to an earlier version

You need two releases. If only one exists, wait for the second one, but do it before stage E. Release the newer
revision as in [Later releases](#later-releases), create a task, then go back. **[HOST]** Linux server:

```bash
sudo bash /opt/dayflow/staging/bin/rollback.sh
```

- **Expect:** `revision … is serving` with the earlier revision, and the task still there. If it says that
  the version *cannot work with the current schema*, that is the protection working; record it.
- To return to the newer version, run the same command again.

### D6. A copy of your real data

**Only with a separate go-ahead, given for this step alone (D-212).** The [activation gate](V3_SPEC.md#8-development-safety-and-activation)
asks for this evidence. Your phone is not involved, except to export a file.

- **Stop** unless all of this is true:
  - stage C and the steps D1 to D5 passed with invented data, and their results are written down;
  - the phone still has its original app and planner, and nothing in this step changes them;
  - an export of the phone is stored away from it, as in [F1](#f1-a-fresh-export-away-from-the-phone), and was proven to be
    restorable with steps 1, 2 and 5 of [F2](#f2-prove-that-the-export-can-be-restored). The other steps of F2 need the APK of
    stage E. Keep this export. It is not one of the working copies that you delete at the end.

**How long your data stays on staging.** The files of this repository set these times; only the steps below delete anything earlier.

| Where | How long |
| --- | --- |
| The account's rows in the database | Until the account is purged: 30 days after you delete it. During that time you can still take the deletion back |
| Records of deleted items and of already applied changes, kept for synchronization | 180 days while the account exists; the purge removes them with it |
| Backups and the archived log | They reach back at least 14 days. The oldest full backup and its log go when a newer full backup is itself 14 days old, so up to about three weeks after the purge |
| Older versions of backup files in the bucket | 30 more days |

So a copy that you delete today can still be read from the backups for up to about **80 days**, by anybody who has both the bucket
and the backup key. A backup that is restored in that time brings the account back. If it is from before you
deleted the account, no deletion is pending any more: delete the account again
([RECOVERY](../infrastructure/staging/RECOVERY.md#before-you-decide)).

An empty development app opens at *Welcome to Dayflow* and cannot restore a file before you sign in. So the
data has to be there first: an older development app, from before the accounts, restores the file, and the
app of C5 is then installed over it.

1. On the phone: *Profile → Backup and restore → Export backup*. Move the file to your computer.
2. Build the older development app on **the same computer** as the app of C5. Android accepts the update only
   if both have the same debug key. Windows Command Prompt:

```bat
cd /d "%USERPROFILE%\Programming\Dayflow"
git worktree add ..\Dayflow-v3-10 3f8c5ff
copy apps\mobile\local.properties ..\Dayflow-v3-10\apps\mobile\
cd ..\Dayflow-v3-10\apps\mobile
set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
gradlew.bat :androidApp:assembleDevDebug
copy androidApp\build\outputs\apk\dev\debug\androidApp-dev-debug.apk "<folder>\dayflow-dev-v3-10.apk"
```

   With the copy in your folder, remove the second working directory. Your project is not touched:

```bat
gradlew.bat --stop
cd /d "%USERPROFILE%\Programming\Dayflow"
git worktree remove ..\Dayflow-v3-10
```

   If Git cannot delete all files, delete the folder `Dayflow-v3-10` in the Explorer, then `git worktree prune`.
3. Start an empty emulator. Find its serial, then install the older app and copy the file. `adb` is on the path as
   in C5:

```bat
adb devices
adb -s <emulator-serial> install "<folder>\dayflow-dev-v3-10.apk"
adb -s <emulator-serial> push "<folder>\dayflow-backup-<date>.json" /sdcard/Download/
```

4. Open *Dayflow Dev*. It shows the planner without a sign-in. Restore the file in *Profile → Backup and restore*.
   Write down the counts of the preview.
5. Install the app that you built in C5 over it. The expectations here and in stage F are those of 3.0.0: 3.1.0 opens
   on *Welcome to Dayflow* and adds the tasks when you sign in ([V3_1_SPEC](V3_1_SPEC.md), AS5).

```bat
adb -s <emulator-serial> install -r "%USERPROFILE%\Programming\Dayflow\apps\mobile\androidApp\build\outputs\apk\dev\debug\androidApp-dev-debug.apk"
```

   - **Expect:** `Success`. The app opens with your planner, and *Profile* says *Not signed in*. An export shows the
     counts of step 4.
   - **Stop** at any other answer, or if *Welcome to Dayflow* appears. Do not sign in.
6. Sign in with a **new** invited address and move the data into the new account.
7. Sign in on a second empty emulator, with only the app of C5. Compare the counts.

- **Stop** at any difference.
- Afterwards delete the account in the app, wipe both emulators and delete the copies of the file.

**Record for stage D:** for each step the date, the result and the restore times. This is the evidence that
stage E reads.

## Stage E: Everyday activation

Goal: one APK of the everyday app that connects to staging. Until here, the everyday app is offline.

### E1. Review the evidence

| Needed | From |
| --- | --- |
| Staging verified, PostgreSQL not public, alerts received | C3, C4, C5, C6 |
| Restore drill and complete recovery | D1, D4 |
| Two devices, migration, account-wide restore | D2, D3 |
| Version rolled back | D5 |
| Only root reaches the server's role; every exception is written down | A5, B9 |
| A copy of your real data migrated | D6 |
| An update signed with the existing key installs over the old app | The emulator check in [V3_ACTIVATION](V3_ACTIVATION.md) |

- **Stop** if one is missing. The gate (D-203) has no exceptions.

### E2. Decide

Activation is a decision of its own. That stage D went well is not yet the go-ahead. Write your decision down
with a date.

### E3. The change

The complete list of what changes, and the assertions that replace today's isolation guard, is in
[V3_ACTIVATION](V3_ACTIVATION.md). It is one small pull request with nothing else in it.

- **[ACCESS]** In the staging Google project add the Android client for `app.dayflow` with the SHA-1 of your
  existing key ([Staging clients](GOOGLE_SETUP.md#staging-clients)).
- It needs an independent review, and *Android checks* and *Backend checks* must succeed. You merge it.

### E4. The signing key

Your phone accepts an update only if it is signed with the same key as the installed app. That key is
the debug keystore of this computer. **If it is lost, no update is possible without removing the app.**

Windows Command Prompt:

```bat
copy "%USERPROFILE%\.android\debug.keystore" "<backup-drive>\dayflow-debug.keystore"
certutil -hashfile "%USERPROFILE%\.android\debug.keystore" SHA256
certutil -hashfile "<backup-drive>\dayflow-debug.keystore" SHA256
```

- **Expect:** the same number twice.
- **Stop** if the file does not exist. Do not let a build create a new one.

### E5. Build and check the APK

Windows Command Prompt, from the merged `main`:

```bat
cd /d "%USERPROFILE%\Programming\Dayflow"
git switch main
git pull --ff-only
git status --short
cd apps\mobile
set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
set "BUILD_TOOLS=%LOCALAPPDATA%\Android\Sdk\build-tools\36.0.0"
set "NEW_APK=androidApp\build\outputs\apk\everyday\debug\androidApp-everyday-debug.apk"
gradlew.bat checkMergedManifests :androidApp:assembleEverydayDebug
"%BUILD_TOOLS%\aapt2.exe" dump badging "%NEW_APK%"
"%BUILD_TOOLS%\apksigner.bat" verify --print-certs "%NEW_APK%"
certutil -hashfile "%NEW_APK%" SHA256
```

- **Expect:** `package: name='app.dayflow'`, the permission `android.permission.INTERNET`, and one signer.
  Compare the signer with the phone in [step F3](#f3-compare-identity-and-signature).
- **Stop** if the name ends with `.dev`.

### E6. The new APK on an emulator

Do **run 2** of [The update on an emulator](V3_ACTIVATION.md#the-update-on-an-emulator), completely, with the APK of E5. It is the
only test of the activated app before your phone: the update, the refused way back, Google sign-in, setting up
sync and the last resort. It uses invented data and needs the copy of the installed app from [step F1](#f1-a-fresh-export-away-from-the-phone):
do F1 first, it changes nothing on the phone.

- **Stop** at any difference. Correct the app, build a new APK and repeat E5 and E6, with another Google account ([B5](#b5-secrets)).

**Record for stage E:** the decision, the pull request, the commit, the APK's SHA-256, the certificate's
SHA-256, and the date and result of run 2.

## Stage F: Phone upgrade

Goal: the same app, with the same data, now connected. **Never uninstall Dayflow in this stage.**
Uninstalling deletes the planner. Take your time; every step before F4 changes nothing.

**The order matters.** From F5 on you work through the [smoke test](V3_SMOKE_TEST.md): its parts 1 and 2
come before the sign-in, while the phone is in flight mode and nothing can leave it.

| Step | Smoke test |
| --- | --- |
| F5, in flight mode, not signed in | Parts 1 and 2 (checks 1 to 22) |
| F6 and F7 | Part 3 (checks 23 to 28) |
| F8 | Parts 4 to 7 |

Read the rules of the smoke test before you start F4.

`<phone>` is the serial of your phone from `adb devices`. Name it in every command, so that an emulator is
never mixed up with it. Use the same Command Prompt as in E5, with `adb` on the path as in C5.

### F1. A fresh export, away from the phone

On the phone: *Profile → Backup and restore → Export backup*, into *Download*. Then copy the file, and the installed
app itself, to the computer. The copy of the app is needed in E6, F2 and F3, and for the last way back in stage G.
**Do not change the planner between this step and F4.** If you did, also since E6, repeat F1 and F2: only a tested file
with counts that still fit is worth something.

Windows Command Prompt:

```bat
adb devices
adb -s <phone> shell ls -l /sdcard/Download/
adb -s <phone> pull "/sdcard/Download/dayflow-backup-<date>.json" "<backup-folder>"
certutil -hashfile "<backup-folder>\dayflow-backup-<date>.json" SHA256
adb -s <phone> shell pm path app.dayflow
adb -s <phone> pull <path-without-the-word-package> "<backup-folder>\dayflow-installed.apk"
```

Copy both to a second place, for example a USB drive. The export is not encrypted: treat it as private.

### F2. Prove that the export can be restored

In an empty **emulator**, never on the phone, with the everyday app. This also rehearses F4 and F5 with your own data.
You do not need the phone here: unplug it. Do **not** sign in anywhere in this step.

1. Start the emulator, if you can with the Android version of your phone, and turn on flight mode in it. `adb` keeps
   working. Find its serial. Then install the copy of your present app and copy the export:

```bat
adb devices
adb -s <emulator-serial> install "<backup-folder>\dayflow-installed.apk"
adb -s <emulator-serial> push "<backup-folder>\dayflow-backup-<date>.json" /sdcard/Download/
```

   - If `install` fails with `INSTALL_FAILED_TEST_ONLY`, the installed app came from *Run* in Android Studio, which
     makes a [test APK](https://developer.android.com/tools/adb). Add `-t` after `install`, **only in the emulator** and
     only for this file.
2. Open Dayflow in the emulator and restore the file in *Profile → Backup and restore*. Look at some weeks, a
   repeating task, a list and a goal.
   - **Expect:** the preview's counts fit your planner. Write them down: they are the reference for F5 and F7.
3. Install the new app over it:

```bat
adb -s <emulator-serial> install -r "%NEW_APK%"
```

   - **Expect:** `Success`.
4. Open it and look at the same places again. Export a backup and compare its counts.
   - **Expect:** everything from step 2, and *Not signed in* under *Profile*.
5. Wipe the emulator: it holds your real planner.

- **Stop** if the file is refused, if something is missing, or if *Welcome to Dayflow* appears after step 3. Nothing
  was changed on the phone.
- **Stop** also if Android refuses the update in step 3. It would refuse it on the phone too. Do not install there and
  do not uninstall; compare the signatures in F3.

### F3. Compare identity and signature

With the copy of the installed app from F1. Windows Command Prompt:

```bat
"%BUILD_TOOLS%\aapt2.exe" dump badging "<backup-folder>\dayflow-installed.apk"
"%BUILD_TOOLS%\apksigner.bat" verify --print-certs "<backup-folder>\dayflow-installed.apk"
"%BUILD_TOOLS%\apksigner.bat" verify --print-certs "%NEW_APK%"
```

- **Expect:** `app.dayflow` in both, and **the same** certificate SHA-256 in both.
- **Stop** if they differ. Do not install, do not uninstall. Look for the keystore that signed the
  installed app.

### F4. Install over it

- **Stop** if [step E6](#e6-the-new-apk-on-an-emulator) or [step F2](#f2-prove-that-the-export-can-be-restored) has not passed with exactly
  this APK, or if F3 showed two different certificates.
- **Stop** if you changed the planner after the export of F1. Repeat F1 and F2.

Go-ahead. Close Dayflow on the phone, **turn on flight mode** and connect the cable: `adb` keeps working. Do not open the
app yet. Check that the serial is the one of the phone, then:

```bat
adb devices
adb -s <phone> install -r "%NEW_APK%"
```

- **Expect:** `Success`.
- **Stop** at `INSTALL_FAILED_UPDATE_INCOMPATIBLE` or any other failure. The old app and its data are still
  there. Do **not** follow advice to uninstall first.

Installing with `adb` is not affected by Google's
[developer verification](https://developer.android.com/developer-verification). That rule began in four
countries on 2026-09-30 and is announced for the rest of the world in 2027. Read it again before you ever
install Dayflow by opening an APK on the phone.

### F5. Look before you sign in

The phone is still in flight mode. Now open Dayflow for the first time and do **part 1 and part 2** of the
[smoke test](V3_SMOKE_TEST.md#part-1-look-change-nothing), with the counts of F2 beside you.

- **Expect:** your planner, and *Not signed in* under *Profile*.
- **Stop** if *Welcome to Dayflow* appears. The app did not find your planner. Do **not** sign in, do not uninstall:
  go to [Recovery](V3_ACTIVATION.md#recovery).
- **Stop** if something is missing. Do not sign in. Go to [stage G](#stage-g-rollback).

Go on only when both parts are finished.

### F6. Your account, and whose data it is

Turn off flight mode. This is **part 3** of the [smoke test](V3_SMOKE_TEST.md#part-3-your-account); do its checks 23 to 26 here.

Register or sign in with your own invited address. The sign-in alone uploads nothing. Then choose *Set up sync* under
*Profile*. Dayflow asks whether to upload this device's data and names the account and the counts.

- Check the address letter by letter, and the counts.
- Export when it offers it.
- For a new account confirm the upload. If it says that the account already has data, **stop**: with a new
  account that should not be the case.

Keep the app open and the phone connected until it is finished. An interruption is harmless; it continues.

### F7. Compare phone and server

Check 27 of the smoke test. The server's numbers for every account, the newest first, without any content or
address. Linux server:

```bash
sudo docker exec -i dayflow-staging-postgres-1 psql -X -U postgres -d dayflow <<'SQL'
SELECT id, created_at, purge_at,
  (SELECT count(*) FROM tasks WHERE account_id = accounts.id) AS tasks,
  (SELECT count(*) FROM task_series WHERE account_id = accounts.id) AS repeating,
  (SELECT count(*) FROM lists WHERE account_id = accounts.id) AS lists,
  (SELECT count(*) FROM goals WHERE account_id = accounts.id) AS goals
FROM accounts ORDER BY created_at DESC;
SQL
```

Your account is the row whose `created_at` is the time of your registration in F6 (in the time zone that is
printed, normally UTC), with an empty `purge_at`. The other rows are the invented accounts of stage C and D. One of them
can look like yours: the account of [step D6](#d6-a-copy-of-your-real-data) holds a copy of your planner until 30 days after its
deletion. It has an older `created_at`, and a `purge_at`.

- **Stop** if no row has the time of your registration.
- **Expect:** the counts of F2, plus what you added since. Repeating tasks may have a few more entries,
  because the app creates the coming days.
- **Stop** if the server has fewer. The phone still has everything.

Then do check 28.

### F8. Connected, offline, and everything else

Do **parts 4 to 7** of the [smoke test](V3_SMOKE_TEST.md#part-4-a-second-device), in this order: a second device, offline, what happens by itself,
finish. They need about a day. This is your real planner: change only the `TEST` items, and do not try account deletion or
an account-wide restore here.

At the end, make a backup of the new state: `sudo bash /opt/dayflow/staging/bin/backup.sh full` on the server, and one
more export on the phone.

Only when all of this passed on the phone is the release `v3.0.0` (D-211). If something failed, there is no `v3.0.0` yet.
Tag the merged commit that the installed APK was built from in E5. It is not `REVISION`, which is the server's:

```bat
git tag -a v3.0.0 <commit-of-the-apk> -m "Dayflow 3.0.0"
git push origin v3.0.0
```

**Record for stage F:** both SHA-256 of the certificates, the counts of F2 and F7, the smoke test. Keep the
export of F1 and `dayflow-installed.apk` for at least as long as you might want to go back.

## Stage G: Rollback

Three different things can be taken back. They do not take each other back.

| What | Way back | What it does **not** do |
| --- | --- | --- |
| The server's program | `rollback.sh` | The database keeps its newer schema and all data |
| The server's data | Restore and promote | Undoes everything after the moment, for every account |
| The app on the phone | A corrected build, signed with the same key | An older app cannot open the newer database of the phone. It shows no tasks, but deletes none |

### When to stop

Stop using the connected app, and turn on flight mode, when:

- tasks are missing or doubled, on any device;
- you see data of another account;
- a database or proxy port answers from outside;
- the alarms `wal-archive`, `backup-age` or `data-disk-85` stay on;
- the app crashes when it opens.

Flight mode is safe: Dayflow keeps working on the phone, and unsent changes wait. **First action, always:**
export on every device that still opens. Uninstall nothing, clear no app data, log out nowhere.

### G1. The server's program

For: errors or failed starts after a release, with the data intact. A failed `deploy.sh` has usually
returned to the old version by itself; read its last lines first. **[HOST]** Linux server:

```bash
sudo docker ps --filter name=dayflow-staging
sudo docker logs --since 30m dayflow-staging-postgres-1
sudo journalctl -u 'dayflow-*' --since -1h --no-pager
sudo journalctl -t dayflow-deploy --since -1h --no-pager
sudo bash /opt/dayflow/staging/bin/rollback.sh
```

- **Expect:** `revision … is serving`.
  The last `journalctl` shows a release from GitHub.
- If it *cannot work with the current schema*, do not force it. Release a corrected version instead.
- If it says that *a maintenance did not finish*, only PostgreSQL runs, also after a reboot. That is on purpose: the old
  version cannot work with the new schema. Release a corrected version, or restore
  ([README](../infrastructure/staging/README.md#releases)).
- If it says that *the migration failed* or that a migration *did not finish*, no release works until you have answered what
  happened to it: [A migration did not finish](../infrastructure/staging/RECOVERY.md#a-migration-did-not-finish).

### G2. The server's data

For: data that is wrong or gone **on the server**. A backend that does not start is not a reason.
Follow [RECOVERY](../infrastructure/staging/RECOVERY.md#before-you-decide) from the beginning. In short:

1. Turn on flight mode on every device and export there. No device goes online before its export is saved. Look which
   exports hold the damage.
2. Restore a copy, compare, and only then decide about promoting.
3. After `stack.sh open`, sign in again on each device. It takes the server's older data without asking, and keeps only
   changes that were never sent.
4. On one device, signed in, restore the fullest export **that does not hold the damage**. If every export holds it, restore
   none. Then enter by hand what is missing since the restore point.

You rehearsed this in D4.

### G3. The app on the phone

An older APK is **not** a way back. The new app changed the phone's database to a newer schema, and the
older app cannot open it. With a [higher version code](V3_ACTIVATION.md#the-version-code) Android refuses the older APK.
With the same version code it installs it without a warning. The older app then opens and says *Couldn't load tasks for
this week.*

Your data stays intact in that case. Uninstall nothing: install the newer APK again with `install -r`, and everything
is back. This was seen in an emulator on 2026-12-30, with v2.1 and the new **offline** build.

1. **Export** in the new app, if it opens. Pull the file to the computer and keep the one from F1 too.
2. **Keep the app.** With flight mode on, it works as an offline planner while the problem is solved.
3. **Preferred way:** a corrected build of the everyday app, same key, installed with `install -r` as in F3
   and F4. No data is removed.
4. **Last resort**, only if a corrected build is impossible, with a separate decision: remove the app,
   install `dayflow-installed.apk` and restore an export. This **deletes** the phone's data first. If F2 needed `-t`
   for this old file, the phone needs it for the same file too. No other installation on the phone uses `-t`.

Before the last resort, prove it in an emulator: install the old APK there, restore the exact file you will
use, and compare. The file from F1 was made by the old app. A later file has the same format number
([BACKUP_FORMAT](BACKUP_FORMAT.md)). v2.1 did read a file of the new offline build, with every row equal. For a file of
the **activated** build only your own trial proves it. Changes made after the export that you use are lost.

- **Stop** if the trial fails. Then the only safe ways are 2 and 3.

After removing the app, an account on the server still exists. The old, offline app does not know it.

### G4. The host settings

- A changed parameter or `host.env`: put the old value back, then `stack.sh apply-config`.
- The proxy: move `dayflow-api.conf` away, `sudo nginx -t`, then `sudo systemctl reload nginx`. Your other
  applications do not need anything else.
- The metadata options: first detach the policy (B9), then restore the old values (B7).

### G5. Take staging away

For when you want your server back as it was. Export on every device first. **[HOST] [DNS]** Linux server:

```bash
sudo systemctl disable --now dayflow-check.timer dayflow-purge.timer dayflow-backup-full.timer dayflow-backup-diff.timer dayflow-backup-check.timer dayflow-backup-verify.timer
sudo systemctl disable --now dayflow-staging.service
sudo docker rm dayflow-staging-backend-1 dayflow-staging-postgres-1
```

The last command matters: Docker can start a stopped container again when it starts itself. The database is in its own
directory and stays. If it says that a container does not exist, that one is gone already.

Detach the policy of B9 first, then remove the metadata rule and its exceptions. Then the proxy file (G4), the DNS record,
and the stacks `dayflow-staging-uptime` and `dayflow-staging-monitoring`.
Nothing of this deletes data. The volume, the bucket and the images stay and still cost money. Deleting them
is final and a decision for another day, after a verified export.

## Later releases

### 3.1.0

For the [shared server](../infrastructure/shared-staging/README.md), which is what runs today, not for
[the dedicated deployment](#the-dedicated-deployment). These steps have not been run. The backend goes first.
**Once the phone runs 3.1.0, neither the backend nor the app should go back.** Until then the backend still can (step 3).

1. **Back up.** Have a current snapshot of the host, the only backup of the database. On the phone, use Profile, Backup
   and restore, Export backup, and keep the file away from the phone.
2. **Publish.** After the merge, run **Publish Dayflow backend** on `main` in GitHub Actions.
3. **Deploy the backend.** On the server, note the image that runs now. The command prints its exact name:

   ```sh
   cd /opt/dayflow
   docker inspect --format '{{index .RepoDigests 0}}' "$(docker compose images -q backend)"
   ```

   If `.env` pins `DAYFLOW_IMAGE`, set it to the new commit tag. 3.1.0 adds no settings.

   ```sh
   cd /opt/dayflow
   docker compose pull
   docker compose stop backend
   docker compose up -d
   docker compose ps -a
   ```

   `migrate` applies `20270101120000_outcome_goals_account_names`, which only adds columns, and exits with code 0.
   `backend` becomes healthy.

   **If it fails,** look at `docker compose logs migrate backend`. As long as no account holds an outcome goal or a
   custom color, you can go back: set `DAYFLOW_IMAGE` in `.env` to the name you noted, run `docker compose up -d` and
   leave the phone on 3.0.0. The old backend works with the added columns. Remove the setting before you try again.

   If `migrate` itself failed, Prisma refuses every later run (error P3009), and the old image can't start that way
   either. The migration is one transaction, so nothing of it or all of it was applied. Start the old backend without it:

   ```sh
   docker compose up -d --no-deps backend
   ```

   Before the next try, set `DAYFLOW_IMAGE` to the 3.1.0 image again and ask what the database still lacks:

   ```sh
   docker compose run --rm migrate node node_modules/prisma/build/index.js migrate diff --from-config-datasource --to-schema prisma/schema.prisma
   ```

   If it lists the new columns, such as `display_name`, nothing was applied. Close the failed record, then deploy again:

   ```sh
   docker compose run --rm migrate node node_modules/prisma/build/index.js migrate resolve --rolled-back 20270101120000_outcome_goals_account_names
   ```

   If it lists no difference, the migration was applied: use `--applied` instead of `--rolled-back`. If Prisma answers
   that the migration is already recorded as applied (P3008), only the grants after it failed: run
   `docker compose up -d` again.
4. **Check.**

   ```sh
   curl -si https://dayflow-api.mihaylov.io/health/ready
   curl -si https://dayflow-api.mihaylov.io/v1/sync/changes
   ```

   The first answers 200. The second answers 400, because a real app sends more with its request. What counts are the
   headers `Dayflow-Sync-Protocol-Min: 1` and `Dayflow-Sync-Protocol-Max: 2`. The phone, still on 3.0.0, keeps working as
   before. It does so until the account holds its first outcome goal or custom color.
5. **Update the phone.** Build version 3.1.0 (code 3) and install it over the app, as under
   [Update the phone](../infrastructure/shared-staging/README.md#update-the-phone), with the same computer and signing
   key. Never uninstall. If the install is refused, stop.
6. **Look.** If the phone was signed in with sync set up, the planner opens without asking to sign in. Otherwise it
   asks you to sign in, or asks once whose tasks these are ([V3_1_SPEC](V3_1_SPEC.md), AS5 and AS8). Tasks, subtasks,
   lists, categories, goals and reminders are there. Profile shows your email, and your name once you add it under
   Profile settings. The app shows no sync status:
   a message on the planner or on Profile means something needs you. `docker compose logs backend` shows errors on the
   server.

From then on the installed app has database version 17, which 3.0.0 can't open, and its backups (format 4) can't be
restored by 3.0.0. Once the account holds an outcome goal or a custom color, any other 3.0.0 app is asked to update,
and the backend must not be set back to a 3.0.0 image, which would serve the new data to old apps.

### The dedicated deployment

The list below is for the dedicated AWS deployment, which is historical.

1. Choose a merged revision and give it the next release tag ([B1](#b1-choose-the-revision)). Read what changed in `infrastructure/staging`.
2. If anything there changed, bring the files to the host first. Pack and copy them as in
   [B10](#b10-files-and-settings-on-the-host), then keep the old directory. **[HOST]** Linux server:

```bash
sudo mv /opt/dayflow/staging /opt/dayflow/staging-before-<yyyymmdd>
sudo tar -xzf ~/dayflow-staging.tar.gz -C /opt/dayflow --strip-components=1
```

   Compare the `systemd` files and `host.env.example` with what is installed. A changed PostgreSQL image has its
   own steps in the [README](../infrastructure/staging/README.md#releases). If anything else for PostgreSQL or its backups
   changed, run `sudo bash /opt/dayflow/staging/bin/stack.sh apply-config` after step 4: a release replaces only the backend.
   If an AWS template changed, plan and
   carry it out as in [B3](#b3-the-aws-foundation). `Modify` is then normal, `Remove` is not, and the last word of the
   `wait` command is `stack-update-complete`.
3. Start the workflow as in [C1](#c1-the-backend-image) and approve it. With no agent, take the digest from the
   run and use `deploy.sh` without `--first-install`.
4. **Expect** `Revision … is serving.` If the workflow says *no result in time*, look at the host before you
   try again: the release may still be running.
5. Repeat C3 and look at your other applications. If the proxy is a container and answers `502`, reload it.

A release that says it needs `--maintenance` interrupts the service. Follow the maintenance procedure in the
[README](../infrastructure/staging/README.md#releases).

## Every month

- Repeat [D1](#d1-restore-to-a-moment-in-isolation) without the two tasks: `--latest`, compare, stop, remove the copy.
- Look at the alarms, the free space, the certificate's end date and the AWS bill. Remove old images
  ([README](../infrastructure/staging/README.md#releases)).
- Install the system's security updates, at a quiet time.
- Repeat [the check of the metadata rule](#b9-give-the-server-its-permissions), after the updates and their reboot.
  Look again whether each exception of A5 is still needed.

## Remaining risks

- One server and one region: when it is down, synchronization waits. The app keeps working offline.
- Up to about 5 minutes of the newest changes exist only on the server's disk.
- Root on the server, and everybody in the group `docker`, can read all Dayflow secrets. So can every user
  with an exception from [step A5](#a5-who-uses-the-metadata-service).
- A complete loss of the server is not scripted and was not rehearsed
  ([The host is lost](../infrastructure/staging/RECOVERY.md#the-host-is-lost)).

## Not confirmed

These points could not be checked from documentation or without your server. Trust what you see.

- Whether Google really refuses the same application ID and SHA-1 in two projects, and with which message.
- How your server issues certificates, which proxy it runs, and its system and package manager.
- The volume size and the memory: starting values, not measurements.
- Whether the old app can read an export of the **activated** build (G3). It could read one of the new offline build.
