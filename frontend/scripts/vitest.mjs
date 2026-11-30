// Runs Vitest from the canonical spelling of the working directory.
// On Windows a shell can start in "d:\..." while Vite resolves files to "D:\...". Vite then loads Vitest's runner
// twice and every test file fails with "Cannot read properties of undefined (reading 'config')".
import { realpathSync } from "node:fs";
import { join } from "node:path";
import { spawnSync } from "node:child_process";

const cwd = realpathSync.native(process.cwd());
const cli = join(cwd, "node_modules", "vitest", "vitest.mjs");
const result = spawnSync(process.execPath, [cli, ...process.argv.slice(2)], { cwd, stdio: "inherit" });
process.exit(result.status ?? 1);
