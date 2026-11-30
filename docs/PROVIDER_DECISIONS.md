# Provider decisions

For the owner: what each external service is for, what the demo uses today, the options for production and what
must be decided before go-live (PLAN.md section 12). Nothing here is bought or activated without the owner's approval.
Prices and free tiers change; **verify current pricing and limits with the provider at decision time** — this
document deliberately does not quote figures.

| Capability | Demo today | Production options | Data handled | Needed to switch | Decision |
|---|---|---|---|---|---|
| Hosting | Local machine, `java -jar` | Own server or VPS (Linux, Java 21) behind nginx; any cloud VM | Everything | Server, domain, TLS certificate (Let's Encrypt is free) | Open |
| Database | Local PostgreSQL 18 | Same server, or managed PostgreSQL (cloud provider) | Everything | Connection URL, user, backups configured | Open |
| Backups | `scripts/backup` to local disk | Same scripts to a second machine or object storage (encrypted) | Everything | Storage location, retention period | Open |
| Email | Captured in the app (Demo mailbox) | Any SMTP transactional provider, or the institution's mail server | Names, email addresses, notification text | SMTP host, user, password, verified sender domain (SPF/DKIM) | Open |
| Payments | Labelled sandbox gateway (`/payments/sandbox`) | An Indian payment gateway with UPI/cards and signed webhooks | Payer name, amount, gateway reference (no card data stored) | Merchant account, API keys, webhook secret, adapter implementation (not built yet) | Open |
| File storage | Local private directory | Same server disk (backed up), or S3-compatible object storage | Uploaded documents, exports | Disk/bucket, backup plan | Open |
| Virus scanning | None | ClamAV (free, self-hosted) or a scanning API | Uploaded files | Install/integrate (security open item 3) | Open |
| SMS / WhatsApp | Not used (simulated only) | SMS/WhatsApp business providers with approved templates | Phone numbers, short messages | Provider account, DLT/template registration (India) | Not needed for launch |
| GPS (transport) | Simulated, clearly labelled (Track B) | Vehicle tracking hardware/provider | Vehicle locations | Hardware and integration | Track B |
| Monitoring | Local logs, `/management/health` | Server monitoring with alerts (self-hosted or hosted) | Logs (redacted), metrics | Alert recipients | Open |
| Mobile push (Phase 7) | — | Firebase Cloud Messaging / Apple Push Notification service | Device tokens | Developer accounts | Phase 7 |

## Switching a capability from demo to production

1. Owner approves the provider and any cost (record the date and approver in the table).
2. Configure it only in `/etc/college/college.env` (see `deploy/college.env.example`); never commit credentials.
3. Test against the provider's sandbox/test mode in staging; then a small live check.
4. Remove the demo setting: production refuses to start with demo seed data, mock payments, captured mail or demo
   secrets (`ProductionSafetyGuard`).
5. Do not copy demo (synthetic) students, fees or payments into production.
