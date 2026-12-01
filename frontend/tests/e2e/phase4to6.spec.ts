import { expect, test } from "@playwright/test";
import { login, logout, nav, unique } from "./fixtures";

// Phases 4–6 against the packaged JAR and its synthetic demo data. Tests that change data use unique values, so the
// suite can run repeatedly against the same demo database.

test.describe("phase 4: content, events, operations", () => {
  test("a student reads and acknowledges a circular @smoke", async ({ page }) => {
    await login(page, "tanvi.joshi");
    await nav(page, "Circulars & news");
    await page.getByText("Internal assessment 2: schedule and seating").first().click();
    await expect(page.getByRole("heading", { name: "Internal assessment 2: schedule and seating" })).toBeVisible();
    const ack = page.getByRole("button", { name: "I have read this" });
    if (await ack.count()) {
      await ack.click();
      await expect(page.getByText(/You acknowledged version/)).toBeVisible();
    } else {
      await expect(page.getByText(/You acknowledged version/)).toBeVisible();
    }
  });

  test("an organiser sees students on an approved industrial visit", async ({ page }) => {
    await login(page, "arjun.das");
    await nav(page, "Events & trips");
    await page.getByText("Industrial visit: regional data centre").first().click();
    await expect(page.getByRole("heading", { name: /Participants/ })).toBeVisible();
    await expect(page.getByRole("button", { name: "Add students" })).toBeVisible();
  });

  test("a head of department has an achievement to verify", async ({ page }) => {
    await login(page, "hod.cse");
    await nav(page, "Achievements");
    await page.getByRole("tab", { name: "To verify" }).click();
    await expect(page.getByText("Faculty development programme on outcome-based education").first()).toBeVisible();
  });

  test("staff book an instant resource and cannot double-book it", async ({ page }) => {
    await login(page, "meera.nair");
    await nav(page, "Rooms & resources");
    const row = page.getByRole("row", { name: /Portable projector 1/ });
    await row.getByRole("button", { name: "Book" }).click();
    const day = new Date(Date.now() + (40 + Math.floor(Math.random() * 300)) * 86_400_000);
    const at = (h: number) => `${day.toISOString().slice(0, 10)}T${String(h).padStart(2, "0")}:00`;
    const fill = async (what: string) => {
      const dialog = page.getByRole("dialog");
      await dialog.getByLabel("What for").fill(what);
      await dialog.getByLabel(/^From/).fill(at(10));
      await dialog.getByLabel(/^To/).fill(at(11));
      await dialog.getByRole("button", { name: "Book", exact: true }).click();
    };
    await fill(`Workshop ${unique()}`);
    await expect(page.getByText("Booked")).toBeVisible();
    await row.getByRole("button", { name: "Book" }).click();
    await fill("Overlap");
    await expect(page.getByText(/already booked or requested/)).toBeVisible();
  });

  test("a student sees their library loans @smoke", async ({ page }) => {
    await login(page, "tanvi.joshi");
    await nav(page, "Library");
    await page.getByRole("tab", { name: "My books" }).click();
    await expect(page.getByText("Effective Java").first()).toBeVisible();
  });

  test("a student sees their bus route and club events", async ({ page }) => {
    await login(page, "tanvi.joshi");
    await page.goto("/transport/me");
    await expect(page.getByRole("heading", { name: "My transport" })).toBeVisible();
    await expect(page.getByText(/Route R1/)).toBeVisible();
    await page.goto("/activities");
    await expect(page.getByText("Line follower contest").first()).toBeVisible();
  });

  test("the transport manager sees document renewal reminders", async ({ page }) => {
    await login(page, "transport");
    await nav(page, "Transport");
    await expect(page.getByText("Document renewals due.")).toBeVisible();
    await expect(page.getByText(/do not certify that a vehicle is roadworthy/)).toBeVisible();
  });
});

test.describe("phase 5: academic services", () => {
  test("an adviser records a mentoring meeting", async ({ page }) => {
    await login(page, "meera.nair");
    await nav(page, "Mentoring");
    await page.getByRole("row").nth(1).click();
    await page.getByRole("button", { name: "Record meeting" }).click();
    await page.getByLabel("Summary (shared with the student)").fill(`Progress check ${unique()}`);
    await page.getByRole("button", { name: "Save" }).click();
    await expect(page.getByText(/Progress check/).first()).toBeVisible();
  });

  test("certificates can be verified without signing in @smoke", async ({ page }) => {
    await page.goto("/verify/NOSUCHCODE1");
    await expect(page.getByText("Certificate verification")).toBeVisible();
    await expect(page.getByText("No certificate matches this code.")).toBeVisible();
  });

  test("students see placements, course feedback and alumni mentors", async ({ page }) => {
    await login(page, "tanvi.joshi");
    await nav(page, "Placements");
    await expect(page.getByText(/Example Software Labs/).first()).toBeVisible();
    await nav(page, "Feedback");
    await expect(page.getByText("Mid-semester course feedback").first()).toBeVisible();
    await nav(page, "Alumni");
    await expect(page.getByText("Kavya Menon")).toBeVisible();
    await expect(page.getByRole("button", { name: "Ask for mentoring" }).first()).toBeVisible();
  });

  test("a student raises a help-desk ticket", async ({ page }) => {
    await login(page, "tanvi.joshi");
    await nav(page, "Help desk");
    await page.getByRole("button", { name: "New ticket" }).click();
    const subject = `Projector flickers ${unique()}`;
    await page.getByLabel("Subject").fill(subject);
    await page.getByLabel("Details").fill("Room 204 projector flickers during lectures.");
    await page.getByRole("button", { name: "Submit" }).click();
    await expect(page.getByText(subject)).toBeVisible();
  });

  test("operations staff see hostel, purchasing and the gate", async ({ page }) => {
    await login(page, "warden");
    await nav(page, "Hostel");
    await expect(page.getByText("Ganga Hostel")).toBeVisible();
    await logout(page);
    await login(page, "resources");
    await nav(page, "Purchasing");
    await expect(page.getByText(/Computing lab upgrade/).first()).toBeVisible();
    await logout(page);
    await login(page, "office");
    await nav(page, "Visitors");
    await expect(page.getByText("Dr. Suresh Iyer")).toBeVisible();
  });
});

test.describe("phase 6: data operations", () => {
  test("the principal starts a student-list export", async ({ page }) => {
    await login(page, "principal");
    await nav(page, "Reports & exports");
    await page.getByRole("button", { name: /Student list/ }).click();
    await page.getByRole("button", { name: "Start export" }).click();
    await expect(page.getByText("Export started")).toBeVisible();
    await expect(page.getByRole("cell", { name: /Student list/ }).first()).toBeVisible();
  });

  test("office staff download the student import template", async ({ page }) => {
    await login(page, "office");
    await nav(page, "Imports");
    await expect(page.getByRole("heading", { name: "Imports", exact: true })).toBeVisible();
    const [download] = await Promise.all([page.waitForEvent("download"), page.getByRole("link", { name: /Download the student template/ }).click()]);
    expect(download.suggestedFilename()).toBe("students-import-template.csv");
  });
});
