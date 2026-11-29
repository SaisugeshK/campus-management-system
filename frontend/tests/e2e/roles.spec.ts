import { expect, test } from "@playwright/test";
import { login } from "./fixtures";

test.describe("role restrictions", () => {
  test("a student sees only their own areas @smoke", async ({ page }) => {
    await login(page, "aarav.kumar");
    const navArea = page.getByRole("navigation", { name: "Main navigation" });
    await expect(navArea.getByRole("link", { name: "My attendance" })).toBeAttached();
    await expect(navArea.getByRole("link", { name: "Admissions" })).toHaveCount(0);
    await expect(navArea.getByRole("link", { name: "Staff" , exact: true })).toHaveCount(0);
    // Hidden controls are also enforced by the server: visiting the URL directly shows an error, not data.
    await page.goto("/admissions");
    await expect(page.getByRole("alert")).toBeVisible();
    await expect(page.getByRole("table")).toHaveCount(0);
  });

  test("a guardian sees the linked child's attendance", async ({ page }) => {
    await login(page, "guardian");
    await page.goto("/me/children");
    await expect(page.getByRole("heading", { name: "Aarav Kumar" })).toBeVisible();
    await page.getByRole("tab", { name: "Attendance" }).click();
    await expect(page.getByRole("heading", { name: /Attendance/ })).toBeVisible();
  });

  test("a faculty member cannot open another student's full record outside their classes", async ({ page }) => {
    await login(page, "farah.khan"); // ECE faculty: does not teach the CSE demo sections
    await page.goto("/students");
    await expect(page.getByText("Aarav Kumar")).toHaveCount(0);
  });
});
