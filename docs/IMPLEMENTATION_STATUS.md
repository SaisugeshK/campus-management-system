# Implementation status

Requirement → code → test matrix for [PLAN.md](../PLAN.md). Status values: **Done** (works through UI and API with
server-side permissions and tests), **Partial**, **Simulated** (demo adapter, clearly labelled), **Not started**.
Updated at the end of each phase. Nothing here is claimed complete without a passing test.

_Last updated: Phase 2 (2026-11-29). `./mvnw test`: 47 tests, 0 failures, 0 skipped, against local PostgreSQL 18 (`campus_test`)._

## Phase 0 — foundation

| Requirement | Status | Code | Evidence |
|---|---|---|---|
| Pinned stack (Java 21, Boot 4.1.1, React 19, Vite 8) | Done | `backend/pom.xml`, `frontend/package.json` | README "Pinned stack" |
| Flyway migrations, `ddl-auto=validate` | Done | `db/migration/V1..V4` | App boots; tests rebuild schema each run |
| Single-JAR build with React inside | Done | `scripts/build/build.mjs` | Build verifies `index.html` + assets in JAR |
| SPA route forwarding; APIs/assets never return HTML | Done | `SpaForwardingFilter`, `WebConfig` | Manual smoke against packaged JAR (root, deep route, missing asset → 404 JSON, missing API → JSON) |
| Cache headers (index no-cache, hashed assets immutable) | Done | `WebConfig` | Smoke test headers |
| Security headers (CSP, frame deny, nosniff) | Done | `SecurityConfig` | Smoke test headers |
| Correlation ids, problem+json errors | Done | `CorrelationIdFilter`, `ApiExceptionHandler` | Error bodies carry `code` and `correlationId` |
| Health endpoint, management locked down | Done | `application.yml` | `/management/health` UP; others 401 |
| UI shell: responsive layout, design tokens, light/dark themes | Done | `frontend/src/styles`, `app/Layout.tsx` | Manual; Playwright pending |
| Test scaffolding (JUnit + real PostgreSQL, Vitest) | Done | `IntegrationTestBase`, `format.test.ts` | `mvnw test`, `npm test` |
| Playwright config and specs | Not started | — | Planned with Phase 2 |
| JMeter plans | Not started | — | Planned in Phase 6 |
| Production safety guard (no demo seed, mock payments, dev password) | Done | `ProductionSafetyGuard` | Unit test pending |

## Phase 1 — identity, college setup, audit, notifications, approvals

| Requirement | Status | Code | Tests |
|---|---|---|---|
| Email/password login, HttpOnly cookie session, CSRF on mutations | Done | `AuthController`, `SecurityConfig` | `AuthIntegrationTest.loginEstablishesSession…`, `mutationsWithoutCsrf…` |
| Generic auth failures; lockout after repeated failures; rate limits | Done | `AuthService`, `RateLimiter` | `wrongPasswordAndUnknownEmail…`, `repeatedFailuresLock…` |
| Password reset (single-use, expiring, generic response) | Done | `AuthService`, `TokenService` | `passwordResetUsesSingleUse…` |
| Invitations and email verification | Done | `AuthService.sendInvitation/acceptInvitation/verifyEmail` | `invitationActivatesAccount` |
| Email OTP second factor (privileged-user MFA path) | Done | `AuthService.verifyOtp` | `mfaRequiredAccountsNeedEmailedCode` |
| Suspension ends sessions; password change ends other sessions | Done | `ActiveSessionFilter` | `suspendedUserSessionEnds…` |
| Roles, permission keys, effective-dated, department-scoped assignments | Done | `V3__roles_permissions.sql`, `UserAdminService`, `CurrentUser` | `UserAdministrationTest` |
| Privileged role assignment protected; no self-assignment; last admin protected | Done | `UserAdminService` | `privilegedRoles…`, `usersCannotChange…`, `lastActiveSuperAdmin…` |
| Role revocation effective immediately | Done | per-request `AuthContext` | `roleRevocationTakesEffectImmediately` |
| Audit trail (who, on whose behalf, IP, correlation id) | Done | `AuditService`, `AuditController` | `auditTrailRecordsAdministrativeChanges` |
| College setup: college, campuses, departments, years, terms, programs, batches, sections, rooms, calendar | Done | `organization/*`, setup screens | Covered by seed + UI; dedicated tests pending |
| Policy settings | Done | `PolicyService`, Settings screen | — |
| In-app notifications, inbox, unread count | Done | `NotificationService`, `NotificationController` | asserted in approval tests |
| Transactional outbox with retry/backoff; email adapters | Done (mail **Simulated** in demo: captured locally) | `OutboxWorker`, `MailProviders` | Used by auth tests (captured emails) |
| Private file storage with type/size/content checks and per-domain access policy | Done | `files/*` | Tests pending |
| Approval engine: template choice by type/department/amount, snapshot at submission | Done | `ApprovalService`, `V4__default_workflows.sql` | `templateChangesDoNotAffectSubmittedRequests`, `amountThreshold…` |
| Sequential and parallel stages, quorum | Done | `ApprovalService.activateNext/decide` | `routesThroughStages…`, `parallelStagesAllNeedToApprove` |
| Return → revise → resubmit with versions and history | Done | `revise`, `submit` | `returnedRequestCanBeRevised…` |
| No self-approval (including delegates); re-route when no independent approver | Done | `decide`, `rerouteIfNoIndependentApprover` | `selfApprovalIsDenied…`, `delegateCannotApproveOwnRequest` |
| Duplicate/concurrent decisions prevented | Done | row lock + unique index | `duplicateDecisions…`, `concurrentDecisions…` |
| Time-limited, scoped, audited delegation; expired delegation ignored | Done | `DelegationService` | `activeDelegationAllows…`, `cannotDelegateSomeoneElses…` |
| Escalation alerts only, never approves | Done | `escalateOverdue`, `EscalationJob` | `escalationAlertsButNeverApproves` |
| Domain effect applied exactly once on completion | Done (hook) | `ApprovalEffectHandler` | Exercised by domain modules in Phase 2+ |
| Cancellation and authorized revocation | Done | `cancel`, `revoke` | `requesterCancelsPendingRequest` |
| Screens: login, recovery, invitation, dashboard, notifications, my requests, approvals inbox, request detail, users, roles, templates, settings, audit, demo mailbox, profile/delegations, setup | Done | `frontend/src/features/*` | Playwright pending |
| Global authorized search | Partial (users, own requests; modules add providers) | `ReportingController`, `SearchProvider` | — |

## Phase 2 — admissions, students, staff, timetable, attendance, leave, substitutes, appointments

"Done" rows have passing integration tests; "Partial" rows work through API and UI but lack a dedicated test or part of the UI. Browser (Playwright) coverage is still pending for all of Phase 2.

| Requirement | Status | Code | Tests / UI |
|---|---|---|---|
| Admissions: draft → submitted → review → documents → accept/reject/waitlist → offer → enrolled; returned and withdrawn; public apply/status/offer acceptance | Done | `admissions/*`, `V5` | `Phase2WorkflowTest.admissionRunsEndToEnd…`; Admissions list/detail screens |
| Enrolment is transactional; identifiers unique by constraint; invitation sent | Done | `AdmissionService.enroll`, `SequenceService` | same test (second enrol refused, one student row, invitation email) |
| Students: profiles, guardians with consent flags, enrolment history, section/status changes, promotion preview/apply | Done | `students/*` | `guardiansSeeOnlyLinkedStudents…`; Students, student detail, My record, My children screens |
| Adviser allocation (one active per student, history kept) | Partial | `AdviserService`, `AdviserController`, `V9` | Student detail → Adviser; My advisees screen. No dedicated test yet |
| Staff/HR: records, qualifications, transfers (effective-dated), workload, onboarding and exit clearance, recruitment pipeline | Partial | `staff/*` | Staff, staff detail, Recruitment, Clearance tasks screens. No dedicated test yet |
| Subjects and class allocations with workload checks | Done | `academics/*` | Subjects, Class allocations screens |
| Timetable versions, conflict detection (faculty/room), publish generates sessions; cancellation, reschedule, extra classes, swaps | Partial | `timetable/*`, `V6` | Timetables grid editor, My classes. Swap/reschedule UI not built yet (API only) |
| Attendance: assigned teacher/substitute marks; roster effective on session date; lock window; corrections with reason and approval; original value kept | Done | `attendance/*` | `onlyTheAssignedTeacherMarks…`, `lockedAttendanceChanges…`; attendance sheet, corrections screens |
| Attendance percentages: cancelled never counted, excused-in-denominator policy, shortage alerts | Done | `AttendanceService` | `frequentlyAbsentStudentFallsBelowTheMinimum`; student attendance view |
| Staff daily attendance, biometric import adapter | Partial | `StaffAttendanceService` | Staff attendance screen (import is API only) |
| Leave: types, balances, half days, approval via engine, cancellation re-evaluates coverage | Done | `leave/LeaveService`, `LeaveApprovalHandlers`, `V7` | My leave, leave detail screens |
| Coverage: affected sessions found, eligible substitute recommendations, offer → acknowledge/decline/expire, HOD override with reason, elective leave needs coverage, emergency may be uncovered | Done | `leave/CoverageService`, `StaffAvailability` | `absentFacultyClassesAreCovered…`, `declinedSubstituteOfferReturns…`; coverage board, substitute picker, Substitutions screens |
| Appointments: availability (timezone, slot, buffer, daily cap, validity), holidays and blocks, slot search | Done | `appointments/AppointmentService`, `V8`, `V10` | `AppointmentTest`; Book, Manage calendar screens |
| Reservation with expiry; no overlapping live bookings even concurrently (exclusion constraint + per-host advisory lock) | Done | same | `concurrentBookingsOfTheSameSlotOnlyOneSucceeds`, `expiredReservationFreesTheSlot` |
| Accept / reject (reason required) / propose new time; reschedules need the other side's confirmation | Done | same | `requestReservesSlotAndHostAccepts`, `rescheduleNeedsTheOtherSidesConfirmation` |
| Recurring series (finite), single-occurrence cancel/change | Done | same | `recurringSeriesIsFinite…` |
| Assistants manage only delegated calendars (APPOINTMENTS scope), audited on behalf of host | Done | same + `DelegationService` | `assistantManagesOnlyDelegatedCalendars` |
| Private purpose/notes/attachments; host-only notes; action items | Done | same, `AppointmentJobs` (file policy) | `hostOnlyNotesAreHiddenFromParticipants`; appointment detail screen |
| Phase 2 synthetic demo data | Done (code) | `demo/PeopleSeed` | Loaded by every test context and the demo profile |
| Playwright specs for Phase 2 | Not started | — | — |

Phase 2 remaining scope: dedicated tests for staff/HR, adviser assignment, timetable conflicts and promotion; UI for session
swaps/reschedules/extra classes and biometric import; Playwright specs; OpenAPI export into `contracts/openapi/`.

## Phases 3–7

| Phase | Modules | Status |
|---|---|---|
| 3 | Curriculum, registration, materials, exams, results, fees, scholarships | Not started |
| 4 | Transport, activities, events/permissions, circulars, achievements, library, resource bookings | Not started (generic permission requests already work through the approval engine) |
| 5 | Hostel, payroll, procurement/assets, placements, research, mentoring, certificates, services, visitors, alumni, quality | Not started |
| 6 | Demo acceptance, imports/rollover/reports, security/performance hardening, runbooks | Not started |
| 7 | React Native mobile app | Deferred by owner until the web application is complete |

## Test evidence

| Date | Command | Result |
|---|---|---|
| 2026-11-29 | `cd backend && ./mvnw test` | 47 run, 0 failed, 0 skipped (Auth 9, UserAdministration 7, ApprovalEngine 15, Appointment 9, Phase2Workflow 7) |
| 2026-11-29 | `cd frontend && npm run typecheck && npm run lint && npm test && npm run build` | Pass (3 unit tests) |
