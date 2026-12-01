# Operations runbook

For whoever installs, upgrades and looks after the college portal on a server. It covers one server running the
single JAR behind HTTPS, with PostgreSQL on the same or another machine. Commands are for Linux; Windows equivalents
are noted where they differ.

## 1. What runs where

| Part | Where | Notes |
|---|---|---|
| Application | `college-management.jar` (Java 21), port 8080 on localhost | Serves the web pages and `/api/v1`; started by systemd (`deploy/college.service`) |
| HTTPS | Reverse proxy (nginx sample: `deploy/nginx.conf`) | Terminates TLS, forwards to `127.0.0.1:8080`; blocks `/management` from outside |
| Database | PostgreSQL 16+ | Not exposed to the internet; the app user owns the schema; Flyway migrates on start |
| Uploaded files | `APP_STORAGE_ROOT` (e.g. `/var/lib/college/uploads`) | Outside the JAR and web root; back it up with the database |
| Configuration | `/etc/college/college.env` (sample: `deploy/college.env.example`) | Readable by root and the service user only; never committed |

## 2. First installation

1. Install Java 21 and PostgreSQL. Create the database and user:
   `sudo -u postgres createuser -P campus_app` then `sudo -u postgres createdb -O campus_app campus`.
2. Create the service user and directories: `useradd -r -s /usr/sbin/nologin college`,
   `mkdir -p /opt/college/releases /var/lib/college/uploads /var/log/college /etc/college`, owned by `college`
   (except `/etc/college`, owned by root, mode 750, group `college`).
3. Build the release on a build machine: `node scripts/build/build.mjs` (runs all checks and tests). Copy
   `backend/target/college-management.jar` to `/opt/college/releases/<version>.jar` and point the symlink
   `/opt/college/college-management.jar` at it. Keep the previous releases.
4. Copy `deploy/college.env.example` to `/etc/college/college.env` and fill in every value. Production refuses to start
   with demo seed data, mock payments, captured mail, a demo webhook secret or a non-https base URL (`ProductionSafetyGuard`).
5. Install `deploy/college.service` to `/etc/systemd/system/`, then `systemctl daemon-reload && systemctl enable --now college`.
6. Install the nginx site from `deploy/nginx.conf`, add the TLS certificate, `nginx -t && systemctl reload nginx`.
7. First administrator: production has no demo accounts. Set `APP_BOOTSTRAP_ADMIN_EMAIL` in `college.env` before the
   first start; the app creates an invited Super Admin for that address (only when no Super Admin exists) and emails
   the invitation. After they have set a password and signed in, remove the variable and restart.
8. Smoke test (section 6).

## 3. Upgrading to a new release

1. Read the release notes for migrations (`backend/src/main/resources/db/migration`, files added since the running
   version) and any new configuration keys.
2. **Back up first** (section 4). Do not continue if the backup fails.
3. Copy the new JAR to `/opt/college/releases/`, switch the symlink, `systemctl restart college`.
4. Watch the log until `Started CollegeApplication` (`journalctl -u college -f`). Flyway applies new migrations at
   start; if one fails the app stops and the database transaction for that migration is rolled back.
5. Smoke test (section 6).

### Rolling back

Switching the symlink back to the previous JAR is safe only when the new release added no migrations, or its
migrations only **added** tables, columns or rows that the old version ignores (all migrations so far, V1–V17, are of
this kind). If a migration changed or removed data the old version needs, restore the pre-upgrade backup instead
(section 5) — this loses changes made after the upgrade, so decide with the owner. Record every rollback.

## 4. Backups

```bash
PGPASSWORD=... node scripts/backup/backup.mjs --db campus --user campus_app --storage /var/lib/college/uploads --out /var/backups/college
```

The output directory holds `db.dump` (PostgreSQL custom format), `files/` (copy of uploads) and `manifest.json`
(row counts, schema version, checksums). Run it nightly (cron/systemd timer) and before every upgrade; copy the
directory to storage on another machine; keep at least 14 daily and 6 monthly copies (owner may change). Backups
contain personal data: encrypt them at rest and restrict access.

## 5. Restore and restore rehearsal

Restore into a **new, empty** database — the script refuses a database that already has tables:

```bash
sudo -u postgres createdb -O campus_app campus_restore_check
PGPASSWORD=... node scripts/restore/restore.mjs --from /var/backups/college/campus-<stamp> --db campus_restore_check \
    --user campus_app --storage /var/lib/college/restore-check/uploads
```

It checks the dump checksum, restores, then compares row counts of key tables, the schema version and every file
checksum with the manifest, and writes `restore-report-<db>.json` next to the backup. To put a restore into service,
stop the app, point `DB_URL` and `APP_STORAGE_ROOT` at the restored database and files, start the app.

**Rehearse once a month and before each release**: restore the latest backup into a scratch database, keep the
report as release evidence, drop the scratch database.

Rehearsal evidence so far:

| Date | Backup | Result |
|---|---|---|
| 2026-11-30 | `campus_dev` (demo data, schema 16, no uploads) | PASS — 12 key tables match, 3 s |
| 2026-11-30 | `campus_test` (schema 17, 9 uploaded files) | PASS — 12 key tables and 9/9 file checksums match, 3 s |

## 6. Smoke test after install, upgrade or restore

- `curl -fsS https://<host>/management/health` from the server via the proxy is blocked; on the server use
  `curl -fsS http://127.0.0.1:8080/management/health` → `{"status":"UP"}`.
- Open `https://<host>/` and refresh a deep link such as `/students` — the page loads (no 404).
- `https://<host>/api/v1/does-not-exist` returns JSON 404, not the web page.
- Sign in as an administrator; open Dashboard, Students, Approvals; sign out.
- Upload and download a small PDF on any record that takes attachments.

## 7. Monitoring and logs

- Health: `/management/health` (liveness/readiness probes enabled), local only.
- Logs: `journalctl -u college`; each request has a correlation id (`X-Correlation-Id`), which error responses show
  to users — search the log for it when someone reports a problem.
- Watch: service restarts, 5xx rate, disk space of the database and upload volumes, backup job success, certificate
  expiry. Alert on failed backups and on the outbox (`select count(*) from outbox_events where status = 'DEAD'`).

## 8. Release checklist (PLAN.md section 11)

- [ ] `node scripts/build/build.mjs` passes (all backend and frontend checks).
- [ ] Playwright suite run against the packaged JAR; results attached.
- [ ] `node scripts/security/run-scans.mjs --strict` run; `release-evidence/<date>/security/summary.md` attached; every
      NOT RUN check explained; no unresolved critical/high finding without a documented decision.
- [ ] ZAP baseline against the staging URL (see `docs/SECURITY_REVIEW.md`).
- [ ] Load test results for the documented environment (`tests/jmeter`, run against a dedicated database with
      `--app.security.login-ip-limit` raised there only; production refuses a raised limit).
- [ ] Restore rehearsal report from the last month.
- [ ] Production configuration reviewed: no demo seed, mock payments, captured mail, demo secrets; HTTPS base URL.
- [ ] Migration list and rollback note in the release notes.
- [ ] Owner approves the release and any costs (`docs/PROVIDER_DECISIONS.md`).
