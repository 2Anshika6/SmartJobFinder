# Phase 13 deploy runbook

Everything code-shaped for this phase already exists in the repo:

| File | Role |
|---|---|
| `backend/Dockerfile` | Spring Boot image (multi-stage Maven build) |
| `ai-service/Dockerfile` | FastAPI image |
| `infra/Dockerfile.caddy` | Builds the React frontend, bundles it with Caddy |
| `infra/Caddyfile` | Reverse proxy + automatic HTTPS + SPA static serving |
| `infra/docker-compose.prod.yml` | The six-container prod topology |
| `.github/workflows/deploy.yml` | test -> build -> push to GHCR -> SSH deploy |

What's left needs things only you can provide: a card for the VPS and domain, and access to your own GitHub
repo settings and Cloudflare account. This is the exact sequence; each step names the file or command it
uses.

## 1. Domain + VPS

- Buy a domain — Cloudflare Registrar sells at cost (~$12/yr), and you'll want the domain on Cloudflare's
  nameservers anyway for step 5.
- Provision **Hetzner Cloud, CX32, Ubuntu 24.04 LTS** (~€7/mo). 8 GB RAM / 4 vCPU — see docs/PLAN.md §11 for
  why this size and not smaller.

## 2. Harden the box

SSH in as root once, then:

```bash
adduser deploy
usermod -aG sudo deploy
rsync --archive --chown=deploy:deploy ~/.ssh /home/deploy   # copy your key, not a password
# In /etc/ssh/sshd_config: PasswordAuthentication no, PermitRootLogin no
systemctl restart ssh

apt update && apt install -y ufw fail2ban unattended-upgrades
ufw allow 22 && ufw allow 80 && ufw allow 443 && ufw enable
dpkg-reconfigure -plow unattended-upgrades

fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
echo '/swapfile none swap sw 0 0' >> /etc/fstab
```

From here on, SSH in as `deploy`, not root.

## 3. Install Docker

```bash
curl -fsSL https://get.docker.com | sh
sudo usermod -aG docker deploy   # log out/in once for this to take effect
docker compose version           # confirm Compose v2, not the old docker-compose
```

## 4. Get the compose files onto the box

You only need `infra/` on the server — the app images come from GHCR, not a local build.

```bash
mkdir -p ~/jobfit/infra
scp infra/docker-compose.prod.yml deploy@<vps-ip>:~/jobfit/infra/
scp infra/Caddyfile deploy@<vps-ip>:~/jobfit/infra/         # only read at image build time, but harmless to have
scp infra/.env.example deploy@<vps-ip>:~/jobfit/infra/.env
```

Then on the box, edit `~/jobfit/infra/.env` and fill in every value under "Production only" plus the shared
ones (`DB_PASSWORD`, `REDIS_PASSWORD`, `ANTHROPIC_API_KEY`, real `S3_BUCKET`/`AWS_REGION`). Leave `IMAGE_TAG`
blank for now — CI fills it in on first deploy.

Set `JWT_SECRET` and a separate `AI_SERVICE_TOKEN` before deploying. Generate each independently with
`openssl rand -base64 48`. Set `GEMINI_API_KEY` to enable tailoring. Give the backend identity
`s3:ListBucketVersions` on the resume bucket and `s3:DeleteObjectVersion` on the master-upload prefix so it
can clear abandoned versions. Use private, versioned storage.

Configure `SMTP_HOST`, `SMTP_PORT`, `SMTP_FROM`, and any required `SMTP_USERNAME` and `SMTP_PASSWORD`
before deploying email verification. Use an address your mail provider allows as the sender. The production
Compose defaults use authenticated SMTP with STARTTLS. For a Gmail sender account that supports app passwords,
use `smtp.gmail.com`, port `587`, the sender's Gmail address for the login and From address, and an app
password stored in `SMTP_PASSWORD`. Gmail recipients can also receive codes sent by another SMTP provider.
[Gmail SMTP settings](https://developers.google.com/workspace/gmail/imap/imap-smtp) and
[Google app password requirements](https://support.google.com/accounts/answer/185833).

New registrations must verify their address before receiving an application session. Existing accounts with
passwords verify on their next sign-in. Already-issued sessions remain valid until they expire. Confirm
delivery from the configured sender and verify a test registration before opening access.

Copy the current production Compose file to the server when updating an existing installation. The image
deployment workflow updates the image tag in the server's environment file and uses the Compose file already
on that host.

```bash
chmod 600 ~/jobfit/infra/.env
```

## 5. DNS + Cloudflare

- Add the domain to Cloudflare, point its nameservers there (your registrar's dashboard).
- DNS record: `A  <subdomain or @>  <vps-ip>`, proxied (orange cloud) — this is what hides the origin IP.
- **Cloudflare Access** (Zero Trust dashboard) can add an external gate to the hostname. Users still sign in to
  JobFit, and Spring verifies account-level authorization.
  - If you later want Grafana Cloud or Uptime Kuma to reach `/actuator/prometheus` or `/actuator/health`
    without a human login, create an Access **service token** and use it (not your own login) from that
    tool's scrape/check config — the interactive login prompt only applies to browsers.

## 6. GitHub Actions secrets

Repo Settings -> Secrets and variables -> Actions:

| Secret | Value |
|---|---|
| `DEPLOY_HOST` | the VPS IP |
| `DEPLOY_USER` | `deploy` |
| `DEPLOY_SSH_KEY` | a private key whose public half is in `deploy`'s `~/.ssh/authorized_keys` (generate a dedicated deploy key, don't reuse your personal one) |

No GHCR secret needed — `.github/workflows/deploy.yml` uses the repo's own `GITHUB_TOKEN`, which already has
package-publish rights for this repo.

## 7. First deploy

Push to `main` (or run the workflow manually from the Actions tab). The workflow:

1. runs the backend/ai-service/frontend test suites,
2. builds and pushes three images to `ghcr.io/<you>/jobfit-{backend,ai-service,caddy}:<short-sha>`,
3. SSHes in, rewrites `IMAGE_TAG` in `infra/.env` to that SHA, and runs
   `docker compose -f infra/docker-compose.prod.yml --env-file infra/.env pull && ... up -d`.

Flyway runs your migrations on Spring Boot's startup — a schema change deploys itself along with the code
that needs it, no separate migration step.

Back up the database before an upgrade from V9 or earlier. The Flyway callback copies V9 applications and ATS
scans to `legacy_v9_application` and `legacy_v9_ats_scan` before V10 runs. A later migration restores rows whose
linked variant identifies their owner and job. Ownerless rows stay in those tables until an operator can verify
their ownership. If V10 already ran before the archive callback was added, use a pre-V10 backup to recover
deleted rows.

To grant catalog permissions, have the user register, verify the identity separately, and set `is_operator` on
that existing profile using a trusted database connection. The user should sign out and back in to refresh the
catalog controls. The following statement grants catalog access to the matching account.

```sql
UPDATE user_profile SET is_operator = true
WHERE lower(email) = lower('operator@example.com') AND email_verified_at IS NOT NULL
RETURNING id, email;
```

For account recovery, verify identity before changing an email or replacing a password hash through
trusted database administration. Case-collision migrations preserve the accounts and record original addresses
in `account_email_collision`. Resolve each collision separately and reclaim an original address only after
assigning it to the verified profile. Use a BCrypt hash generated for a new user-controlled password.

Watch it land:

```bash
ssh deploy@<vps-ip> 'docker compose -f ~/jobfit/infra/docker-compose.prod.yml ps'
curl -s https://<your-domain>/actuator/health
```

By default, GHCR images pushed from a private repo are private too — the VPS needs to authenticate to pull
them. Either make the packages public (Package settings on GitHub, simplest for a single-user project), or
`docker login ghcr.io` once on the VPS with a personal access token that has `read:packages`.

## 8. Backups

Nightly `pg_dump`, offsite, 14-day retention:

```bash
# ~/jobfit/backup.sh
#!/bin/bash
set -euo pipefail
cd ~/jobfit
docker compose -f infra/docker-compose.prod.yml --env-file infra/.env exec -T postgres \
  pg_dump -U "${DB_USERNAME:-jobfit}" "${DB_NAME:-jobfinder}" | gzip > "/tmp/jobfit-$(date +%F).sql.gz"
# upload /tmp/jobfit-$(date +%F).sql.gz to B2/S3 with your bucket's lifecycle rule set to expire after 14 days
rm "/tmp/jobfit-$(date +%F).sql.gz"
```

`crontab -e` on the box: `0 3 * * * ~/jobfit/backup.sh`.

**Restore it once, on purpose**, before you trust it — a backup nobody has restored is a hope, not a backup.

## 9. Monitoring

- **Uptime Kuma** (self-hosted, e.g. on a free-tier host elsewhere) or **UptimeRobot** (free): monitor
  `https://<your-domain>/actuator/health`, expect `{"status":"UP"}`.
- **Grafana Cloud free tier**: point its Prometheus remote-write agent at
  `https://<your-domain>/actuator/prometheus` (through the Access service token from step 5). Consumer lag
  per topic and DLQ-topic lag both come from the same metric family (Spring Kafka's Micrometer bindings,
  wired automatically once `micrometer-registry-prometheus` is on the classpath — see the Phase 12 commit) —
  alert on DLQ consumer-group lag > 0 and on growing lag for the main groups.

## What to cut if the box is tight

- **Kafka UI**: not in `docker-compose.prod.yml` at all (dropped per docs/PLAN.md §11). Run it locally
  against an SSH tunnel to the VPS's Kafka port when you actually need to look inside a topic.
- **Playwright** (if you add it later for JS-heavy career sites): the memory spike in the sizing table. The
  manual-paste-a-job fallback already in Phase 3/4a covers those companies without it.

Never cut backups or Cloudflare Access.
