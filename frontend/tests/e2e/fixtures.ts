import { expect, type APIRequestContext, type BrowserContext, type Page } from "@playwright/test";

/** Synthetic demo accounts (see README). Password is injected, not hard-coded per account. */
export const PASSWORD = process.env.E2E_PASSWORD ?? "Demo@12345";
export const email = (local: string) => `${local}@college.example`;

export async function login(page: Page, local: string) {
  await page.goto("/login");
  await page.getByLabel("Email").fill(email(local));
  await page.getByLabel("Password").fill(PASSWORD);
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page.getByRole("button", { name: "Sign out" })).toBeVisible();
}

export async function logout(page: Page) {
  await page.getByRole("button", { name: "Sign out" }).click();
  await expect(page).toHaveURL(/\/login/);
}

/** Opens a sidebar entry; on narrow viewports the menu is collapsed first. */
export async function nav(page: Page, label: string) {
  const link = page.getByRole("navigation", { name: "Main navigation" }).getByRole("link", { name: label, exact: true });
  await expect(link).toBeAttached();
  // On narrow screens the sidebar is slid off-screen (CSS transform), which still counts as "visible".
  const box = await link.boundingBox();
  if (!box || box.x + box.width <= 0) {
    await page.getByRole("button", { name: "Open menu" }).click();
    await expect.poll(async () => ((await link.boundingBox())?.x ?? -1) >= 0).toBe(true);
  }
  await link.click();
}

/**
 * API calls in the browser's session (cookies are shared with the page). Used only to arrange preconditions quickly;
 * the behaviour under test is always driven through the UI.
 */
export async function apiAs(context: BrowserContext, request: APIRequestContext) {
  await request.get("/api/v1/auth/csrf");
  const token = (await context.cookies()).find((c) => c.name === "XSRF-TOKEN")?.value ?? "";
  const headers = { "X-XSRF-TOKEN": token, "Content-Type": "application/json" };
  return {
    get: async (path: string) => (await request.get(path)).json(),
    post: async (path: string, data?: unknown) => {
      const r = await request.post(path, { headers, data: data === undefined ? undefined : JSON.stringify(data) });
      if (!r.ok()) throw new Error(`${path} → ${r.status()} ${await r.text()}`);
      return r.status() === 204 ? null : r.json();
    },
  };
}

export const unique = () => Math.random().toString(36).slice(2, 8);
