#!/usr/bin/env node
// Single-URL release build (PLAN.md section 9). Cross-platform: Windows, macOS, Linux.
//
//   node scripts/build/build.mjs            full build: npm ci, frontend checks + build, copy into JAR, package, verify
//   node scripts/build/build.mjs --skip-tests   package without backend tests (local iteration only)
//
// Node is used only as build tooling; the application backend is Java.
import { execSync } from "node:child_process";
import { cpSync, existsSync, mkdirSync, readdirSync, rmSync, statSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "..", "..");
const frontend = join(root, "frontend");
const backend = join(root, "backend");
const staticDir = join(backend, "src", "main", "resources", "static");
const skipTests = process.argv.includes("--skip-tests");
const isWindows = process.platform === "win32";

function run(cmd, cwd) {
  console.log(`\n> ${cmd}   (in ${cwd.replace(root, ".") || "."})`);
  execSync(cmd, { cwd, stdio: "inherit", env: process.env });
}

// 1-2. Locked install, checks and production build of the React app.
run("npm ci", frontend);
run("npm run lint", frontend);
run("npm test", frontend);
run("npm run build", frontend);

// 3. Clean only the generated static directory (never handwritten sources).
const dist = join(frontend, "dist");
if (!existsSync(join(dist, "index.html"))) throw new Error("frontend/dist/index.html missing after build");
rmSync(staticDir, { recursive: true, force: true });
mkdirSync(staticDir, { recursive: true });

// 4. Copy the build output into Spring Boot's static resources.
cpSync(dist, staticDir, { recursive: true });
console.log(`\nCopied ${countFiles(staticDir)} frontend files into ${staticDir.replace(root, ".")}`);

// 5. Package with the Maven wrapper (runs backend tests unless skipped).
const mvnw = `"${join(backend, isWindows ? "mvnw.cmd" : "mvnw")}"`;
run(`${mvnw} -B ${skipTests ? "-DskipTests " : ""}clean package`, backend);

// 6. Verify the JAR contains the shell and hashed assets.
const jar = join(backend, "target", "college-management.jar");
if (!existsSync(jar)) throw new Error("JAR not produced");
const listing = execSync(`jar tf "${jar}"`, { encoding: "utf8" });
const entries = listing.split(/\r?\n/);
if (!entries.includes("BOOT-INF/classes/static/index.html")) throw new Error("index.html missing from JAR");
const assets = entries.filter((e) => e.startsWith("BOOT-INF/classes/static/assets/") && /\.(js|css)$/.test(e));
if (assets.length === 0) throw new Error("No frontend assets found in JAR");
console.log(`\nJAR verified: ${jar.replace(root, ".")} (${(statSync(jar).size / 1048576).toFixed(1)} MB, ${assets.length} assets)`);
console.log("Run: java -jar backend/target/college-management.jar --spring.profiles.active=demo");

function countFiles(dir) {
  return readdirSync(dir, { withFileTypes: true }).reduce((n, e) => n + (e.isDirectory() ? countFiles(join(dir, e.name)) : 1), 0);
}
