# Work split — two developers, Phases 3–6

Phases 0–3 are complete. Phase 3 (including fees, payments and scholarships) was built in one piece by the owner's
decision, so Track B starts at Phase 4. The remaining web work is split into two **tracks** so two people (each with their
own AI assistant — Claude Code, Cursor or other) can build in parallel with little overlap. Ownership is by module, not
by phase: modules that depend on each other stay with the same owner.

| Track | Owner | Theme |
|---|---|---|
| **A — Academics** | _(name)_ | What is taught, assessed and certified |
| **B — Operations & finance** | _(name)_ | Money, facilities and campus services |

## Track A — Academics

| Phase | Module | Backend package | Notes |
|---|---|---|---|
| 3 (done) | Curriculum (versioned syllabus, outcomes, proposals, batch mapping, lesson plans) | `curriculum` | PLAN 6.6 |
| 3 (done) | Course registration (electives, prerequisites, credits, degree progress) | `registration` | Uses `academics` subjects/offerings |
| 3 (done) | Learning materials (materials, assignments, submissions, feedback) | `materials` | Files via `FileAccessPolicy` |
| 3 (done) | Exams and results (schedule, eligibility snapshot, hall tickets, marks, moderation, grading rules, publication, revaluation, supplementary) | `exams` | Eligibility reads attendance % |
| 4 | Circulars / news (draft → review → publish, audience, acknowledgment) | `content` | PLAN 6.8 |
| 4 | Faculty achievements and evidence verification | `content` (achievements) | |
| 4 | Event / trip / exam-participation permissions | `approvals` request types | Approval engine already exists |
| 5 | Mentoring (meetings, follow-up, confidential counselling) | `mentoring` | Builds on `adviser_assignments` (V9) |
| 5 | Certificates (bonafide, transcript, transfer; serials, verification, revocation) | `certificates` | Transcript needs published results |
| 5 | Research (projects, publications, grants, ethics) | `research` | |
| 5 | Placements (companies, eligibility, applications, offers, internships) | `placements` | Eligibility needs results |
| 5 | Quality (course/faculty feedback, surveys, accreditation evidence) | `quality` | |

## Track B — Operations & finance

**Update (2026-11-30):** the owner reassigned all remaining Track B work (Phases 4–6) to the Track A developer
(Claude Code). Person B should not start these modules; coordinate with the owner before picking up any work.

| Phase | Module | Backend package | Notes |
|---|---|---|---|
| 3 (done) | Fees (fee plans, installments, obligations, concessions, receipts, refunds, ledger) | `finance` | PLAN 6.7 — decimal amounts, immutable entries |
| 3 (done) | Payments (sandbox/mock adapter, idempotent callbacks, reconciliation) | `finance.payments` | Never trust frontend success |
| 3 (done) | Scholarships (applications, review, award) | `finance` | Approval engine |
| 4 | Transport (vehicles, drivers, routes, stops, allocation with capacity, trips, maintenance, simulated GPS) | `transport` | Transport fees post to `finance` |
| 4 | Library (catalog, copies, loans, renewals, reservations, fines) | `library` | Fines post to `finance` |
| 4 | Resource bookings (rooms, labs, auditorium, equipment; overlap checks) | `resources` | Reuse the exclusion-constraint pattern from `appointments` |
| 4 | Activities (clubs, sports, events, registrations, attendance, certificates of participation) | `activities` | |
| 5 | Hostel (rooms, beds, allocation with capacity, visitor rules, maintenance) | `hostel` | Hostel fees post to `finance` |
| 5 | Payroll (salary components, pay runs, approval, payslips) | `payroll` | Jurisdiction rules need owner verification |
| 5 | Procurement and assets (vendors, requests, quotes, POs, goods receipt, stock, assets, maintenance) | `procurement` | Approval engine for purchases |
| 5 | Student services (grievances, tickets, lost and found, discipline, clearance) | `services` | Sensitive data: dedicated permissions |
| 5 | Visitors and gate passes | `visitors` | |
| 5 | Alumni (records, events, mentoring, consent) | `alumni` | |

## Phase 6 — together

Track A finished Phases 3–5 first, so Phase 6 is split by task now; Track B joins when its Phase 4–5 modules are merged.

| Task | Owner | Notes |
|---|---|---|
| Imports (students, staff), academic-year rollover, report exports | A | `dataops` package, `V17`; Track B adds its own report types to `ExportService` (library loans, hostel occupancy, transport allocation…) |
| Security: scan scripts (dependencies, secrets, SBOM), manual review notes, upload/rate-limit/production-guard checks | A | `scripts/security`, `docs/SECURITY_REVIEW.md` |
| Runbooks: deploy, backup and restore rehearsal, release checklist, provider decisions | A | `scripts/backup`, `scripts/restore`, `docs/RUNBOOK.md`, `docs/PROVIDER_DECISIONS.md` |
| JMeter load tests (`tests/jmeter`: plans, CSV fixtures, run instructions) | B | PLAN.md section 10; run only against a dedicated environment |
| Playwright: Firefox/WebKit smoke runs; specs for Track B screens | B | Track A adds specs for its own Phase 4–6 screens |
| Demo acceptance and the requirement matrix | Both | Each owner signs off their modules in `docs/IMPLEMENTATION_STATUS.md` |

Phase 7 (React Native) starts after the web app is accepted.

## Cross-track contracts

Where one track uses the other's data, agree the contract first and build against it:

| Consumer (track) | Needs from (track) | Contract |
|---|---|---|
| Transcripts, placements (A) | Fee dues / no-dues status (B) | `FinanceStatus.hasOutstandingDues(studentId)` service method, read-only |
| Exam hall tickets (A) | Fee clearance (B) | Same method; hall ticket shows a warning, never silently blocks unless policy says so |
| Library / hostel / transport fees (B) | Student and batch data (Phase 2, done) | Existing `students` package |
| Exam eligibility (A) | Attendance % (Phase 2, done) | Existing `AttendanceService` |

Until the providing side exists, the consumer codes against an interface with a stub that returns "no dues".

## Rules that prevent collisions

1. **Branches.** Branch from `develop` per module: `feature/<module>` (e.g. `feature/exams`, `feature/fees`). Open a
   pull request into `develop` when the module works end to end with tests. Keep branches short-lived; pull `develop`
   into your branch at least daily. `develop` → `main` at each phase milestone, after both tracks' modules for that
   phase are merged and the full suite passes.
2. **Flyway migration numbers are the main conflict risk.** Two branches will both want `V11`. Rule: **before opening
   your PR, rebase on `develop` and rename your new migration(s) to the next free number** on `develop`. Never edit or
   renumber a migration that is already merged. One migration file per module per PR is preferred.
3. **Permissions.** Add new permission keys and role grants in your module's own migration, never by editing `V3`.
4. **Shared files** get small additions from both tracks: `frontend/src/app/nav.ts`, `frontend/src/app/routes.tsx`,
   `README.md`, `docs/IMPLEMENTATION_STATUS.md`, `docs/ASSUMPTIONS.md`. Add your own lines in your own section; on a
   merge conflict keep both sides.
5. **Demo data.** Each module adds its own `DemoSeedStep` class with its own `name()` and `order()` (Track A uses
   orders 30–49, Track B uses 50–69). Do not edit `FoundationSeed` or `PeopleSeed`.
6. **Tests.** Every module ships integration tests (`IntegrationTestBase`). Tests share one database: create your own
   users with `newUser(...)` and your own records; do not change the shared demo accounts (for example, never fail
   logins against them — that locks the account). Run the **full** backend suite before every PR.
7. **Definition of done** is PLAN.md section 15: works through UI and API, server-side permissions, reproducible
   migration, positive and negative tests, docs updated. Update your rows in `docs/IMPLEMENTATION_STATUS.md` in the
   same PR.
8. **AI assistants.** Both developers' tools must follow `AGENTS.md` (Cursor loads it through `.cursor/rules/`; Claude
   Code through `CLAUDE.md`). If your assistant proposes a different pattern than `AGENTS.md`, follow `AGENTS.md` or
   change it in a PR both people agree on.

## Suggested order inside each track

- **Track A:** curriculum → registration → exams/results (largest; start early) → materials → Phase 4 content → Phase 5.
- **Track B:** resource bookings → library → transport (fees post through `finance`, already built) → activities → Phase 5.

Phase 3 (including `finance` and `exams`) is done, so the cross-track contracts below already exist: use `FinanceStatus`,
and post module fees as `fee_obligations` plus ledger `CHARGE` entries through `finance.Ledger`.
