import { expect, test } from "@playwright/test";
import { login, logout, nav, unique } from "./fixtures";

test.describe("fees and the payment sandbox", () => {
  test("a student pays a fee online and gets a receipt @smoke", async ({ page }) => {
    await login(page, "kavya.menon");
    await nav(page, "My fees");
    await expect(page.getByRole("heading", { name: "My fees" })).toBeVisible();
    await expect(page.getByRole("table").first()).toBeVisible();
    const box = page.getByRole("checkbox", { name: /^Select / }).first();
    test.skip((await box.count()) === 0, "No open fees for this demo student");
    await box.check();
    await page.getByRole("button", { name: /^Pay / }).click();
    await expect(page.getByText("Payment sandbox — no real money moves")).toBeVisible();
    await page.getByRole("button", { name: "Simulate successful payment" }).click();
    await expect(page.getByText("Payment received.")).toBeVisible();
    await page.getByRole("link", { name: /View receipt/ }).click();
    await expect(page.getByRole("heading", { name: /Receipt RCPT-/ })).toBeVisible();
    await expect(page.getByText("Total received")).toBeVisible();
  });
});

test.describe("results and hall tickets", () => {
  test("a student sees published results with grades", async ({ page }) => {
    await login(page, "aarav.kumar");
    await nav(page, "My results");
    await expect(page.getByRole("heading", { name: "My results" })).toBeVisible();
    await expect(page.getByText("Internal Assessment 1").first()).toBeVisible();
    await nav(page, "Hall tickets");
    await expect(page.getByRole("heading", { name: "Hall tickets" })).toBeVisible();
  });

  test("the exam office sees the exam pipeline", async ({ page }) => {
    await login(page, "exams");
    await nav(page, "Exams");
    await page.getByText("End Semester Examination").first().click();
    await expect(page.getByRole("list", { name: "Exam progress" })).toBeVisible();
    await expect(page.getByRole("button", { name: "Freeze eligibility" })).toBeVisible();
  });
});

test.describe("learning materials", () => {
  test("a teacher publishes material and the student sees it", async ({ page }) => {
    const title = `E2E notes ${unique()}`;
    await login(page, "anita.rao");
    await nav(page, "My courses");
    await page.getByRole("link", { name: /CS101/ }).filter({ hasText: "· A" }).first().click();
    await page.getByRole("button", { name: "Add material" }).click();
    const dialog = page.getByRole("dialog");
    await dialog.getByLabel(/^Title/).fill(title);
    await dialog.getByRole("button", { name: "Save" }).click();
    await expect(page.getByRole("heading", { name: new RegExp(title) })).toBeVisible();
    await logout(page);

    await login(page, "aarav.kumar");
    await nav(page, "My courses");
    await page.getByRole("link", { name: /CS101/ }).first().click();
    await expect(page.getByRole("heading", { name: new RegExp(title) })).toBeVisible();
  });
});

test.describe("registration", () => {
  test("a student sees their registration and degree progress", async ({ page }) => {
    await login(page, "bhavya.das");
    await nav(page, "Registration");
    await expect(page.getByRole("heading", { name: "Subject registration" })).toBeVisible();
    await expect(page.getByRole("heading", { name: /Degree progress/ })).toBeVisible();
  });
});
