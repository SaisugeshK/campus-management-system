import type { FieldDef } from "../../components/Form";

// Type-specific details captured in the request payload. "amount" maps to the request amount used for thresholds.
export const REQUEST_FORMS: Record<string, { label: string; amountLabel?: string; fields: FieldDef[] }> = {
  EVENT: {
    label: "Event", amountLabel: "Budget (INR)",
    fields: [
      { name: "startDate", label: "Start date", type: "date", required: true },
      { name: "endDate", label: "End date", type: "date", required: true },
      { name: "venue", label: "Venue", required: true },
      { name: "expectedParticipants", label: "Expected participants", type: "number", min: 1 },
      { name: "description", label: "Purpose and plan", type: "textarea", required: true, span: 2 },
    ],
  },
  GUEST_LECTURE: {
    label: "Guest lecture", amountLabel: "Honorarium (INR)",
    fields: [
      { name: "speaker", label: "Speaker", required: true },
      { name: "organisation", label: "Speaker organisation" },
      { name: "date", label: "Date", type: "date", required: true },
      { name: "topic", label: "Topic", required: true },
      { name: "audience", label: "Audience", type: "textarea", span: 2 },
    ],
  },
  INDUSTRIAL_VISIT: {
    label: "Industrial visit", amountLabel: "Estimated cost (INR)",
    fields: [
      { name: "company", label: "Company / site", required: true },
      { name: "location", label: "Location", required: true },
      { name: "date", label: "Date", type: "date", required: true },
      { name: "students", label: "Number of students", type: "number", min: 1, required: true },
      { name: "transportRequired", label: "College transport required", type: "checkbox" },
      { name: "description", label: "Learning objectives", type: "textarea", span: 2 },
    ],
  },
  CONFERENCE: {
    label: "Conference participation", amountLabel: "Registration / travel cost (INR)",
    fields: [
      { name: "conference", label: "Conference name", required: true },
      { name: "location", label: "Location", required: true },
      { name: "startDate", label: "Start date", type: "date", required: true },
      { name: "endDate", label: "End date", type: "date", required: true },
      { name: "presenting", label: "Presenting a paper", type: "checkbox" },
      { name: "description", label: "Notes", type: "textarea", span: 2 },
    ],
  },
  EXTERNAL_EXAM: {
    label: "External exam permission",
    fields: [
      { name: "exam", label: "Exam / certification", required: true },
      { name: "date", label: "Date", type: "date", required: true },
      { name: "centre", label: "Exam centre" },
      { name: "description", label: "Notes", type: "textarea", span: 2 },
    ],
  },
  PURCHASE: {
    label: "Purchase request", amountLabel: "Estimated amount (INR)",
    fields: [
      { name: "items", label: "Items and quantities", type: "textarea", required: true, span: 2 },
      { name: "preferredVendor", label: "Preferred vendor" },
      { name: "neededBy", label: "Needed by", type: "date" },
      { name: "justification", label: "Justification", type: "textarea", required: true, span: 2 },
    ],
  },
  REIMBURSEMENT: {
    label: "Reimbursement", amountLabel: "Amount claimed (INR)",
    fields: [
      { name: "expenseDate", label: "Expense date", type: "date", required: true },
      { name: "category", label: "Category", type: "select", options: ["TRAVEL", "STATIONERY", "EVENT", "REGISTRATION", "OTHER"], required: true },
      { name: "description", label: "Description", type: "textarea", required: true, span: 2 },
    ],
  },
  GENERAL: {
    label: "General permission",
    fields: [{ name: "description", label: "Details", type: "textarea", required: true, span: 2 }],
  },
};

export function requestTypeLabel(type: string): string {
  const known: Record<string, string> = {
    LEAVE: "Leave", LEAVE_STAFF: "Staff leave", STUDENT_LEAVE: "Student leave", RESOURCE_BOOKING: "Resource booking",
    CIRCULAR: "Circular", ACHIEVEMENT: "Achievement", CURRICULUM: "Curriculum", REFUND: "Refund", PAYROLL_RUN: "Payroll run",
    ATTENDANCE_CORRECTION: "Attendance correction", SCHOLARSHIP: "Scholarship",
  };
  return REQUEST_FORMS[type]?.label ?? known[type] ?? type;
}
