import { describe, expect, it } from "vitest";
import { addDays, fmtDate, humanize } from "./format";

describe("format", () => {
  it("formats plain dates without timezone shifting", () => {
    expect(fmtDate("2026-01-26")).toContain("26");
  });
  it("humanizes codes", () => {
    expect(humanize("RESOURCE_BOOKING")).toBe("Resource booking");
  });
  it("adds days across month boundaries", () => {
    expect(addDays("2026-01-31", 1)).toBe("2026-02-01");
  });
});
