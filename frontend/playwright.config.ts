import { defineConfig, devices } from "@playwright/test";

// Browser tests run against the packaged single JAR (PLAN.md section 10), not the Vite dev server.
// Build it first:  node scripts/build/build.mjs --skip-tests
// The JAR starts with the demo profile against the local campus_dev database (synthetic data only).
// Set E2E_BASE_URL to test an already running instance instead.
const baseURL = process.env.E2E_BASE_URL ?? "http://localhost:8080";

export default defineConfig({
  testDir: "./tests/e2e",
  timeout: 60_000,
  expect: { timeout: 10_000 },
  fullyParallel: false, // specs share one demo database; keep runs deterministic
  workers: 1,
  retries: process.env.CI ? 1 : 0,
  reporter: [["list"], ["html", { open: "never", outputFolder: "playwright-report" }]],
  use: {
    baseURL,
    trace: "retain-on-failure",
    screenshot: "only-on-failure",
    video: "off",
  },
  projects: [
    { name: "chromium", use: { ...devices["Desktop Chrome"] } },
    // Smoke coverage on other engines and a phone viewport (install with: npm run e2e:install).
    { name: "firefox", use: { ...devices["Desktop Firefox"] }, grep: /@smoke/ },
    { name: "webkit", use: { ...devices["Desktop Safari"] }, grep: /@smoke/ },
    { name: "mobile", use: { ...devices["Pixel 7"] }, grep: /@smoke/ },
  ],
  webServer: process.env.E2E_BASE_URL ? undefined : {
    command: "java -jar ../backend/target/college-management.jar --spring.profiles.active=demo",
    url: `${baseURL}/management/health`,
    reuseExistingServer: true,
    timeout: 180_000,
    stdout: "ignore",
    stderr: "pipe",
  },
});
