import { expect, test } from "@playwright/test";
import { email, login, logout, nav } from "./fixtures";

test.describe("authentication @smoke", () => {
  test("signs in, survives a deep-link refresh and signs out @smoke", async ({ page }) => {
    await login(page, "office");
    await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
    await nav(page, "My requests");
    await expect(page).toHaveURL(/\/requests$/);
    await page.reload(); // served by the JAR's SPA forwarding, not a dev server
    await expect(page.getByRole("heading", { name: "My requests" })).toBeVisible();
    await logout(page);
  });

  test("wrong password gets a generic error @smoke", async ({ page }) => {
    await page.goto("/login");
    // A dedicated account: repeated failures lock an account for 15 minutes, which must not affect other specs.
    await page.getByLabel("Email").fill(email("quality"));
    await page.getByLabel("Password").fill("definitely-wrong-1");
    await page.getByRole("button", { name: "Sign in" }).click();
    const alert = page.getByRole("alert");
    await expect(alert).toBeVisible();
    await expect(alert).not.toContainText(/not found|no such user|unknown email/i);
  });

  test("password recovery does not reveal whether an account exists", async ({ page }) => {
    for (const address of [email("principal"), "nobody.here@college.example"]) {
      await page.goto("/login");
      await page.getByRole("link", { name: "Forgot password?" }).click();
      await expect(page.getByRole("heading", { name: "Reset your password" })).toBeVisible();
      await page.getByLabel("Email").fill(address);
      await page.getByRole("button", { name: "Send reset link" }).click();
      // Either the generic confirmation, or (when several browsers run this from one address) the reset rate
      // limit. Neither says whether the account exists.
      const outcome = page.locator(".alert-success, [role=alert]").first();
      await expect(outcome).toBeVisible();
      await expect(outcome).not.toContainText(/not found|no account|does not exist|unknown/i);
    }
  });

  test("API and missing assets never return the app shell", async ({ request }) => {
    const api = await request.get("/api/v1/does-not-exist");
    expect(api.status()).toBeGreaterThanOrEqual(400);
    expect(api.headers()["content-type"]).not.toContain("text/html");
    const asset = await request.get("/assets/missing-file.js");
    expect(asset.status()).toBe(404);
    expect(asset.headers()["content-type"] ?? "").not.toContain("text/html");
  });
});
