import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { del, get, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { CrudPage } from "../../components/CrudPage";
import { FormFields } from "../../components/Form";
import { Button, Card, ConfirmButton, ErrorBox, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { addDays, fmtDate, todayIso } from "../../lib/format";

export function CollegePage() {
  const qc = useQueryClient();
  const toast = useToast();
  const q = useQuery({ queryKey: ["college"], queryFn: () => get<any>("/api/v1/college") });
  const [values, setValues] = useState<Record<string, any> | null>(null);
  const [error, setError] = useState<unknown>(null);
  if (q.isLoading) return <Spinner />;
  const v = values ?? q.data ?? {};
  return (
    <>
      <PageHeader title="College profile" description="Institution name, timezone and currency used across the system." />
      <div className="stack-lg">
        <Card title="Profile">
          <div className="stack">
            <FormFields values={v} setValues={setValues} fields={[
              { name: "name", label: "Name", required: true, span: 2 },
              { name: "timezone", label: "Timezone", required: true, hint: "IANA name, e.g. Asia/Kolkata" },
              { name: "currency", label: "Currency", required: true, hint: "ISO code, e.g. INR" },
              { name: "email", label: "Email", type: "email" },
              { name: "phone", label: "Phone" },
              { name: "address", label: "Address", type: "textarea", span: 2 },
            ]} />
            <ErrorBox error={error} />
            <div><Button variant="primary" onClick={async () => {
              setError(null);
              try {
                await put("/api/v1/college", v);
                qc.invalidateQueries({ queryKey: ["college"] });
                setValues(null);
                toast("success", "College profile saved");
              } catch (e) {
                setError(e);
              }
            }}>Save</Button></div>
          </div>
        </Card>
        <CrudPage embedded config={{
          title: "Campuses", endpoint: "/api/v1/college/campuses", createPerm: "college.manage", editPerm: "college.manage", createLabel: "Add campus",
          columns: [{ key: "code", header: "Code" }, { key: "name", header: "Name" }, { key: "address", header: "Address" },
            { key: "active", header: "Status", render: (c: any) => <StatusBadge status={c.active ? "ACTIVE" : "CLOSED"} /> }],
          fields: [{ name: "code", label: "Code", required: true }, { name: "name", label: "Name", required: true },
            { name: "address", label: "Address", span: 2 }, { name: "active", label: "Active", type: "checkbox" }],
          defaultValues: { active: true },
        }} />
      </div>
    </>
  );
}

export function DepartmentsPage() {
  return <CrudPage config={{
    title: "Departments", endpoint: "/api/v1/departments", createPerm: "college.manage", editPerm: "college.manage", createLabel: "Add department",
    columns: [
      { key: "code", header: "Code", render: (d: any) => <strong>{d.code}</strong> },
      { key: "name", header: "Name" },
      { key: "kind", header: "Type", render: (d: any) => d.kind === "ACADEMIC" ? "Academic" : "Administrative" },
      { key: "active", header: "Status", render: (d: any) => <StatusBadge status={d.active ? "ACTIVE" : "CLOSED"} /> },
    ],
    fields: [
      { name: "code", label: "Code", required: true, maxLength: 32 },
      { name: "name", label: "Name", required: true },
      { name: "kind", label: "Type", type: "select", options: ["ACADEMIC", "ADMINISTRATIVE"], required: true },
      { name: "campusId", label: "Campus", type: "select", optionsFrom: { endpoint: "/api/v1/college/campuses", label: "name" } },
      { name: "active", label: "Active", type: "checkbox" },
    ],
    defaultValues: { kind: "ACADEMIC", active: true },
  }} />;
}

export function CalendarPage() {
  const { can } = useAuth();
  const qc = useQueryClient();
  const from = addDays(todayIso(), -60);
  const to = addDays(todayIso(), 300);
  return <CrudPage config={{
    title: "Academic calendar", description: "Holidays, exam days and events. Holidays suppress class sessions and attendance.",
    endpoint: "/api/v1/college/calendar", baseQuery: { from, to }, createPerm: "college.manage", createLabel: "Add calendar day",
    columns: [
      { key: "day", header: "Date", render: (c: any) => fmtDate(c.day) },
      { key: "dayType", header: "Type", render: (c: any) => <StatusBadge status={c.dayType} /> },
      { key: "title", header: "Title" },
    ],
    rowActions: (c: any) => can("college.manage") && (
      <ConfirmButton size="sm" label="Delete" variant="danger" title="Delete calendar entry?" confirmLabel="Delete"
                     onConfirm={async () => { await del(`/api/v1/college/calendar/${c.id}`); qc.invalidateQueries({ queryKey: ["/api/v1/college/calendar"] }); }} />
    ),
    fields: [
      { name: "day", label: "Date", type: "date", required: true },
      { name: "dayType", label: "Type", type: "select", options: ["HOLIDAY", "EXAM", "EVENT", "WORKING_SATURDAY"], required: true },
      { name: "title", label: "Title", required: true, span: 2 },
    ],
    defaultValues: { dayType: "HOLIDAY" },
  }} />;
}

export function ProgramsPage() {
  const [tab, setTab] = useState<"years" | "terms" | "programs" | "batches" | "sections">("programs");
  return (
    <>
      <PageHeader title="Programs & batches" description="Academic years, semesters, programs, batches and sections." />
      <Tabs value={tab} onChange={setTab} tabs={[
        { id: "years", label: "Academic years" }, { id: "terms", label: "Semesters" }, { id: "programs", label: "Programs" },
        { id: "batches", label: "Batches" }, { id: "sections", label: "Sections" },
      ]} />
      {tab === "years" && <CrudPage embedded config={{
        title: "Academic years", endpoint: "/api/v1/college/academic-years", createPerm: "college.manage", editPerm: "college.manage", createLabel: "Add academic year",
        columns: [{ key: "name", header: "Name" }, { key: "startDate", header: "Start", render: (y: any) => fmtDate(y.startDate) },
          { key: "endDate", header: "End", render: (y: any) => fmtDate(y.endDate) }, { key: "current", header: "", render: (y: any) => y.current && <StatusBadge status="ACTIVE" /> }],
        fields: [{ name: "name", label: "Name", required: true, placeholder: "2026-27" }, { name: "current", label: "Current year", type: "checkbox" },
          { name: "startDate", label: "Start date", type: "date", required: true }, { name: "endDate", label: "End date", type: "date", required: true }],
      }} />}
      {tab === "terms" && <CrudPage embedded config={{
        title: "Semesters", endpoint: "/api/v1/college/terms", createPerm: "college.manage", editPerm: "college.manage", createLabel: "Add semester",
        columns: [{ key: "name", header: "Name" }, { key: "termType", header: "Type" }, { key: "startDate", header: "Start", render: (t: any) => fmtDate(t.startDate) },
          { key: "endDate", header: "End", render: (t: any) => fmtDate(t.endDate) }, { key: "status", header: "Status", render: (t: any) => <StatusBadge status={t.status} /> }],
        fields: [{ name: "academicYearId", label: "Academic year", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/college/academic-years", label: "name" } },
          { name: "name", label: "Name", required: true }, { name: "termType", label: "Type", type: "select", options: ["ODD", "EVEN", "SUMMER"], required: true },
          { name: "status", label: "Status", type: "select", options: ["PLANNED", "ACTIVE", "CLOSED"] },
          { name: "startDate", label: "Start date", type: "date", required: true }, { name: "endDate", label: "End date", type: "date", required: true }],
      }} />}
      {tab === "programs" && <CrudPage embedded config={{
        title: "Programs", endpoint: "/api/v1/college/programs", createPerm: "college.manage", editPerm: "college.manage", createLabel: "Add program",
        columns: [{ key: "code", header: "Code", render: (p: any) => <strong>{p.code}</strong> }, { key: "name", header: "Name" }, { key: "level", header: "Level" },
          { key: "durationTerms", header: "Semesters" }, { key: "totalCredits", header: "Credits" }],
        fields: [{ name: "departmentId", label: "Department", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/departments", label: "name" } },
          { name: "code", label: "Code", required: true }, { name: "name", label: "Name", required: true, span: 2 },
          { name: "level", label: "Level", type: "select", options: ["UG", "PG", "DIPLOMA", "PHD"], required: true },
          { name: "durationTerms", label: "Duration (semesters)", type: "number", min: 1, max: 16, required: true },
          { name: "totalCredits", label: "Total credits", type: "number", min: 1, required: true }, { name: "active", label: "Active", type: "checkbox" }],
        defaultValues: { level: "UG", durationTerms: 8, totalCredits: 160, active: true },
      }} />}
      {tab === "batches" && <CrudPage embedded config={{
        title: "Batches", endpoint: "/api/v1/college/batches", createPerm: "college.manage", editPerm: "college.manage", createLabel: "Add batch",
        columns: [{ key: "name", header: "Batch" }, { key: "currentTermNo", header: "Current semester" }, { key: "status", header: "Status", render: (b: any) => <StatusBadge status={b.status} /> }],
        fields: [{ name: "programId", label: "Program", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/college/programs", label: "name" } },
          { name: "name", label: "Name", required: true, placeholder: "2026-2030" }, { name: "startYear", label: "Start year", type: "number", required: true },
          { name: "endYear", label: "End year", type: "number", required: true }, { name: "currentTermNo", label: "Current semester", type: "number", min: 1 },
          { name: "status", label: "Status", type: "select", options: ["ACTIVE", "GRADUATED", "ARCHIVED"] }],
      }} />}
      {tab === "sections" && <SectionsTab />}
    </>
  );
}

function SectionsTab() {
  const batches = useQuery({ queryKey: ["batches-all"], queryFn: () => get<any[]>("/api/v1/college/batches") });
  const programs = useQuery({ queryKey: ["programs-all"], queryFn: () => get<any[]>("/api/v1/college/programs") });
  const label = (b: any) => `${programs.data?.find((p) => p.id === b.programId)?.code ?? ""} ${b.name}`;
  return <CrudPage embedded config={{
    title: "Sections", endpoint: "/api/v1/college/sections", createPerm: "college.manage", editPerm: "college.manage", createLabel: "Add section",
    columns: [{ key: "batch", header: "Batch", render: (s: any) => { const b = batches.data?.find((x) => x.id === s.batchId); return b ? label(b) : "—"; } },
      { key: "name", header: "Section" }, { key: "capacity", header: "Capacity" }],
    fields: [{ name: "batchId", label: "Batch", type: "select", required: true, options: (batches.data ?? []).map((b) => ({ value: b.id, label: label(b) })) },
      { name: "name", label: "Section", required: true }, { name: "capacity", label: "Capacity", type: "number", min: 1, required: true }],
    defaultValues: { capacity: 60 },
  }} />;
}

export function RoomsPage() {
  return <CrudPage config={{
    title: "Rooms", description: "Classrooms, labs and halls. Bookable rooms appear in resource booking.",
    endpoint: "/api/v1/college/rooms", createPerm: "college.manage", editPerm: "college.manage", createLabel: "Add room",
    columns: [{ key: "code", header: "Code", render: (r: any) => <strong>{r.code}</strong> }, { key: "name", header: "Name" },
      { key: "roomType", header: "Type", render: (r: any) => <StatusBadge status={r.roomType} /> }, { key: "capacity", header: "Capacity" },
      { key: "bookable", header: "Bookable", render: (r: any) => r.bookable ? "Yes" : "No" }],
    fields: [{ name: "campusId", label: "Campus", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/college/campuses", label: "name" } },
      { name: "code", label: "Code", required: true }, { name: "name", label: "Name", required: true },
      { name: "roomType", label: "Type", type: "select", options: ["CLASSROOM", "LAB", "AUDITORIUM", "SEMINAR_HALL", "OFFICE", "OTHER"], required: true },
      { name: "capacity", label: "Capacity", type: "number", min: 1, required: true }, { name: "bookable", label: "Bookable", type: "checkbox" },
      { name: "active", label: "Active", type: "checkbox" }],
    defaultValues: { roomType: "CLASSROOM", capacity: 60, active: true },
  }} />;
}
