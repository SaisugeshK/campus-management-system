#!/usr/bin/env node
// Restore (and restore rehearsal): loads a backup made by scripts/backup/backup.mjs into a database and a files
// directory, then verifies row counts, schema version and file checksums against the backup manifest.
//
//   node scripts/restore/restore.mjs --from ./backups/<dir> --db campus_restore_check [--storage ./restore-check/uploads]
//                                    [--host localhost] [--port 5432] [--user postgres] [--owner campus_app]
//
// Safety: the target database must be empty (create it first: createdb -O campus_app campus_restore_check). The
// script refuses to restore into a database that already has tables, so it cannot overwrite live data by mistake.
// The report goes to <backup>/restore-report-<db>.json; keep it as rehearsal evidence.
import { spawnSync } from "node:child_process";
import { cpSync, existsSync, readFileSync, writeFileSync } from "node:fs";
import { join, relative, resolve } from "node:path";
import { arg, counts, pgArgs, sha256, walk } from "../backup/backup.mjs";

const from = arg("from");
const db = arg("db");
if (!from || !db) {
  console.error("Usage: node scripts/restore/restore.mjs --from <backup dir> --db <empty target database> [--storage <dir>]");
  process.exit(2);
}
const dir = resolve(from);
const manifest = JSON.parse(readFileSync(join(dir, "manifest.json"), "utf8"));
const started = Date.now();

const tables = spawnSync("psql", [...pgArgs(db), "-tAc", "select count(*) from information_schema.tables where table_schema = 'public'"], { encoding: "utf8" });
if (tables.status !== 0) {
  console.error(`Cannot connect to ${db}: ${tables.stderr}`);
  process.exit(1);
}
if (Number(tables.stdout.trim()) > 0) {
  console.error(`Refusing to restore: ${db} already has tables. Restore into a new, empty database.`);
  process.exit(1);
}
if (await sha256(join(dir, "db.dump")) !== manifest.dumpSha256) {
  console.error("The dump file does not match its checksum; the backup is damaged.");
  process.exit(1);
}

console.log(`Restoring ${manifest.database} (${manifest.createdAt}) into ${db} …`);
const owner = arg("owner");
const restoreArgs = [...pgArgs(db), "--no-owner", "--exit-on-error", join(dir, "db.dump")];
if (owner) restoreArgs.splice(restoreArgs.length - 1, 0, "--role", owner);
const r = spawnSync("pg_restore", restoreArgs, { stdio: "inherit" });
if (r.status !== 0) {
  console.error("pg_restore failed");
  process.exit(1);
}

const storage = resolve(arg("storage", `./restore-check/${db}/uploads`));
if (existsSync(join(dir, "files"))) cpSync(join(dir, "files"), storage, { recursive: true });

const restoredCounts = counts(db);
const countMismatches = Object.entries(manifest.rowCounts).filter(([t, n]) => restoredCounts[t] !== n).map(([t, n]) => `${t}: backup ${n}, restored ${restoredCounts[t]}`);
const migration = spawnSync("psql", [...pgArgs(db), "-tAc", "select version from flyway_schema_history where success order by installed_rank desc limit 1"], { encoding: "utf8" }).stdout.trim();
const fileMismatches = [];
const restoredFiles = new Map();
for (const f of walk(storage)) restoredFiles.set(relative(storage, f).replace(/\\/g, "/"), f);
for (const [name, sum] of Object.entries(manifest.fileSha256)) {
  const f = restoredFiles.get(name);
  if (!f) fileMismatches.push(`${name}: missing`);
  else if (await sha256(f) !== sum) fileMismatches.push(`${name}: checksum differs`);
}

const report = {
  backup: dir, source: manifest.database, target: db, restoredAt: new Date().toISOString(), seconds: Math.round((Date.now() - started) / 1000),
  schemaVersion: { backup: manifest.migration, restored: migration }, rowCounts: restoredCounts, countMismatches,
  files: { expected: manifest.files, restored: restoredFiles.size, mismatches: fileMismatches },
  verdict: countMismatches.length === 0 && fileMismatches.length === 0 && migration === manifest.migration ? "PASS" : "FAIL",
};
writeFileSync(join(dir, `restore-report-${db}.json`), JSON.stringify(report, null, 2));
console.log(`${report.verdict}: ${Object.keys(restoredCounts).length} tables checked, ${report.files.restored}/${report.files.expected} files, schema ${migration}, ${report.seconds}s`);
if (report.verdict !== "PASS") {
  [...countMismatches, ...fileMismatches].forEach((m) => console.log(`  ${m}`));
  process.exit(1);
}
