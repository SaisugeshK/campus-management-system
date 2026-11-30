#!/usr/bin/env node
// Security scans for a release (PLAN.md section 11). Writes reports to release-evidence/<date>/security/ and a
// summary.md there. Checks that cannot run (tool missing, no network) are recorded as NOT RUN — never as passed.
//
//   node scripts/security/run-scans.mjs            run everything available
//   node scripts/security/run-scans.mjs --strict   exit 1 on high/critical findings or committed secrets
//
// Tools: npm audit (bundled with npm), the secret scan below (no install), CycloneDX Maven plugin for the SBOM
// (downloaded by Maven on first use), OWASP Dependency-Check CLI if installed (`dependency-check` on PATH; set
// NVD_API_KEY for a usable download speed). ZAP is run separately against a demo/staging URL — see docs/SECURITY_REVIEW.md.
import { execSync, spawnSync } from "node:child_process";
import { existsSync, mkdirSync, readFileSync, statSync, writeFileSync, copyFileSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..", "..");
const strict = process.argv.includes("--strict");
const isWindows = process.platform === "win32";
const day = new Date().toISOString().slice(0, 10);
const out = join(root, "release-evidence", day, "security");
mkdirSync(out, { recursive: true });
const results = [];
const record = (name, status, detail) => {
  results.push({ name, status, detail });
  console.log(`${status.padEnd(8)} ${name}: ${detail}`);
};

// ------------------------------------------------------------------ 1. npm audit (frontend, production deps)
{
  const r = spawnSync(isWindows ? "npm.cmd" : "npm", ["audit", "--omit=dev", "--json"], { cwd: join(root, "frontend"), encoding: "utf8", shell: isWindows });
  try {
    const report = JSON.parse(r.stdout);
    writeFileSync(join(out, "npm-audit.json"), JSON.stringify(report, null, 2));
    const v = report.metadata?.vulnerabilities ?? {};
    const bad = (v.high ?? 0) + (v.critical ?? 0);
    record("npm audit (frontend, production)", bad > 0 ? "FAIL" : "PASS",
      `critical ${v.critical ?? 0}, high ${v.high ?? 0}, moderate ${v.moderate ?? 0}, low ${v.low ?? 0}`);
  } catch {
    record("npm audit (frontend, production)", "NOT RUN", `could not read npm audit output (${(r.stderr || "").split("\n")[0] || "no output; offline?"})`);
  }
}

// ------------------------------------------------------------------ 2. secret scan (tracked files)
{
  const files = execSync("git ls-files", { cwd: root, encoding: "utf8" }).split("\n").filter(Boolean);
  const allowFile = join(root, "scripts", "security", "secret-allowlist.txt");
  const allow = existsSync(allowFile) ? readFileSync(allowFile, "utf8").split("\n").map((l) => l.trim()).filter((l) => l && !l.startsWith("#")) : [];
  const forbiddenNames = [/(^|\/)\.env(\..+)?$/, /\.(pem|p12|pfx|jks|keystore)$/i, /application-local\.ya?ml$/, /id_(rsa|ed25519)$/];
  const patterns = [
    ["private key", /-----BEGIN (RSA |EC |OPENSSH |DSA )?PRIVATE KEY-----/],
    ["AWS access key", /AKIA[0-9A-Z]{16}/],
    ["GitHub token", /gh[pousr]_[A-Za-z0-9]{36,}/],
    ["Slack token", /xox[baprs]-[A-Za-z0-9-]{10,}/],
    ["Google API key", /AIza[0-9A-Za-z_-]{35}/],
    ["Razorpay/Stripe live key", /(rzp_live_|sk_live_)[A-Za-z0-9]{10,}/],
    ["hard-coded password", /(password|passwd|secret|api[_-]?key)\s*[:=]\s*["'][^"'$\s{]{8,}["']/i],
    ["JDBC URL with password", /jdbc:postgresql:\/\/[^\s"']*password=[^\s"'&$]+/i],
  ];
  const findings = [];
  for (const f of files) {
    if (forbiddenNames.some((re) => re.test(f))) findings.push({ file: f, line: 0, rule: "file that should not be committed" });
    const full = join(root, f);
    if (!existsSync(full) || statSync(full).size > 1_000_000 || /\.(png|jpe?g|gif|ico|woff2?|ttf|pdf|jar|zip)$/i.test(f)) continue;
    const lines = readFileSync(full, "utf8").split("\n");
    lines.forEach((text, i) => {
      for (const [rule, re] of patterns) {
        if (re.test(text) && !allow.some((a) => `${f}:${text.trim()}`.includes(a))) findings.push({ file: f, line: i + 1, rule });
      }
    });
  }
  writeFileSync(join(out, "secret-scan.json"), JSON.stringify({ scannedFiles: files.length, findings }, null, 2));
  record("secret scan (tracked files)", findings.length ? "FAIL" : "PASS",
    findings.length ? findings.slice(0, 5).map((x) => `${x.file}:${x.line} ${x.rule}`).join("; ") : `${files.length} files, no findings`);
}

// ------------------------------------------------------------------ 3. SBOM (CycloneDX, backend)
{
  const mvnw = join(root, "backend", isWindows ? "mvnw.cmd" : "mvnw");
  const r = spawnSync(`"${mvnw}"`, ["-B", "-q", "org.cyclonedx:cyclonedx-maven-plugin:2.9.1:makeAggregateBom", "-DoutputFormat=json", "-DoutputName=sbom"],
    { cwd: join(root, "backend"), encoding: "utf8", shell: true });
  const sbom = join(root, "backend", "target", "sbom.json");
  if (r.status === 0 && existsSync(sbom)) {
    copyFileSync(sbom, join(out, "sbom-backend.json"));
    const n = JSON.parse(readFileSync(sbom, "utf8")).components?.length ?? 0;
    record("SBOM (CycloneDX, backend)", "PASS", `${n} components`);
  } else {
    record("SBOM (CycloneDX, backend)", "NOT RUN", ((r.stdout || "") + (r.stderr || "")).split("\n").find((l) => l.includes("ERROR")) ?? "plugin unavailable (offline?)");
  }
  // Frontend SBOM: npm's built-in generator.
  const f = spawnSync(isWindows ? "npm.cmd" : "npm", ["sbom", "--omit=dev", "--sbom-format=cyclonedx"], { cwd: join(root, "frontend"), encoding: "utf8", shell: isWindows });
  if (f.status === 0 && f.stdout.trim().startsWith("{")) {
    writeFileSync(join(out, "sbom-frontend.json"), f.stdout);
    record("SBOM (CycloneDX, frontend)", "PASS", `${JSON.parse(f.stdout).components?.length ?? 0} components`);
  } else {
    record("SBOM (CycloneDX, frontend)", "NOT RUN", (f.stderr || "npm sbom unavailable").split("\n")[0]);
  }
}

// ------------------------------------------------------------------ 4. OWASP Dependency-Check (optional)
{
  const which = spawnSync(isWindows ? "where" : "which", ["dependency-check"], { encoding: "utf8", shell: isWindows });
  if (which.status === 0) {
    const args = ["--project", "college-management", "--scan", join(root, "backend", "target"), "--format", "JSON", "--out", out, "--failOnCVSS", "11"];
    if (process.env.NVD_API_KEY) args.push("--nvdApiKey", process.env.NVD_API_KEY);
    const r = spawnSync("dependency-check", args, { encoding: "utf8", shell: isWindows });
    record("OWASP Dependency-Check (backend)", r.status === 0 ? "DONE" : "NOT RUN", r.status === 0 ? "see dependency-check-report.json" : (r.stderr || "").split("\n")[0]);
  } else {
    record("OWASP Dependency-Check (backend)", "NOT RUN", "dependency-check CLI not installed; see docs/SECURITY_REVIEW.md");
  }
}

record("ZAP baseline (demo/staging URL)", "NOT RUN", "run separately against an authorised environment; see docs/SECURITY_REVIEW.md");

const lines = [`# Security scan summary — ${day}`, "", `Commit: ${execSync("git rev-parse --short HEAD", { cwd: root, encoding: "utf8" }).trim()}`, "",
  "| Check | Result | Detail |", "|---|---|---|", ...results.map((r) => `| ${r.name} | ${r.status} | ${r.detail.replace(/\|/g, "\\|")} |`), "",
  "NOT RUN means the check did not happen; it is not a pass."];
writeFileSync(join(out, "summary.md"), lines.join("\n") + "\n");
console.log(`\nReports in ${out}`);
if (strict && results.some((r) => r.status === "FAIL")) process.exit(1);
