# Security review

Scope: the whole repository (backend, frontend, build and deploy files), reviewed against PLAN.md section 11 on
2026-11-30 at the end of Phase 5 (Track A) / start of Phase 6. Automated scanners cannot prove the absence of
vulnerabilities; this review and the scans are repeated before each release.

## How to run the automated checks

```bash
node scripts/security/run-scans.mjs            # writes release-evidence/<date>/security/summary.md and reports
node scripts/security/run-scans.mjs --strict   # also exits 1 on a FAIL (use in the release pipeline)
```

| Check | Tool | Needs |
|---|---|---|
| Frontend dependencies | `npm audit --omit=dev` | npm, network |
| Secrets in tracked files | built-in pattern scan; allowlist in `scripts/security/secret-allowlist.txt` | nothing |
| SBOM | CycloneDX Maven plugin (backend), `npm sbom` (frontend) | network on first run |
| Java dependency CVEs | OWASP Dependency-Check CLI (`dependency-check` on PATH) | install; an NVD API key makes updates practical |
| Running application | OWASP ZAP baseline: `zap-baseline.py -t https://staging.example.edu -r zap.html` (or the ZAP desktop "Automated scan") | ZAP; an authorised demo/staging URL only |

## Latest results (2026-11-30, commit on `feature/phase6-data`)

| Check | Result |
|---|---|
| npm audit (frontend, production dependencies) | PASS — 0 critical, 0 high, 0 moderate, 0 low |
| Secret scan | PASS — 404 tracked files, no findings |
| SBOM | Generated — 118 backend components, 11 frontend components |
| OWASP Dependency-Check | NOT RUN — tool not installed on the build machine (open item 1) |
| ZAP baseline | NOT RUN — needs a staging deployment (open item 2) |
| Backend tests (authorisation, scoping, payments, approvals) | PASS — `./mvnw test`, see `docs/IMPLEMENTATION_STATUS.md` |

## Manual review

| Area | What was checked | Result |
|---|---|---|
| Authentication and sessions | HttpOnly `CMS_SESSION` cookie, `Secure` in production, SameSite=Lax, 30-minute idle timeout, sessions ended on password change/suspension; lockout after 5 failures; OTP and reset rate limits | OK |
| CSRF | Cookie-to-header token on every mutation; only login/OTP/CSRF bootstrap, public forms and the signed payment webhook are exempt | OK |
| Access control | Every service method checks permission and department scope; record-level rules for students, staff, mentoring, files; self-approval blocked; tests cover denials (403/404) per module | OK |
| Confidential data | Counselling notes only for author and Counsellor role, reads audited; anonymous survey answers stored apart from participation; evidence files private; export department scope fixed at request time | OK |
| Injection | All SQL uses bind parameters; the few concatenated fragments are placeholder lists or constant clauses (checked: `ApprovalService.userNames`, `NotificationController`, list endpoints, `PostService.audienceMatch`, `SurveyService` filters) | OK |
| XSS | React escapes output; no `dangerouslySetInnerHTML`; CSP `script-src 'self'`, `frame-ancestors 'none'` (styles allow inline for the component library) | OK |
| CSV/formula injection | Export cells starting with = + - @ are prefixed with an apostrophe (`Csv.line`, tested) | Fixed in Phase 6 |
| Uploads | Size limit, extension allow-list, content signature check, generated storage keys (no user path), files outside the web root, per-record read/attach policies | OK; malware scanning open (item 3) |
| Payments | Signed webhook checked before deduplication, verified against the gateway record, idempotency keys, append-only ledger | OK (sandbox only) |
| Rate limits | Login, OTP, password reset, public admission forms and status, **certificate verification (added)**. The per-address sign-in limit can be raised for load tests (`app.security.login-ip-limit`); `ProductionSafetyGuard` refuses to start production with it raised | Fixed in Phase 6 |
| Concurrent sign-in | Load tests found that two simultaneous sign-ins to one account failed with 409 (optimistic lock on the last-login time); fixed with a plain update and covered by `ConcurrentLoginTest` | Fixed in Phase 6 |
| Client IP behind the proxy | Production now uses `server.forward-headers-strategy: native` and listens on 127.0.0.1, so rate limits and audit IPs see the real client instead of the proxy | Fixed in Phase 6 |
| Personal data at rest | Import uploads deleted after commit or discard (**added**); exports are private files | Export retention open (item 4) |
| Production configuration | `ProductionSafetyGuard` refuses demo seed, mock payments, captured mail, demo secrets, non-https URL; no demo accounts in production; first administrator through `APP_BOOTSTRAP_ADMIN_EMAIL` (**added**) | OK |
| Management endpoints | Only `health` and `info` exposed, details hidden, blocked at the proxy | OK |
| Secrets | None committed (scan); production values only in `/etc/college/college.env` | OK |

## Open items

| # | Item | Severity | Owner / next step |
|---|---|---|---|
| 1 | Java dependency CVE scan not run | Unknown until run | Install OWASP Dependency-Check (or use GitHub Dependabot on the repository) and run before release |
| 2 | No dynamic (ZAP) scan yet | Unknown until run | Run the ZAP baseline against a staging deployment; record results here |
| 3 | Uploaded files are not virus-scanned | Medium | Decide on ClamAV (free, self-hosted) or a provider; scan on upload and quarantine (PLAN.md section 11) |
| 4 | Export files are kept until deleted; no automatic expiry | Low | Add a retention job (e.g. delete export files after 7 days) — agree the period with the owner |
| 5 | Rate limiter is in memory, per server | Low | Fine for one server; move to a shared store if the app runs on several servers |
| 6 | Retention and consent rules for personal data | — | Institution and owner decision (PLAN.md section 11) |
