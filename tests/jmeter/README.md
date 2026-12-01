# Load tests (JMeter)

Executable JMeter plans for PLAN.md section 10. The plans are generated from `generate-plans.mjs`, so edit that file
and regenerate (`node tests/jmeter/generate-plans.mjs`) rather than editing the `.jmx` files by hand. The JMeter GUI
is for looking at or authoring plans; load runs are always non-GUI.

## Plans

| Plan | What it does | Defaults (users / ramp-up) |
|---|---|---|
| `auth` | Sign in, profile, sign out, repeated | 20 / 30 s |
| `read-workload` | Dashboard, notifications, circulars, events, library search, my requests | 50 / 60 s |
| `attendance-submission` | Faculty open a recent class and submit attendance; locked or not-yet-open sheets (409/422) are expected | 10 / 20 s |
| `approval-decisions` | CSE faculty raise requests while the CSE head approves from the inbox; racing decisions (409) are expected | 10 + 2 / 20 s |
| `appointment-booking` | Students book free slots of the CSE head; two students taking one slot (409) is expected | 20 / 30 s |
| `results-spike` | Students open results and progress with a short ramp-up (publication day) | 50 / 5 s |
| `mixed-workload` | 70% reads, 10% results, 10% faculty requests, 10% student tickets — the acceptance run | 50 / 60 s |

All plans run for `duration` seconds (default 120), sign in once per virtual user with accounts from `data/*.csv`
(synthetic demo accounts only), send the CSRF token from the `XSRF-TOKEN` cookie, assert response codes, and wait
1–3 s between steps (`thinkMs`).

## Running

```bash
# 1. A dedicated environment with the demo data (never production; never live payment or email providers).
#    All virtual users share one client address, so raise the per-address sign-in limit there:
java -jar backend/target/college-management.jar --spring.profiles.active=demo --app.security.login-ip-limit=100000

# 2. JMeter 5.6+ (Java 17+): set JMETER_HOME or put jmeter on PATH. The password is injected, never stored.
PASSWORD='<demo password>' JMETER_HOME=/opt/apache-jmeter-5.6.3 \
  node tests/jmeter/run.mjs mixed-workload --users 50 --duration 300 --rampup 60
```

`run.mjs` writes the raw results, JMeter's HTML report and a `summary.md` to
`release-evidence/load/<plan>-<timestamp>/` (not committed) and checks the demo targets: under 1% unexpected errors,
p95 under 1 s for reads and under 2 s for writes. The equivalent plain JMeter command is:

```bash
jmeter -n -t tests/jmeter/plans/mixed-workload.jmx -JCookieManager.save.cookies=true -Jhost=localhost -Jport=8080 \
  -Jprotocol=http -Jusers=50 -Jduration=300 -Jrampup=60 -Jpassword='<demo password>' -JdataDir=tests/jmeter/data \
  -l results.jtl -e -o report
```

Properties: `protocol`, `host`, `port`, `users`, `rampup`, `duration`, `thinkMs`, `approvers` (approval plan),
`hostQuery` (appointment host name, default `Kavita`), `slotDays` (booking window, default 14), `dataDir`, `password`.
A booking run fills the host's calendar; later runs then find no free slot (no bookings are made) until the data is reset.

## Setup and clean-up

- The plans use the synthetic demo data (`demo` profile). Writes add requests, tickets, appointments and attendance
  to that database; reset it afterwards by dropping and recreating the demo database, or restore the backup taken
  before the run (`scripts/backup`, `scripts/restore`).
- Regenerate the account lists after changing the demo data (see the queries in the git history of `data/`).
- Results describe the machine, data volume and network they ran on. Production capacity needs a test on production-
  like hardware and data, with the owner's agreement on targets.

## Latest results

See `docs/IMPLEMENTATION_STATUS.md` (Test evidence) for the most recent runs and their environment.
