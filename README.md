# College Management Application

A modular-monolith college management system: Java Spring Boot REST API and a React (TypeScript, Vite) web app,
served together from one executable JAR at one URL. PostgreSQL is the system of record. See [PLAN.md](PLAN.md) for
the approved scope and [docs/IMPLEMENTATION_STATUS.md](docs/IMPLEMENTATION_STATUS.md) for what is built so far.

## Pinned stack

| Layer | Version |
|---|---|
| Java | 21 (Temurin) — the JAR requires Java 21+ |
| Spring Boot | 4.1.1 (Spring Framework 7.0.9, Spring Security 7.1.1, Hibernate 7.4.5) |
| Flyway | 12.4.0 |
| PostgreSQL | 18 (server); JDBC driver 42.7.13 |
| Jackson | 3.1.5 |
| springdoc-openapi | 3.1.1 |
| Node.js (tooling only) | 24.x, npm 11 |
| React / React Router | 19.3.1 / 8.4.0 |
| TanStack Query | 5.104.3 |
| Vite / TypeScript | 8.3.4 / 6.0.3 (typescript-eslint does not yet support TS 7) |
| Playwright | 1.64.1 |

## Local setup

1. **PostgreSQL** — create the application role and databases (run once as a PostgreSQL superuser):

   ```sql
   CREATE ROLE campus_app LOGIN PASSWORD 'campus_app_dev';
   CREATE DATABASE campus_dev OWNER campus_app ENCODING 'UTF8';
   CREATE DATABASE campus_test OWNER campus_app ENCODING 'UTF8';
   ```

   `campus_app_dev` is a development-only password. Production refuses to start with it.
   Override the connection with `DB_URL`, `DB_USERNAME` and `DB_PASSWORD` (tests: `TEST_DB_URL`, `TEST_DB_USERNAME`, `TEST_DB_PASSWORD`).

2. **Backend (development)** — from `backend/`:

   ```sh
   ./mvnw spring-boot:run          # Windows: mvnw.cmd spring-boot:run
   ```

   The default `demo` profile applies Flyway migrations and loads synthetic demo data on first start.

3. **Frontend (development)** — from `frontend/`:

   ```sh
   npm ci
   npm run dev                     # http://localhost:5173, proxies /api to :8080
   ```

## Demo accounts

All demo users have `@college.example` addresses and the password `Demo@12345` (`APP_DEMO_PASSWORD`). Demo data
is synthetic and is never loaded in production.

| Login | Role |
|---|---|
| `admin` | Super Admin |
| `principal` | College Admin / Principal |
| `hod.cse`, `hod.ece`, `hod.mech`, `hod.mba` | HOD (and faculty) of their department |
| `anita.rao`, `vikram.singh`, `meera.nair`, `arjun.das` (CSE), `farah.khan`, `rahul.verma`, `deepa.kulkarni` (ECE), `joseph.mathew`, `sneha.reddy` (MECH), `nikhil.joshi` (MBA) | Faculty |
| `hr`, `office`, `accounts`, `exams`, `transport`, `driver1`, `driver2`, `library`, `warden`, `placement`, `resources`, `quality`, `publisher`, `assistant` | One operational role each |
| `aarav.kumar`, `diya.sharma`, … (16 students, CSE first year, sections A and B) | Student |
| `guardian` | Guardian linked to `aarav.kumar` |

Phase 2 demo data: staff records for every faculty member and office user; CSE first-year subjects, class allocations and
published timetables for sections A and B; two weeks of attendance history (yesterday's classes are left open so faculty
see attendance to take; `ishaan.patel` and `bhavya.das` are below the attendance minimum); `meera.nair` and `arjun.das`
advise sections A and B; the principal and `hod.cse` publish afternoon office hours, and `assistant` manages the
principal's calendar; four admission applications in different states.

Phase 3 demo data: an approved CSE curriculum (with an open-elective group) mapped to first year and a draft revision;
lesson plans, notes and an assignment in Programming in C (`anita.rao`); a published "Internal Assessment 1" (students
with low attendance are recorded as not eligible) and a scheduled "End Semester Examination" (`exams`); a first-year
fee plan with dues, office payments and some overdue fees (`accounts`); an open merit scholarship with one application
(`diya.sharma`); and an open registration window. Online payments use a labelled sandbox gateway.

Phase 4 demo data: a published CSE circular students must acknowledge (`anita.rao`), public college news
(`principal`), a circular waiting for `hod.cse` review (`meera.nair`), a verified and published certification
(`anita.rao`) and an FDP waiting for verification (`vikram.singh`), and an approved industrial visit (`arjun.das`, with
three students on it) and tech fest (`meera.nair`) on the events calendar.

Phase 5 demo data: a counsellor account (`counsellor`); mentoring meetings with open follow-ups for advisees; an
issued bonafide certificate (`aarav.kumar`) and one waiting for `office`; an active research project with a
publication (`anita.rao`) and one needing ethics clearance (`vikram.singh`); a company with an open internship drive
(`tanvi.joshi` has applied) and a draft placement drive (`placement`); an open mid-semester course-feedback survey and
accreditation evidence (`quality`). Certificates can be checked without signing in at `/verify/<code>`.

Phase 4 (operations) demo data: a main auditorium (needs approval — `meera.nair` has a pending request for
`resources`), a CSE seminar hall and a projector; a small library catalogue where `tanvi.joshi` has the only copy of
*Effective Java* and `aarav.kumar` is waiting for it (`library`); bus route R1 with `driver1`, riders `tanvi.joshi` and
`aarav.kumar` and the route fee in their fees (`transport`); a Robotics club and an upcoming line-follower contest.

Phase 5 (operations) demo data: Ganga Hostel with `ishaan.patel` in room G-101 (`warden`); salary structures for the
faculty so `hr` can prepare a pay run; vendors and a lab-upgrade purchase request from `arjun.das` waiting for approval
(`resources` orders, `accounts` pays); a help-desk ticket from `tanvi.joshi` and a found bottle (`office`); an expected
guest lecturer for `meera.nair`; and alumna Kavya Menon (listed, offering mentoring) with an alumni meet (`placement`).

Captured emails (invitations, password resets, notifications) are visible to the admin under **Administration → Demo mailbox**.

## Build the single JAR

```sh
node scripts/build/build.mjs            # npm ci, lint, unit tests, vite build, copy into static/, mvnw package (with tests), verify JAR
node scripts/build/build.mjs --skip-tests
java -jar backend/target/college-management.jar --spring.profiles.active=demo
```

`backend/src/main/resources/static/` is generated by the build and is not committed.
Manual equivalent: `cd frontend && npm ci && npm run build`, delete `backend/src/main/resources/static`, copy
`frontend/dist/*` into it, then `cd backend && ./mvnw clean package`.

Paths at the single URL: `/` and every client route serve the React app; `/api/v1/**` is the JSON API;
`/api/v1/docs` is the OpenAPI UI (disabled in production); `/management/health` is the health probe.

## Tests

| Suite | Command |
|---|---|
| Backend unit + integration (real PostgreSQL `campus_test`; schema rebuilt per run) | `cd backend && ./mvnw test` |
| Frontend unit | `cd frontend && npm test` |
| Browser (Playwright, against the packaged JAR) | `node scripts/build/build.mjs --skip-tests`, then `cd frontend && npx playwright test` (first time: `npm run e2e:install`). Uses the demo profile and `campus_dev`; `E2E_BASE_URL` targets a running instance |
| OpenAPI contract export | `node scripts/build/export-openapi.mjs` → `contracts/openapi/openapi.json` |
| Frontend lint / typecheck | `npm run lint`, `npm run typecheck` |

Integration tests use the local PostgreSQL test database instead of Testcontainers, because Docker is not used on
the development machine. Set `TEST_DB_URL` to point them at another disposable database (for example in CI).
