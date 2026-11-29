// Exports the OpenAPI contract from the running application into contracts/openapi/openapi.json.
//   node scripts/build/export-openapi.mjs                    start the packaged JAR (demo profile), export, stop it
//   node scripts/build/export-openapi.mjs --url http://host:8080   export from an already running instance
// The contract is generated from the code (springdoc); commit the result so API changes are reviewable.
import { spawn } from "node:child_process";
import { existsSync, mkdirSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..", "..");
const urlArg = process.argv.indexOf("--url");
const base = urlArg > 0 ? process.argv[urlArg + 1] : "http://localhost:8080";
const out = join(root, "contracts", "openapi", "openapi.json");

async function up() {
  try {
    return (await fetch(`${base}/management/health`)).ok;
  } catch {
    return false;
  }
}

let child = null;
if (!(await up())) {
  if (urlArg > 0) throw new Error(`No application at ${base}`);
  const jar = join(root, "backend", "target", "college-management.jar");
  if (!existsSync(jar)) throw new Error("Build the JAR first: node scripts/build/build.mjs --skip-tests");
  console.log("Starting the packaged JAR (demo profile)…");
  child = spawn("java", ["-jar", jar, "--spring.profiles.active=demo"], { stdio: "ignore" });
  const deadline = Date.now() + 180_000;
  while (!(await up())) {
    if (Date.now() > deadline) throw new Error("Application did not become healthy in time");
    await new Promise((r) => setTimeout(r, 2000));
  }
}

try {
  const res = await fetch(`${base}/api/v1/openapi`);
  if (!res.ok) throw new Error(`OpenAPI endpoint returned ${res.status}`);
  const spec = await res.json();
  // Server URLs depend on where it was exported from; keep the contract environment-neutral.
  spec.servers = [{ url: "/", description: "Same origin as the web application" }];
  mkdirSync(dirname(out), { recursive: true });
  writeFileSync(out, JSON.stringify(spec, null, 2) + "\n");
  const paths = Object.keys(spec.paths ?? {});
  console.log(`Wrote ${out.replace(root, ".")}: OpenAPI ${spec.openapi}, ${paths.length} paths`);
} finally {
  if (child) child.kill();
}
