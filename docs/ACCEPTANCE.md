# Web application acceptance (Phase 6)

For the owner and anyone signing off the web application before production setup and the mobile phase. It maps
every module in PLAN.md section 5 and every phase in section 14 to where it is built and how it is proven, and lists
what is not done and what needs an owner decision. Detailed evidence per requirement is in
`docs/IMPLEMENTATION_STATUS.md`; the demo walkthrough accounts are in the README.

## 1. Requirement matrix (PLAN.md section 5)

| Module | Status | Backend | Proven by (integration tests) | Screens |
|---|---|---|---|---|
| College setup | Done | `organization` | `AuthIntegrationTest`, Phase 2 tests (setup data) | College setup menu |
| Admissions | Done | `admissions` | `Phase2WorkflowTest` (end-to-end admission) | Admissions |
| Students | Done | `students` | `Phase2WorkflowTest`, `Phase2ManagementTest` (promotion) | Students, My record |
| Staff / HR | Done | `staff` | `Phase2ManagementTest` (onboarding, transfer, exit) | Staff, Recruitment |
| Payroll | Done (rates need jurisdiction check) | `payroll` | `Phase5OperationsTest.payroll…` | Payroll, My payslips |
| Academic registration | Done | `registration` | `Phase3AcademicTest` (electives, capacity, prerequisites) | Registration |
| Curriculum | Done | `curriculum` | `Phase3AcademicTest.curriculum…` | Curricula |
| Timetable | Done | `timetable` | `Phase2WorkflowTest`, `Phase2ManagementTest` (swaps, extra classes) | Timetables, My classes |
| Attendance | Done | `attendance` | `Phase2WorkflowTest` (marking, corrections, percentages) | Attendance sheets |
| Leave and substitution | Done | `leave` | `Phase2WorkflowTest` (coverage, substitutes) | Leave, Coverage |
| Appointments | Done | `appointments` | `AppointmentTest` (concurrent booking, reschedule) | Appointments |
| Permissions | Done | `approvals`, `events` | `ApprovalEngineTest`, `Phase4EventsTest` | My requests, Approvals, Events & trips |
| Exams | Done | `exams` | `Phase3AcademicTest` (eligibility, moderation, publication, revaluation) | Exams, Marks, Results |
| Learning materials | Done | `materials` | `Phase3AcademicTest.teachersPublishMaterials…` | My courses |
| Finance | Done (sandbox gateway) | `finance` | `Phase3FinanceTest` (dues, ledger, sandbox payment, refunds, scholarships) | Fees, Payments |
| Transport | Done (simulated GPS) | `transport` | `Phase4OperationsTest.transport…` | Transport, My transport, My trips |
| Activities | Done | `activities` | `Phase4OperationsTest.activities…` | Clubs & activities |
| News / circulars | Done | `content` | `Phase4ContentTest` (review, audience, acknowledgment, revision, public) | Circulars & news |
| Faculty achievements | Done | `content` | `Phase4ContentTest.achievement…` | Achievements |
| Library | Done | `library` | `Phase4OperationsTest.library…` | Library |
| Hostel | Done | `hostel` | `Phase5OperationsTest.hostel…` | Hostel, My hostel |
| Placements | Done | `placements` | `Phase5PlacementQualityTest.eligibleStudents…` | Placements |
| Research | Done | `research` | `Phase5AcademicServicesTest.research…` | Research |
| Mentoring | Done | `mentoring` | `Phase5AcademicServicesTest.advisers…` | Mentoring, My adviser |
| Certificates | Done | `certificates` | `Phase5AcademicServicesTest.certificates…`, `transcripts…` | My certificates, Certificate requests, /verify |
| Resources | Done | `resources` | `Phase4OperationsTest.resourceBookings…` | Rooms & resources |
| Procurement / assets | Done | `procurement` | `Phase5OperationsTest.procurement…` | Purchasing, Assets & stock |
| Student services | Done | `services` | `Phase5OperationsTest.tickets…` | Help desk, Grievances, Lost & found, Discipline, Clearance |
| Visitors / gate passes | Done | `visitors` | `Phase5OperationsTest.visitors…` | Visitors, Gate passes |
| Alumni | Done | `alumni` | `Phase5OperationsTest.alumni…` | Alumni |
| Quality | Done | `quality` | `Phase5PlacementQualityTest.courseFeedback…`, `accreditation…` | Feedback & surveys, Accreditation |
| Reports | Done | `reporting`, `dataops` | `Phase6DataOpsTest.exports…` | Dashboard, Reports & exports, Audit log |

Cross-cutting (PLAN.md sections 4, 6, 8, 11): roles and default-deny permissions, no self-approval, delegation,
audit, notifications/outbox, private file access policies, imports, rollover, exports, production safety guard —
all done; see `docs/IMPLEMENTATION_STATUS.md` and `docs/SECURITY_REVIEW.md`.

## 2. Phase acceptance (PLAN.md section 14)

| Phase | Acceptance evidence required | Evidence |
|---|---|---|
| 0 | Fresh setup and packaged single-URL smoke test | `scripts/build/build.mjs` (verifies the JAR); Playwright runs against the packaged JAR |
| 1 | Permissions and self-approval tests; invitation/login; request stage flow | `ApprovalEngineTest`, `AuthIntegrationTest`, `UserAdministrationTest`; Playwright `auth`, `roles` |
| 2 | End-to-end admission; absent faculty coverage; concurrent booking conflict tests | `Phase2WorkflowTest`, `AppointmentTest`; Playwright `workflows` |
| 3 | Approved result publication; versioned curriculum; sandbox payment reconciliation | `Phase3AcademicTest`, `Phase3FinanceTest`; Playwright `phase3` |
| 4 | Capacity checks; approval-to-publication flow; loans and booking conflicts | `Phase4ContentTest`, `Phase4EventsTest`, `Phase4OperationsTest`; Playwright `phase4to6` |
| 5 | Complete workflows with scoped permissions and module tests | `Phase5AcademicServicesTest`, `Phase5PlacementQualityTest`, `Phase5OperationsTest`; Playwright `phase4to6` |
| 6 | Requirement matrix complete; release evidence; restore rehearsal | This document; section 3 below; `docs/RUNBOOK.md` restore rehearsal |
| 7 | Native app | Not started — begins after this acceptance |

## 3. Release evidence (latest)

Recorded on 2026-11-30 / 12-01 on the development laptop (Windows 11, Java 21, PostgreSQL 18, app and load generator on
the same machine). Results are valid for this machine and the synthetic demo data only.

| Check | Command | Result |
|---|---|---|
| Backend integration tests | `cd backend && ./mvnw test` | 100 run, 0 failed, 0 skipped |
| Frontend checks | `npm run typecheck`, `npm run lint`, `npm test`, `npm run build` | Pass |
| Browser tests (packaged JAR) | `npx playwright test --project=chromium --project=firefox --project=webkit --project=mobile` | 53 passed, 5 skipped (date-dependent), 0 failed |
| Page sweep, every role (packaged JAR) | `E2E_SWEEP=1 npx playwright test sweep --project=chromium --workers=4` | 23 accounts (one per role), 2,164 page visits: 0 server errors, 0 script errors, 0 errors on menu pages; 566 direct visits outside a role's menu correctly refused (2026-12-01) |
| Load: mixed workload (acceptance) | `node tests/jmeter/run.mjs mixed-workload --users 50 --duration 300` | 6,704 requests, 0.00% errors; p95 reads ≤ 18 ms, writes ≤ 25 ms — PASS |
| Load: read workload | 50 users, 120 s | 2,576 requests, 0% errors, p95 ≤ 20 ms — PASS |
| Load: authentication | 20 users, 60 s | 542 requests, 0% errors, sign-in p95 81 ms — PASS |
| Load: attendance submission | 20 users, 60 s | 548 requests, 0% errors, submit p95 40 ms — PASS |
| Load: approval decisions | 20 + 2 users, 60 s | 566 requests, 0% errors (after the concurrent sign-in fix) — PASS |
| Load: appointment booking | 20 users, 60 s | 536 requests, 87 bookings, 0% errors — PASS |
| Load: results spike | 20 users, 10 s ramp-up | 546 requests, 0% errors — PASS |
| Security scans | `node scripts/security/run-scans.mjs` | npm audit clean; secret scan clean; SBOM generated; Dependency-Check and ZAP not run (open) |
| Restore rehearsal | `scripts/backup` + `scripts/restore` | PASS (key tables and files verified) — see `docs/RUNBOOK.md` |

Found and fixed by these runs: two simultaneous sign-ins to one account failed with 409 (optimistic lock on the
last-login time) — fixed, covered by `ConcurrentLoginTest`.

## 4. Not done, and decisions for the owner

| Item | Why it is open | Needed from the owner |
|---|---|---|
| Live payment gateway | Only the labelled sandbox exists (PLAN.md section 12) | Choose a gateway; approve a merchant account |
| Production email | Demo captures mail in the app | Choose an SMTP provider or the institution's mail server |
| Hosting, backups off-site, monitoring | Runbook written; nothing provisioned | Approve hosting and storage (`docs/PROVIDER_DECISIONS.md`) |
| Virus scanning of uploads | Security open item 3 | Approve ClamAV (free) or a provider |
| Java dependency CVE scan, ZAP scan | Tools not installed here; need staging | Install Dependency-Check / enable Dependabot; provide a staging URL |
| Payroll statutory rules and reports | Deduction rates are configurable inputs, not verified law | Confirm PF/ESI/PT/TDS rules for the state; decide on statutory reports |
| GPS tracking for buses | Positions are simulated and labelled | Choose tracker hardware/provider if wanted |
| Data retention and consent rules | PLAN.md section 11 | Agree periods for exports, logs, alumni data |
| User acceptance | Built and tested by the developers only | Walk through the demo with staff representatives and sign off |
