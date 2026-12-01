#!/usr/bin/env node
// Runs one JMeter plan non-GUI and checks the result against the demo targets (PLAN.md section 10):
// under 1% unexpected errors, p95 of reads under 1 s and of writes under 2 s.
//
//   PASSWORD=... node tests/jmeter/run.mjs mixed-workload [--users 50] [--duration 300] [--rampup 60] [--base http://localhost:8080]
//
// JMeter: set JMETER_HOME (folder with bin/jmeter) or put jmeter on PATH. Run only against a dedicated, authorised
// environment with synthetic data — never production, never live payment or email providers. Raise
// app.security.login-ip-limit there, because all virtual users share one client address.
import { spawnSync } from "node:child_process";
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const plan = process.argv[2];
if (!plan || !existsSync(join(here, "plans", `${plan}.jmx`))) {
  console.error("Usage: node tests/jmeter/run.mjs <plan> [--users N] [--duration S] [--rampup S] [--base URL]\nPlans: auth, read-workload, attendance-submission, approval-decisions, appointment-booking, results-spike, mixed-workload");
  process.exit(2);
}
const arg = (n, d) => { const i = process.argv.indexOf(`--${n}`); return i > 0 ? process.argv[i + 1] : d; };
const password = process.env.PASSWORD ?? process.env.JMETER_PASSWORD;
if (!password) {
  console.error("Set PASSWORD (the synthetic demo accounts' password) in the environment; it is never stored in the plans.");
  process.exit(2);
}
const base = new URL(arg("base", "http://localhost:8080"));
const isWindows = process.platform === "win32";
const jmeter = process.env.JMETER_HOME ? join(process.env.JMETER_HOME, "bin", isWindows ? "jmeter.bat" : "jmeter") : (isWindows ? "jmeter.bat" : "jmeter");
const stamp = new Date().toISOString().replace(/[:.]/g, "-").slice(0, 19);
const out = join(here, "..", "..", "release-evidence", "load", `${plan}-${stamp}`);
mkdirSync(out, { recursive: true });

const args = ["-n", "-t", join(here, "plans", `${plan}.jmx`), "-l", join(out, "results.jtl"), "-e", "-o", join(out, "report"), "-j", join(out, "jmeter.log"),
  "-JCookieManager.save.cookies=true", `-Jprotocol=${base.protocol.replace(":", "")}`, `-Jhost=${base.hostname}`, `-Jport=${base.port || (base.protocol === "https:" ? 443 : 80)}`,
  `-JdataDir=${join(here, "data")}`, `-Jpassword=${password}`];
for (const k of ["users", "duration", "rampup", "approvers", "thinkMs"]) if (arg(k)) args.push(`-J${k}=${arg(k)}`);
console.log(`Running ${plan} against ${base.origin} …`);
const r = spawnSync(`"${jmeter}"`, args.map((a) => (a.includes(" ") ? `"${a}"` : a)), { stdio: "inherit", shell: true });
if (r.status !== 0) {
  console.error("JMeter failed to run; see jmeter.log");
  process.exit(1);
}

// statistics.json from the HTML report: per-sampler counts, error %, percentiles (ms).
const stats = JSON.parse(readFileSync(join(out, "report", "statistics.json"), "utf8"));
const rows = Object.values(stats).filter((s) => s.transaction !== "Total");
const total = stats.Total;
const isWrite = (name) => /^(0?1 )?(Sign in|Submit|Raise|Approve|Book)/.test(name);
const lines = [];
let pass = total.errorPct < 1;
lines.push(`# Load test: ${plan}`, "", `Target: ${base.origin} · users ${arg("users", "plan default")} · duration ${arg("duration", "120")} s · ${new Date().toISOString()}`, "",
  `Samples ${total.sampleCount}, errors ${total.errorPct.toFixed(2)}% (target < 1%), throughput ${total.throughput.toFixed(1)}/s`, "",
  "| Request | Samples | Errors % | Median ms | p95 ms | Target p95 | Result |", "|---|---|---|---|---|---|---|");
for (const s of rows.sort((a, b) => a.transaction.localeCompare(b.transaction))) {
  const target = isWrite(s.transaction) ? 2000 : 1000;
  const ok = s.pct2ResTime <= target && s.errorPct < 1;
  if (!ok) pass = false;
  lines.push(`| ${s.transaction} | ${s.sampleCount} | ${s.errorPct.toFixed(2)} | ${Math.round(s.medianResTime)} | ${Math.round(s.pct2ResTime)} | ${target} | ${ok ? "PASS" : "FAIL"} |`);
}
lines.push("", `Overall: ${pass ? "PASS" : "FAIL"}. Report: report/index.html. Results are valid only for the machine and data they ran on.`);
writeFileSync(join(out, "summary.md"), lines.join("\n") + "\n");
console.log(lines.join("\n"));
process.exit(pass ? 0 : 1);
