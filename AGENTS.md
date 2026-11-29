# AGENTS.md — conventions for AI coding assistants

Read this before changing code. It applies to every assistant used on this repository (Claude Code, Cursor, others).
`PLAN.md` is the product specification; `docs/WORK_SPLIT.md` says who owns which module; this file says **how** code
is written here. Follow the existing patterns below rather than introducing new ones.

## Stack (pinned)

- Backend: Java 21, Spring Boot 4.1.1, Spring Security, Spring Data JPA, Flyway, PostgreSQL. Maven wrapper (`backend/mvnw`).
- Frontend: React 19, TypeScript, Vite, React Router 8, TanStack Query, lucide-react icons. No UI component library.
- Tests: JUnit integration tests against **local PostgreSQL** (`campus_test`), Vitest, Playwright against the packaged JAR.
- **No Docker.** The developer machines use a locally installed PostgreSQL (`campus_dev`, `campus_test`, role `campus_app`).
  Do not add Testcontainers or docker-compose.
- One deployable: the Spring Boot JAR serves the React build and `/api/v1`. Node is only build tooling.

## Commands

| Task | Command |
|---|---|
| Backend tests (all) | `cd backend && ./mvnw test` |
| Frontend checks | `cd frontend && npm run typecheck && npm run lint && npm test` |
| Single JAR | `node scripts/build/build.mjs` (add `--skip-tests` for quick local packaging) |
| Run demo | `java -jar backend/target/college-management.jar --spring.profiles.active=demo` → http://localhost:8080 |
| Browser tests | `cd frontend && npx playwright test` (starts the JAR) |
| Frontend dev server | `cd frontend && npx vite` (proxies `/api` to :8080) |
| OpenAPI export | `node scripts/build/export-openapi.mjs` |

Run the **full** backend suite and the frontend checks before opening a pull request.

## Backend structure

One package per domain under `backend/src/main/java/com/college/<module>/`:

| File | Role |
|---|---|
| `<Entity>.java` | JPA entity. Extend `shared.domain.BaseEntity` (UUID id, `version` for optimistic locking, timestamps) or `AppendOnlyEntity` for insert-only rows (history, events, decisions). |
| `<Entity>Repository.java` | Spring Data repository. Use `@Lock(PESSIMISTIC_WRITE)` `findForUpdate` for state transitions. |
| `<Module>Dtos.java` | All request/response **records** for the module, with Bean Validation annotations. Never return entities from controllers. |
| `<Module>Service.java` | `@Service @Transactional`. All business rules and **all permission checks** live here. |
| `<Module>Controller.java` | Thin `@RestController` under `/api/v1/...`; `@Valid` request bodies; explicit action endpoints (`POST /x/{id}/submit`, `/approve`, `/cancel`) instead of free status edits. |

Shared building blocks — use them, do not re-implement:

- `CurrentUser` — `get()` returns `AuthContext`; `require("perm.key")`, `requireInDepartment(...)`. `AuthContext.has`,
  `hasInDepartment`, `hasCollegeWide`, `departmentScope` for department-scoped data. **Default deny**; check ownership,
  department, assignment or guardian link on every endpoint, not just the role.
- `ApiException` — `notFound`, `forbidden`, `badRequest(code, msg)`, `conflict(code, msg)` (409), `rule(code, msg)`
  (422 business rule). Return 404 instead of 403 when the caller must not learn that a record exists.
- `AuditService.record(action, entityType, id, summary[, details, onBehalfOf])` for every state change.
- `NotificationService.notify / notifyAll / notifyRole` for in-app notifications; email goes through the outbox, never
  inline inside a transaction.
- `ApprovalService` + `ApprovalEffectHandler` bean (`requestType()`, `onApproved`, …) for anything that needs approval.
  Effects run exactly once. Never auto-approve; no self-approval.
- `FileAccessPolicy` to let a module attach files and decide who reads them (`entityType()`, `canAttach`, `canRead`).
- `DashboardContributor` (tiles/panels), `SearchProvider` (global search), `MeContributor` (profile links).
- `PolicyService.getInt/getBool/getDecimal("key", default)` for institutional settings stored in `policy_settings`.
- `Lookups` for batched id → name maps when building DTOs (avoid N+1 queries). `SequenceService` for human-readable
  numbers (receipt no, roll no) — never compute them with `max()+1`.

Rules:

- Money: `BigDecimal` + currency code; immutable ledger entries; corrections are reversal entries.
- Times: store `Instant` (UTC); dates as `LocalDate`; institution zone from `AppProperties.zone()`.
- Concurrency: unique constraints, exclusion constraints (see `V8__appointments.sql`), row locks and optimistic
  `version`. A rule that must hold under concurrent requests needs a database constraint or a lock, not only a check.
- Scheduled jobs: `@Scheduled` in a `<Module>Jobs` component; catch and log failures.

## Database migrations (Flyway)

- New file per change: `backend/src/main/resources/db/migration/V<n>__<what>.sql`. **Never edit a merged migration.**
- Two developers work in parallel: before opening a PR, rebase on `develop` and **rename your migration to the next
  free number**.
- New permissions: insert into `permissions` and `role_permissions` in your module's migration (do not edit `V3`).
- Use UUID primary keys, `created_at/updated_at timestamptz`, `version bigint` where edited concurrently, FKs and
  indexes, `CHECK` constraints for states and amounts.

## Demo data

Synthetic only. Add a `DemoSeedStep` component per module in `com.college.demo` with a unique `name()` and `order()`
(Track A: 30–49, Track B: 50–69). Seeds may call services as the demo admin (see `PeopleSeed`). Never seed in production.

## Backend tests

- Extend `com.college.support.IntegrationTestBase` (real PostgreSQL, schema rebuilt per run, demo seed loaded).
- Helpers: `user("hod.cse")`, `newUser("FACULTY", "CSE")`, `getAs/postAs/putAs/deleteAs(user, url, body, vars)`, `body(result)`.
- All test classes share one database: create your own users/records; **never** modify shared demo accounts or make
  repeated failed logins against them (that locks the account for 15 minutes).
- Test the negative paths: wrong role, wrong department, not the owner, duplicate action, concurrent conflict.

## Frontend structure

- `frontend/src/features/<area>/<Area>Pages.tsx` — screens. `frontend/src/app/routes.tsx` — routes.
  `frontend/src/app/nav.ts` — sidebar items with a lucide icon and `perm`/`link` visibility rules.
- Data: `get/post/put/del` from `api/client.ts` with TanStack Query (`useQuery`, `queryClient.invalidateQueries`).
- Reuse components: `CrudPage` (list + filters + create/edit), `FormDialog` + `FieldDef`, `DataTable`, `Card`,
  `PageHeader`, `StatusBadge`, `ConfirmButton` (destructive actions, optional reason), `Tabs`, `Details`, `Attachments`.
- Permissions: `useAuth().can("perm.key")` only hides controls; the server must still enforce them.
- Styling: tokens in `styles/tokens.css` (light and dark), shell/dashboard in `styles/shell.css`. Use the CSS variables;
  no hard-coded colours. Fonts and icons are bundled (strict CSP: no external fonts, scripts or images).
- Accessibility: every input has a label; buttons have accessible names; keep `aria-label="Main navigation"` on the
  sidebar `<nav>` and the "Sign out" / "Open menu" button names — Playwright tests rely on them.

## Git

- Branch from `develop`: `feature/<module>`. Pull requests go into `develop`; `develop` → `main` at phase milestones.
- Commit messages: imperative summary line, body explaining why. Do not commit `.env`, credentials, `target/`, `dist/`,
  `node_modules/`, Playwright reports.
- Update `docs/IMPLEMENTATION_STATUS.md` (your module's rows, with the tests that prove it) in the same PR.
