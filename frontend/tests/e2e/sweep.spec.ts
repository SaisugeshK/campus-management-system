import { test, type Page } from "@playwright/test";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { login } from "./fixtures";

// Page sweep (opt-in: E2E_SWEEP=1). Signs in as one account per role, opens every page route plus the first detail
// page reachable from each list, and records failed API calls, uncaught script errors and error banners.
// Read-only: it only navigates. Findings go to test-results/sweep/<account>.json; the test fails on real defects:
//   - any 5xx response or uncaught script error, on any page;
//   - any 4xx response or error banner on a page that is in the account's own menu (or a detail page reached from it).
// A 403 on a page outside the account's menu is the expected server-side refusal and is only recorded.

const here = dirname(fileURLToPath(import.meta.url));
const routesSrc = readFileSync(join(here, "..", "..", "src", "app", "routes.tsx"), "utf8");
const staticRoutes = ["/", ...[...routesSrc.matchAll(/path: "([^"]+)"/g)].map((m) => "/" + m[1]).filter((p) => !p.includes(":"))];
const detailPatterns = [...routesSrc.matchAll(/path: "([^"]+:[^"]+)"/g)].map((m) => m[1]);
const UUID = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
const detailRegexes = detailPatterns.map((p) => ({ pattern: p, re: new RegExp("^/" + p.replace(/:[a-zA-Z]+/g, `(${UUID}|[A-Za-z0-9-]{6,})`) + "$") }));

const accounts = [
  "admin", "principal", "hod.cse", "anita.rao", "arjun.das", "farah.khan", "aarav.kumar", "tanvi.joshi", "guardian",
  "accounts", "assistant", "publisher", "counsellor", "driver1", "exams", "warden", "hr", "library", "office",
  "placement", "quality", "resources", "transport",
];

interface Visit { url: string; inMenu: boolean; api: { status: number; method: string; url: string }[]; scriptErrors: string[]; banners: string[] }

async function settle(page: Page, inflight: { n: number }) {
  // Wait until no API request has been in flight for 400 ms (pages with polling still settle between polls).
  const deadline = Date.now() + 15_000;
  let quietSince = Date.now();
  while (Date.now() < deadline) {
    await page.waitForTimeout(100);
    if (inflight.n > 0) quietSince = Date.now();
    else if (Date.now() - quietSince >= 400) break;
  }
}

test.describe("page sweep", () => {
  test.skip(!process.env.E2E_SWEEP, "set E2E_SWEEP=1 to run the page sweep");
  test.describe.configure({ mode: "parallel" });

  for (const account of accounts) {
    test(`every page as ${account}`, async ({ page }) => {
      test.setTimeout(20 * 60_000);
      await login(page, account);
      const menu = new Set(
        (await page.getByRole("navigation", { name: "Main navigation" }).getByRole("link").evaluateAll((as) => as.map((a) => new URL((a as HTMLAnchorElement).href).pathname))),
      );

      const inflight = { n: 0 };
      let current: Visit | null = null;
      page.on("request", (r) => { if (r.url().includes("/api/")) inflight.n++; });
      page.on("requestfinished", (r) => { if (r.url().includes("/api/")) inflight.n = Math.max(0, inflight.n - 1); });
      page.on("requestfailed", (r) => { if (r.url().includes("/api/")) inflight.n = Math.max(0, inflight.n - 1); });
      page.on("response", (r) => {
        if (current && r.url().includes("/api/") && r.status() >= 400) current.api.push({ status: r.status(), method: r.request().method(), url: new URL(r.url()).pathname + new URL(r.url()).search });
      });
      page.on("pageerror", (e) => current?.scriptErrors.push(e.message));

      const visits: Visit[] = [];
      const seenPatterns = new Set<string>();
      const queue: { url: string; inMenu: boolean }[] = staticRoutes.map((u) => ({ url: u, inMenu: u === "/" || menu.has(u) }));
      while (queue.length) {
        const next = queue.shift()!;
        current = { url: next.url, inMenu: next.inMenu, api: [], scriptErrors: [], banners: [] };
        visits.push(current);
        await page.goto(next.url);
        await settle(page, inflight);
        current.banners = (await page.locator('[role="alert"]').allInnerTexts()).map((t) => t.trim()).filter(Boolean);
        // Discover detail pages linked from this page (first link per route pattern).
        const hrefs = await page.locator("main a[href]").evaluateAll((as) => as.map((a) => new URL((a as HTMLAnchorElement).href).pathname));
        for (const h of hrefs) {
          const hit = detailRegexes.find((d) => d.re.test(h));
          if (hit && !seenPatterns.has(hit.pattern)) {
            seenPatterns.add(hit.pattern);
            queue.push({ url: h, inMenu: next.inMenu });
          }
        }
      }
      current = null;

      const defects = visits.flatMap((v) => [
        ...v.api.filter((a) => a.status >= 500).map((a) => `${v.url}: ${a.status} ${a.method} ${a.url}`),
        ...v.scriptErrors.map((e) => `${v.url}: script error ${e}`),
        ...(v.inMenu ? v.api.filter((a) => a.status < 500 && a.status !== 401).map((a) => `${v.url} (in menu): ${a.status} ${a.method} ${a.url}`) : []),
        ...(v.inMenu ? v.banners.map((b) => `${v.url} (in menu): banner "${b.slice(0, 160)}"`) : []),
      ]);
      const out = join(here, "..", "..", "test-results", "sweep");
      mkdirSync(out, { recursive: true });
      writeFileSync(join(out, `${account}.json`), JSON.stringify({ account, menu: [...menu], pages: visits.length, defects, visits }, null, 2));
      if (defects.length) throw new Error(`${defects.length} defect(s) as ${account}:\n` + defects.join("\n"));
    });
  }
});
