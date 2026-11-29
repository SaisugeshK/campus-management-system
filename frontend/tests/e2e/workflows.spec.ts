import { expect, test, type Page } from "@playwright/test";
import { apiAs, login, logout, nav, unique } from "./fixtures";

/** Demo CSE teaching staff by display name (synthetic accounts from the demo seed). */
const CSE_LOGINS: Record<string, string> = {
  "Dr. Kavita Sharma": "hod.cse", "Anita Rao": "anita.rao", "Vikram Singh": "vikram.singh", "Meera Nair": "meera.nair", "Arjun Das": "arjun.das",
};

async function toast(page: Page, text: string | RegExp) {
  await expect(page.getByText(text).first()).toBeVisible();
}

test.describe("approvals", () => {
  test("HOD approves a faculty request; another department's HOD cannot see it", async ({ page, context }) => {
    await login(page, "meera.nair");
    const api = await apiAs(context, page.request);
    const depts = await api.get("/api/v1/departments");
    const cse = depts.find((d: any) => d.code === "CSE");
    const title = `Conference travel ${unique()}`;
    const created = await api.post("/api/v1/requests", {
      requestType: "CONFERENCE", title, departmentId: cse.id, amount: 8000, submit: true,
      payload: JSON.stringify({ description: "E2E synthetic request" }),
    });
    const id = created.request.id;
    await logout(page);

    await login(page, "hod.ece");
    await page.goto(`/approvals/${id}`);
    await expect(page.getByRole("button", { name: "Approve" })).toHaveCount(0);
    await logout(page);

    await login(page, "hod.cse");
    await nav(page, "Approvals");
    await page.getByText(title).click();
    // Reject needs a comment: the button stays disabled without one.
    await expect(page.getByRole("button", { name: "Reject" })).toBeDisabled();
    await page.getByRole("button", { name: "Approve" }).click();
    await toast(page, "Approved");
  });
});

test.describe("admissions", () => {
  test("an application moves from draft through review to an offer", async ({ page }) => {
    await login(page, "admin");
    await nav(page, "Admissions");
    await page.getByRole("button", { name: "New application" }).click();
    const name = `E2E Applicant ${unique()}`;
    const dialog = page.getByRole("dialog");
    await dialog.getByLabel(/^Applicant name/).fill(name);
    await dialog.getByLabel(/^Email/).fill(`e2e.${unique()}@college.example`);
    await dialog.getByLabel(/^Phone/).fill("+91-90000-55555");
    await dialog.getByLabel(/^Date of birth/).fill("2008-02-14");
    await dialog.getByLabel(/^Program/).selectOption({ label: "BTECH-CSE — B.Tech Computer Science and Engineering" });
    await dialog.getByLabel(/^Guardian name/).fill("E2E Parent");
    await dialog.getByLabel(/^Relation/).fill("Mother");
    await dialog.getByLabel(/^Guardian phone/).fill("+91-90000-66666");
    await dialog.getByRole("button", { name: "Save" }).click();

    await page.getByText(name).click();
    await page.getByRole("button", { name: "Submit" }).click();
    await page.getByRole("button", { name: "Start review" }).click();
    await page.getByRole("button", { name: "Review documents" }).click();
    await page.getByRole("dialog").getByLabel("All required documents verified").check();
    await page.getByRole("dialog").getByRole("button", { name: "Save" }).click();
    await page.getByRole("button", { name: "Decide" }).click();
    await page.getByRole("dialog").getByRole("button", { name: "Save" }).click();
    await expect(page.locator(".page-header")).toContainText("Accepted");
    await expect(page.getByRole("table")).toContainText("Under review");
  });
});

test.describe("attendance", () => {
  test("a teacher takes attendance for a pending class", async ({ page }) => {
    await login(page, "meera.nair");
    await nav(page, "My classes");
    const pending = page.getByRole("button", { name: "Take attendance" });
    test.skip((await pending.count()) === 0, "No class awaiting attendance in the demo calendar today");
    await pending.first().click();
    await page.getByRole("button", { name: "Mark all present" }).click();
    await page.getByRole("button", { name: "Submit attendance" }).click();
    await toast(page, "Attendance submitted");
  });
});

test.describe("leave and substitute coverage", () => {
  test("faculty applies for leave, the HOD arranges a substitute who accepts", async ({ page, context }) => {
    await login(page, "arjun.das");
    const api = await apiAs(context, page.request);
    const today = new Date();
    const iso = (d: Date) => d.toISOString().slice(0, 10);
    const sessions = await api.get(`/api/v1/sessions?mine=true&from=${iso(new Date(today.getTime() + 2 * 864e5))}&to=${iso(new Date(today.getTime() + 30 * 864e5))}`);
    const mine = await api.get("/api/v1/leave/mine");
    const taken = new Set(mine.filter((l: any) => ["PENDING", "APPROVED"].includes(l.status)).map((l: any) => l.startDate));
    const day = [...new Set<string>(sessions.filter((s: any) => s.status === "SCHEDULED").map((s: any) => s.sessionDate))].find((d) => !taken.has(d));
    test.skip(!day, "No upcoming class day without leave in the demo calendar");

    await nav(page, "Leave");
    await page.getByRole("button", { name: "Apply for leave" }).click();
    const dialog = page.getByRole("dialog");
    await dialog.getByLabel(/^Leave type/).selectOption({ label: "Casual leave" });
    await dialog.getByLabel(/^From \*/).fill(day!);
    await dialog.getByLabel(/^To \*/).fill(day!);
    await dialog.getByLabel(/^Reason/).fill("E2E family function");
    await dialog.getByRole("button", { name: "Submit" }).click();
    await expect(page.getByRole("heading", { name: /Affected classes/ })).toBeVisible();
    const leaveUrl = page.url();
    await logout(page);

    await login(page, "hod.cse");
    await page.goto(new URL(leaveUrl).pathname);
    await page.getByRole("button", { name: "Find substitute" }).first().click();
    const picker = page.getByRole("dialog");
    const option = picker.getByRole("option").filter({ hasNot: page.locator(".badge-danger") }).first();
    const subName = (await option.locator("strong").textContent())!.trim();
    await option.click();
    await picker.getByRole("button", { name: "Send offer" }).click();
    await toast(page, `Offer sent to ${subName}`);
    const subLogin = CSE_LOGINS[subName];
    expect(subLogin, `demo login for ${subName}`).toBeTruthy();
    await logout(page);

    await login(page, subLogin);
    await nav(page, "Substitutions");
    await page.getByRole("row").filter({ hasText: "Arjun Das" }).filter({ hasText: "Offered" }).first().getByRole("button", { name: "Accept" }).click();
    await toast(page, "Substitution accepted");
  });
});

test.describe("appointments", () => {
  test("a student books office hours and the HOD accepts", async ({ page }) => {
    await login(page, "diya.sharma");
    await nav(page, "Appointments");
    await page.getByRole("button", { name: "Book an appointment" }).click();
    await page.getByRole("option", { name: /Dr\. Kavita Sharma/ }).click();
    let slot = page.getByRole("button", { name: / available$/ }).first();
    for (let week = 0; week < 3 && (await slot.count()) === 0; week++) {
      await page.getByRole("button", { name: "Later →" }).click();
      slot = page.getByRole("button", { name: / available$/ }).first();
    }
    await slot.click();
    const title = `Project guidance ${unique()}`;
    await page.getByRole("dialog").getByLabel(/^Subject/).fill(title);
    await page.getByRole("dialog").getByRole("button", { name: "Send request" }).click();
    await expect(page.getByRole("heading", { name: title })).toBeVisible();
    await expect(page.locator(".page-header")).toContainText("Pending");
    await logout(page);

    await login(page, "hod.cse");
    await nav(page, "Manage calendar");
    await page.getByRole("row").filter({ hasText: title }).click();
    await page.getByRole("button", { name: "Accept", exact: true }).click();
    await toast(page, "Accepted");
    await expect(page.locator(".page-header")).toContainText("Accepted");
  });
});
