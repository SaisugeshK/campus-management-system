#!/usr/bin/env node
// Backup: a PostgreSQL custom-format dump plus a copy of the uploaded-files directory, with a manifest (row counts
// of key tables, file checksums) that the restore script verifies against.
//
//   node scripts/backup/backup.mjs [--db campus_dev] [--host localhost] [--port 5432] [--user campus_app]
//                                  [--storage ./data/uploads] [--out ./backups]
//
// The password comes from PGPASSWORD (or a pgpass file), never from arguments. Run it before every migration
// or release, and copy the output directory off the server.
import { spawnSync } from "node:child_process";
import { cpSync, createReadStream, existsSync, mkdirSync, readdirSync, statSync, writeFileSync } from "node:fs";
import { createHash } from "node:crypto";
import { join, relative, resolve } from "node:path";

export const KEY_TABLES = ["users", "students", "staff", "approval_requests", "attendance_records", "exam_results", "fee_obligations",
  "payments", "ledger_entries", "stored_files", "audit_events", "flyway_schema_history"];

export function arg(name, fallback) {
  const i = process.argv.indexOf(`--${name}`);
  return i > 0 && process.argv[i + 1] ? process.argv[i + 1] : fallback;
}

export function pgArgs(db) {
  return ["-h", arg("host", process.env.PGHOST ?? "localhost"), "-p", arg("port", process.env.PGPORT ?? "5432"), "-U", arg("user", process.env.PGUSER ?? "campus_app"), "-d", db];
}

export function counts(db) {
  const result = {};
  for (const t of KEY_TABLES) {
    const r = spawnSync("psql", [...pgArgs(db), "-tAc", `select count(*) from ${t}`], { encoding: "utf8" });
    result[t] = r.status === 0 ? Number(r.stdout.trim()) : null;
  }
  return result;
}

export async function sha256(file) {
  return new Promise((ok, fail) => {
    const h = createHash("sha256");
    createReadStream(file).on("data", (d) => h.update(d)).on("end", () => ok(h.digest("hex"))).on("error", fail);
  });
}

export function walk(dir) {
  if (!existsSync(dir)) return [];
  return readdirSync(dir, { withFileTypes: true }).flatMap((e) => e.isDirectory() ? walk(join(dir, e.name)) : [join(dir, e.name)]);
}

async function main() {
  const db = arg("db", "campus_dev");
  const storage = resolve(arg("storage", process.env.APP_STORAGE_ROOT ?? "./data/uploads"));
  const stamp = new Date().toISOString().replace(/[:.]/g, "-").slice(0, 19);
  const out = resolve(arg("out", "./backups"), `${db}-${stamp}`);
  mkdirSync(out, { recursive: true });

  console.log(`Dumping ${db} …`);
  const dump = join(out, "db.dump");
  const r = spawnSync("pg_dump", [...pgArgs(db), "-Fc", "--no-owner", "-f", dump], { stdio: "inherit" });
  if (r.status !== 0) {
    console.error("pg_dump failed");
    process.exit(1);
  }
  console.log(`Copying files from ${storage} …`);
  const filesOut = join(out, "files");
  const files = walk(storage);
  if (files.length) cpSync(storage, filesOut, { recursive: true });
  const fileSums = {};
  for (const f of files) fileSums[relative(storage, f).replace(/\\/g, "/")] = await sha256(f);

  const manifest = {
    database: db, createdAt: new Date().toISOString(), dumpBytes: statSync(dump).size, dumpSha256: await sha256(dump),
    rowCounts: counts(db), files: Object.keys(fileSums).length, fileSha256: fileSums,
    migration: spawnSync("psql", [...pgArgs(db), "-tAc", "select version from flyway_schema_history where success order by installed_rank desc limit 1"], { encoding: "utf8" }).stdout.trim(),
  };
  writeFileSync(join(out, "manifest.json"), JSON.stringify(manifest, null, 2));
  console.log(`Backup written to ${out} (schema version ${manifest.migration}, ${manifest.files} files, ${(manifest.dumpBytes / 1e6).toFixed(1)} MB dump)`);
}

if (import.meta.url === `file://${process.argv[1].replace(/\\/g, "/")}` || process.argv[1].endsWith("backup.mjs")) {
  main().catch((e) => {
    console.error(e);
    process.exit(1);
  });
}
