import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router";
import { del, get, post, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { CrudPage } from "../../components/CrudPage";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import type { FieldDef } from "../../components/Form";
import { Attachments } from "../../components/Attachments";
import { Badge, Button, Card, ConfirmButton, Details, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtDateTime, humanize, todayIso } from "../../lib/format";
import { StudentAttendanceView } from "../teaching/TeachingPages";
import { ResultsView } from "../exams/ExamPages";
import { AccountView } from "../finance/FinancePages";
import { DegreeProgressCard } from "../registration/RegistrationPages";

// ================================================================== admissions

const APPLICATION_FIELDS: FieldDef[] = [
  { name: "applicantName", label: "Applicant name", required: true, span: 2 },
  { name: "email", label: "Email", type: "email", required: true },
  { name: "phone", label: "Phone", required: true },
  { name: "dateOfBirth", label: "Date of birth", type: "date", required: true },
  { name: "gender", label: "Gender", type: "select", options: ["Female", "Male", "Other"] },
  { name: "programId", label: "Program", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/college/programs", label: (r: any) => `${r.code} — ${r.name}` } },
  { name: "category", label: "Category" },
  { name: "previousInstitution", label: "Previous institution" },
  { name: "previousScore", label: "Previous score (%)", type: "number", min: 0, max: 100, step: 0.01 },
  { name: "address", label: "Address", type: "textarea", span: 2 },
  { name: "guardianName", label: "Guardian name", required: true },
  { name: "guardianRelation", label: "Relation", required: true },
  { name: "guardianPhone", label: "Guardian phone", required: true },
  { name: "guardianEmail", label: "Guardian email", type: "email" },
];

export function AdmissionsPage() {
  return <CrudPage config={{
    title: "Admissions", description: "Applications from submission through review, decision, offer and enrolment.",
    endpoint: "/api/v1/admissions", paged: true, search: true, createPerm: "admissions.review", createLabel: "New application",
    detailPath: (r: any) => `/admissions/${r.id}`,
    filters: [
      { name: "status", label: "Status", type: "select", options: ["DRAFT", "SUBMITTED", "UNDER_REVIEW", "RETURNED", "ACCEPTED", "WAITLISTED", "REJECTED", "OFFER_ACCEPTED", "ENROLLED", "WITHDRAWN", "EXPIRED"] },
      { name: "programId", label: "Program", type: "select", optionsFrom: { endpoint: "/api/v1/college/programs", label: "code" } },
    ],
    columns: [
      { key: "applicationNo", header: "Application" }, { key: "applicantName", header: "Applicant" },
      { key: "programCode", header: "Program" }, { key: "source", header: "Source", render: (r: any) => humanize(r.source) },
      { key: "documentsVerified", header: "Documents", render: (r: any) => r.documentsVerified ? <Badge tone="success">Verified</Badge> : <Badge>Pending</Badge> },
      { key: "submittedAt", header: "Submitted", render: (r: any) => fmtDateTime(r.submittedAt) },
      { key: "status", header: "Status", render: (r: any) => <StatusBadge status={r.status} /> },
    ],
    fields: APPLICATION_FIELDS,
  }} />;
}

interface ApplicationDetail {
  application: { id: string; applicationNo: string; applicantName: string; email: string; programCode: string; status: string; source: string; documentsVerified: boolean; submittedAt: string | null; version: number };
  form: Record<string, any>; reviewNotes: string | null; decisionNotes: string | null; decidedAt: string | null; offerExpiresAt: string | null;
  targetBatchId: string | null; targetSectionId: string | null; studentId: string | null;
  history: { fromStatus: string | null; toStatus: string; actorName: string | null; note: string | null; createdAt: string }[];
  allowedActions: string[];
}

export function AdmissionDetailPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const toast = useToast();
  const navigate = useNavigate();
  const [dialog, setDialog] = useState<null | "edit" | "documents" | "decide">(null);
  const q = useQuery({ queryKey: ["admission", id], queryFn: () => get<ApplicationDetail>(`/api/v1/admissions/${id}`) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const d = q.data!;
  const a = d.application;
  const can = (x: string) => d.allowedActions.includes(x);
  const refresh = () => { qc.invalidateQueries({ queryKey: ["admission", id] }); qc.invalidateQueries({ queryKey: ["/api/v1/admissions"] }); };
  const act = async (path: string, body: unknown, msg: string) => { await post(`/api/v1/admissions/${id}/${path}`, body); toast("success", msg); refresh(); };
  return (
    <>
      <PageHeader title={`${a.applicantName}`} crumbs={<Link to="/admissions">Admissions</Link>}
        description={<>{a.applicationNo} · {a.programCode} · <StatusBadge status={a.status} /></>}
        actions={<>
          {["DRAFT", "RETURNED"].includes(a.status) && can("SUBMIT") && <Button onClick={() => setDialog("edit")}>Edit</Button>}
          {can("SUBMIT") && <Button variant="primary" onClick={() => act("submit", null, "Submitted")}>Submit</Button>}
          {can("START_REVIEW") && <Button variant="primary" onClick={() => act("review", null, "Review started")}>Start review</Button>}
          {can("VERIFY_DOCUMENTS") && <Button onClick={() => setDialog("documents")}>Review documents</Button>}
          {can("DECIDE") && <Button variant="primary" onClick={() => setDialog("decide")}>Decide</Button>}
          {can("RECORD_OFFER_ACCEPTANCE") && <ConfirmButton label="Record offer acceptance" title="Applicant accepted the offer" requireReason reasonLabel="How it was accepted"
            onConfirm={(r) => act("offer-acceptance", { note: r }, "Offer acceptance recorded")} />}
          {can("ENROLL") && <ConfirmButton label="Enroll" variant="primary" title="Enroll applicant" confirmLabel="Enroll"
            message="Creates the student record, admission and roll numbers, and sends an account invitation. This happens exactly once."
            onConfirm={async () => {
              const r = await post<{ studentId: string; rollNo: string }>(`/api/v1/admissions/${id}/enroll`);
              toast("success", `Enrolled as ${r.rollNo}`);
              navigate(`/students/${r.studentId}`);
            }} />}
          {can("RETURN") && <ConfirmButton label="Return for correction" title="Return application" requireReason onConfirm={(r) => act("return", { note: r }, "Returned")} />}
          {can("WITHDRAW") && <ConfirmButton label="Withdraw" variant="danger" title="Withdraw application" requireReason onConfirm={(r) => act("withdraw", { note: r }, "Withdrawn")} />}
        </>} />
      {d.studentId && <div className="alert alert-info">Enrolled — <Link to={`/students/${d.studentId}`}>open student record</Link></div>}
      <div className="grid-2">
        <Card title="Application">
          <Details items={APPLICATION_FIELDS.filter((f) => f.name !== "programId").map((f) => [f.label, String(d.form[f.name] ?? "—")] as [string, string])} />
        </Card>
        <div className="stack-lg">
          <Card title="Review">
            <Details items={[
              ["Documents", a.documentsVerified ? <Badge tone="success">Verified</Badge> : <Badge>Not verified</Badge>],
              ["Review notes", d.reviewNotes ?? "—"],
              ["Decision notes", d.decisionNotes ?? "—"],
              ["Decided", fmtDateTime(d.decidedAt)],
              ["Offer valid until", fmtDateTime(d.offerExpiresAt)],
            ]} />
          </Card>
          <Card title="Documents"><Attachments entityType="AdmissionApplication" entityId={a.id} canUpload={!["ENROLLED", "WITHDRAWN", "REJECTED"].includes(a.status)} /></Card>
        </div>
      </div>
      <Card title="History" bodyless>
        <DataTable rows={d.history.map((h, i) => ({ ...h, key: String(i) }))} rowKey={(r) => r.key} columns={[
          { key: "createdAt", header: "When", render: (r) => fmtDateTime(r.createdAt) },
          { key: "change", header: "Change", render: (r) => <>{r.fromStatus && <><StatusBadge status={r.fromStatus} /> → </>}<StatusBadge status={r.toStatus} /></> },
          { key: "actorName", header: "By", render: (r) => r.actorName ?? "Applicant / system" },
          { key: "note", header: "Note", render: (r) => r.note ?? "" },
        ]} />
      </Card>
      <FormDialog title="Edit application" open={dialog === "edit"} onClose={() => setDialog(null)} wide editing fields={APPLICATION_FIELDS}
        initial={{ ...d.form }} onSubmit={async (v) => { await put(`/api/v1/admissions/${id}`, { ...v, version: a.version }); toast("success", "Saved"); refresh(); }} />
      <FormDialog title="Document review" open={dialog === "documents"} onClose={() => setDialog(null)}
        fields={[{ name: "verified", label: "All required documents verified", type: "checkbox" }, { name: "notes", label: "Notes", type: "textarea", span: 2 }]}
        initial={{ verified: a.documentsVerified }} onSubmit={(v) => act("documents", v, "Review saved")} />
      <FormDialog title="Admission decision" open={dialog === "decide"} onClose={() => setDialog(null)}
        fields={[
          { name: "decision", label: "Decision", type: "select", required: true, options: ["ACCEPT", "WAITLIST", "REJECT"] },
          { name: "offerValidDays", label: "Offer valid for (days)", type: "number", min: 1, max: 90, hidden: (v) => v.decision !== "ACCEPT" },
          { name: "targetBatchId", label: "Batch (optional)", type: "select", optionsFrom: { endpoint: "/api/v1/college/batches", label: (r: any) => r.label ?? r.name }, hidden: (v) => v.decision !== "ACCEPT" },
          { name: "notes", label: "Notes", type: "textarea", span: 2 },
        ]}
        initial={{ decision: "ACCEPT", offerValidDays: 14 }} onSubmit={(v) => act("decision", v, "Decision recorded")} />
    </>
  );
}

// ================================================================== students

export function StudentsPage() {
  return <CrudPage config={{
    title: "Students", description: "Student records you are permitted to see.", endpoint: "/api/v1/students", paged: true, search: true,
    detailPath: (r: any) => `/students/${r.id}`,
    filters: [
      { name: "programId", label: "Program", type: "select", optionsFrom: { endpoint: "/api/v1/college/programs", label: "code" } },
      { name: "sectionId", label: "Section", type: "select", optionsFrom: { endpoint: "/api/v1/college/sections", label: (r: any) => r.label ?? r.name } },
      { name: "status", label: "Status", type: "select", options: ["ACTIVE", "SUSPENDED", "WITHDRAWN", "TRANSFERRED", "GRADUATED"] },
    ],
    columns: [
      { key: "rollNo", header: "Roll no" }, { key: "fullName", header: "Name" }, { key: "programCode", header: "Program" },
      { key: "sectionName", header: "Section", render: (r: any) => r.sectionName ?? "—" }, { key: "currentTermNo", header: "Semester" },
      { key: "status", header: "Status", render: (r: any) => <StatusBadge status={r.status} /> },
    ],
    emptyText: "No students match.",
  }} />;
}

interface StudentDetail {
  student: { id: string; userId: string | null; admissionNo: string; rollNo: string; fullName: string; email: string; programCode: string; batchName: string; sectionId: string | null; sectionName: string | null; currentTermNo: number; status: string; batchId: string };
  phone: string | null; dateOfBirth: string | null; gender: string | null; address: string | null; category: string | null; bloodGroup: string | null;
  admissionDate: string; graduatedOn: string | null; departmentId: string;
  guardians: { linkId: string; fullName: string; relation: string; email: string | null; phone: string; primary: boolean; canViewAttendance: boolean; canViewResults: boolean; canViewFees: boolean; hasAccount: boolean }[];
  enrollments: { id: string; batchName: string; sectionName: string | null; termNo: number; fromDate: string; toDate: string | null; reason: string; note: string | null }[];
  accessLevel: string; canManage: boolean; version: number;
}
interface Adviser { assignmentId: string; staffName: string; fromDate: string; toDate: string | null; active: boolean }

export function StudentDetailPage({ idOverride }: { idOverride?: string }) {
  const params = useParams();
  const id = idOverride ?? params.id;
  const qc = useQueryClient();
  const toast = useToast();
  const { hasRole, can } = useAuth();
  const [tab, setTab] = useState<"profile" | "attendance" | "results" | "fees" | "history">("profile");
  const [dialog, setDialog] = useState<null | "edit" | "guardian" | "section" | "status" | "adviser">(null);
  const q = useQuery({ queryKey: ["student", id], queryFn: () => get<StudentDetail>(`/api/v1/students/${id}`), enabled: !!id });
  const advisers = useQuery({ queryKey: ["advisers", id], queryFn: () => get<Adviser[]>(`/api/v1/students/${id}/advisers`), enabled: !!id });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const d = q.data!;
  const s = d.student;
  const refresh = () => { qc.invalidateQueries({ queryKey: ["student", id] }); qc.invalidateQueries({ queryKey: ["advisers", id] }); };
  const current = advisers.data?.find((a) => a.active);
  const canAssignAdviser = can("students.manage") || hasRole("HOD");
  // Teachers and advisers do not see fees; the server enforces the same rule.
  const showFees = ["SELF", "GUARDIAN", "COLLEGE"].includes(d.accessLevel) || can("fees.manage");
  return (
    <>
      <PageHeader title={s.fullName} crumbs={!idOverride && <Link to="/students">Students</Link>}
        description={<>{s.rollNo} · {s.admissionNo} · {s.programCode} {s.batchName}{s.sectionName ? ` · Section ${s.sectionName}` : ""} · Semester {s.currentTermNo} · <StatusBadge status={s.status} /></>}
        actions={d.canManage && <>
          <Button onClick={() => setDialog("edit")}>Edit</Button>
          <Button onClick={() => setDialog("section")}>Change section</Button>
          <Button onClick={() => setDialog("status")}>Change status</Button>
        </>} />
      <Tabs value={tab} onChange={setTab} tabs={[{ id: "profile", label: "Profile" }, { id: "attendance", label: "Attendance" }, { id: "results", label: "Results" },
        ...(showFees ? [{ id: "fees" as const, label: "Fees" }] : []), { id: "history", label: "Enrolment history" }]} />
      {tab === "profile" && <div className="grid-2">
        <Card title="Profile">
          <Details items={[
            ["Email", s.email], ["Phone", d.phone ?? "—"], ["Date of birth", fmtDate(d.dateOfBirth)], ["Gender", d.gender ?? "—"],
            ["Category", d.category ?? "—"], ["Blood group", d.bloodGroup ?? "—"], ["Address", d.address ?? "—"],
            ["Admitted", fmtDate(d.admissionDate)], ...(d.graduatedOn ? [["Graduated", fmtDate(d.graduatedOn)] as [string, string]] : []),
          ]} />
          {d.accessLevel === "TEACHER" && <p className="muted small">You see limited details because you teach this student.</p>}
        </Card>
        <div className="stack-lg">
          <Card title="Adviser" actions={canAssignAdviser && d.accessLevel !== "GUARDIAN" && <Button size="sm" onClick={() => setDialog("adviser")}>{current ? "Change" : "Assign"}</Button>}>
            {current ? <p><strong>{current.staffName}</strong> <span className="muted">since {fmtDate(current.fromDate)}</span></p> : <p className="muted">No adviser assigned.</p>}
            {(advisers.data ?? []).filter((a) => !a.active).length > 0 && (
              <p className="muted small">Previously: {advisers.data!.filter((a) => !a.active).map((a) => `${a.staffName} (${fmtDate(a.fromDate)}–${fmtDate(a.toDate)})`).join(", ")}</p>
            )}
          </Card>
          <Card title="Guardians" actions={d.canManage && <Button size="sm" onClick={() => setDialog("guardian")}>Add guardian</Button>}>
            {d.guardians.length === 0 ? <p className="muted">No guardians linked.</p> : (
              <ul className="list">{d.guardians.map((g) => (
                <li key={g.linkId}>
                  <strong>{g.fullName}</strong> ({g.relation}){g.primary && <> <Badge tone="info">Primary</Badge></>}{g.hasAccount && <> <Badge>Portal access</Badge></>}
                  <div className="muted small">{g.phone}{g.email ? ` · ${g.email}` : ""}</div>
                  <div className="small">Can view: {[g.canViewAttendance && "attendance", g.canViewResults && "results", g.canViewFees && "fees"].filter(Boolean).join(", ") || "nothing"}</div>
                  {d.canManage && <div className="row">
                    {(["canViewAttendance", "canViewResults", "canViewFees"] as const).map((k) => (
                      <label key={k} className="small"><input type="checkbox" checked={g[k]} onChange={async (e) => {
                        await put(`/api/v1/students/${id}/guardians/${g.linkId}`, { ...g, [k]: e.target.checked, active: true }); refresh();
                      }} /> {humanize(k.replace("canView", ""))}</label>
                    ))}
                  </div>}
                </li>
              ))}</ul>
            )}
          </Card>
        </div>
      </div>}
      {tab === "attendance" && <StudentAttendanceView studentId={s.id} />}
      {tab === "results" && <div className="stack-lg">
        <ResultsView url={`/api/v1/results/students/${s.id}`} self={d.accessLevel === "SELF"} />
        <DegreeProgressCard url={`/api/v1/registrations/progress/${s.id}`} />
      </div>}
      {tab === "fees" && <AccountView url={`/api/v1/fees/students/${s.id}`} />}
      {tab === "history" && (
        <Card bodyless>
          <DataTable rows={d.enrollments} rowKey={(r) => r.id} columns={[
            { key: "fromDate", header: "From", render: (r) => fmtDate(r.fromDate) }, { key: "toDate", header: "To", render: (r) => r.toDate ? fmtDate(r.toDate) : "current" },
            { key: "batchName", header: "Batch" }, { key: "sectionName", header: "Section", render: (r) => r.sectionName ?? "—" },
            { key: "termNo", header: "Semester" }, { key: "reason", header: "Reason", render: (r) => humanize(r.reason) }, { key: "note", header: "Note", render: (r) => r.note ?? "" },
          ]} />
        </Card>
      )}

      <FormDialog title="Edit student" open={dialog === "edit"} onClose={() => setDialog(null)} editing wide
        fields={[
          { name: "fullName", label: "Full name", required: true, span: 2 }, { name: "email", label: "Email", type: "email", required: true },
          { name: "phone", label: "Phone" }, { name: "dateOfBirth", label: "Date of birth", type: "date" }, { name: "gender", label: "Gender" },
          { name: "category", label: "Category" }, { name: "bloodGroup", label: "Blood group" }, { name: "address", label: "Address", type: "textarea", span: 2 },
        ]}
        initial={{ fullName: s.fullName, email: s.email, phone: d.phone, dateOfBirth: d.dateOfBirth, gender: d.gender, category: d.category, bloodGroup: d.bloodGroup, address: d.address }}
        onSubmit={async (v) => { await put(`/api/v1/students/${id}`, { ...v, version: d.version }); toast("success", "Saved"); refresh(); }} />
      <FormDialog title="Add guardian" open={dialog === "guardian"} onClose={() => setDialog(null)} wide
        fields={[
          { name: "fullName", label: "Name", required: true }, { name: "relation", label: "Relation", required: true },
          { name: "phone", label: "Phone", required: true }, { name: "email", label: "Email", type: "email" }, { name: "occupation", label: "Occupation" },
          { name: "primary", label: "Primary guardian", type: "checkbox" },
          { name: "canViewAttendance", label: "May view attendance", type: "checkbox" }, { name: "canViewResults", label: "May view results", type: "checkbox" },
          { name: "canViewFees", label: "May view fees", type: "checkbox" }, { name: "createAccount", label: "Invite to the portal (needs email)", type: "checkbox" },
        ]}
        initial={{ canViewAttendance: true, canViewResults: true, canViewFees: true }}
        onSubmit={async (v) => { await post(`/api/v1/students/${id}/guardians`, v); toast("success", "Guardian linked"); refresh(); }} />
      <FormDialog title="Change section" open={dialog === "section"} onClose={() => setDialog(null)}
        fields={[
          { name: "sectionId", label: "New section", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/college/sections", query: { batchId: s.batchId }, label: (r: any) => r.label ?? r.name } },
          { name: "effectiveFrom", label: "Effective from", type: "date", required: true }, { name: "note", label: "Note", span: 2 },
        ]}
        initial={{ effectiveFrom: todayIso() }}
        onSubmit={async (v) => { await post(`/api/v1/students/${id}/section`, v); toast("success", "Section changed"); refresh(); }} />
      <FormDialog title="Change status" open={dialog === "status"} onClose={() => setDialog(null)}
        fields={[
          { name: "status", label: "Status", type: "select", required: true, options: ["ACTIVE", "SUSPENDED", "WITHDRAWN", "TRANSFERRED"] },
          { name: "effectiveFrom", label: "Effective from", type: "date", required: true }, { name: "reason", label: "Reason", type: "textarea", required: true, span: 2 },
        ]}
        initial={{ effectiveFrom: todayIso(), status: s.status }}
        onSubmit={async (v) => { await post(`/api/v1/students/${id}/status`, v); toast("success", "Status changed"); refresh(); }} />
      <FormDialog title="Assign adviser" open={dialog === "adviser"} onClose={() => setDialog(null)}
        intro={<p>The adviser approves this student's permission requests and is notified of the assignment. The previous assignment is kept in history.</p>}
        fields={[{ name: "staffId", label: "Faculty adviser", type: "select", required: true,
          optionsFrom: { endpoint: "/api/v1/staff", query: { staffType: "TEACHING", status: "ACTIVE", departmentId: d.departmentId, size: 200 }, label: "fullName" } }]}
        onSubmit={async (v) => { await post(`/api/v1/students/${id}/advisers`, v); toast("success", "Adviser assigned"); refresh(); }} />
    </>
  );
}

export function MyStudentRecordPage() {
  const { me } = useAuth();
  const id = me?.links?.studentId as string | undefined;
  return id ? <StudentDetailPage idOverride={id} /> : <EmptyState title="No student record is linked to your account" />;
}

export function MyChildrenPage() {
  const q = useQuery({ queryKey: ["my-children"], queryFn: () => get<any[]>("/api/v1/students/my-children") });
  const [sel, setSel] = useState<string | null>(null);
  if (q.isLoading) return <Spinner />;
  const list = q.data ?? [];
  const current = sel ?? list[0]?.id;
  return (
    <>
      <PageHeader title="My children" description="Records you are permitted to see for students linked to you."
        actions={list.length > 1 && (
          <select className="input" aria-label="Student" value={current} onChange={(e) => setSel(e.target.value)}>
            {list.map((s) => <option key={s.id} value={s.id}>{s.fullName}</option>)}
          </select>
        )} />
      {list.length === 0 ? <EmptyState title="No linked students">Ask the college office to link your account.</EmptyState> : <StudentDetailPage idOverride={current} key={current} />}
    </>
  );
}

export function AdviseesPage() {
  const navigate = useNavigate();
  const q = useQuery({ queryKey: ["advisees"], queryFn: () => get<any[]>("/api/v1/students/advisees") });
  return (
    <>
      <PageHeader title="My advisees" description="Students you mentor. You approve their permission requests at the adviser stage." />
      <Card bodyless>
        <DataTable rows={q.data} loading={q.isLoading} error={q.error} rowKey={(r) => r.studentId} onRowClick={(r) => navigate(`/students/${r.studentId}`)}
          empty={<EmptyState title="No advisees assigned" />}
          columns={[{ key: "rollNo", header: "Roll no" }, { key: "fullName", header: "Name" }, { key: "section", header: "Section" }, { key: "fromDate", header: "Since", render: (r) => fmtDate(r.fromDate) }]} />
      </Card>
    </>
  );
}

// ================================================================== staff

const STAFF_FIELDS: FieldDef[] = [
  { name: "fullName", label: "Full name", required: true, span: 2 },
  { name: "email", label: "Email", type: "email", required: true }, { name: "phone", label: "Phone" },
  { name: "staffType", label: "Type", type: "select", required: true, options: ["TEACHING", "NON_TEACHING"] },
  { name: "designation", label: "Designation", required: true },
  { name: "departmentId", label: "Department", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/departments", label: "name" } },
  { name: "joiningDate", label: "Joining date", type: "date", required: true },
  { name: "dateOfBirth", label: "Date of birth", type: "date" }, { name: "gender", label: "Gender" },
  { name: "specialization", label: "Specialization" }, { name: "maxWeeklyHours", label: "Max teaching hours/week", type: "number", min: 0, max: 60 },
];

export function StaffPage() {
  return <CrudPage config={{
    title: "Staff", description: "Teaching and non-teaching staff records.", endpoint: "/api/v1/staff", paged: true, search: true,
    detailPath: (r: any) => `/staff/${r.id}`, createPerm: "staff.manage", createLabel: "Add staff member",
    filters: [
      { name: "departmentId", label: "Department", type: "select", optionsFrom: { endpoint: "/api/v1/departments", label: "name" } },
      { name: "staffType", label: "Type", type: "select", options: ["TEACHING", "NON_TEACHING"] },
      { name: "status", label: "Status", type: "select", options: ["ONBOARDING", "ACTIVE", "EXITING", "EXITED"] },
    ],
    columns: [
      { key: "employeeNo", header: "Emp no" }, { key: "fullName", header: "Name" }, { key: "designation", header: "Designation" },
      { key: "departmentName", header: "Department" }, { key: "staffType", header: "Type", render: (r: any) => humanize(r.staffType) },
      { key: "status", header: "Status", render: (r: any) => <StatusBadge status={r.status} /> },
    ],
    fields: [...STAFF_FIELDS, { name: "sendInvitation", label: "Send account invitation", type: "checkbox" }],
    defaultValues: { staffType: "TEACHING", joiningDate: todayIso(), maxWeeklyHours: 18, sendInvitation: true },
  }} />;
}

export function StaffDetailPage({ idOverride }: { idOverride?: string }) {
  const params = useParams();
  const id = idOverride ?? params.id;
  const qc = useQueryClient();
  const toast = useToast();
  const [dialog, setDialog] = useState<null | "edit" | "transfer" | "qualification" | "exit">(null);
  const q = useQuery({ queryKey: ["staff", id], queryFn: () => get<any>(idOverride === "me" ? "/api/v1/staff/me" : `/api/v1/staff/${id}`), enabled: !!id });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const d = q.data;
  const s = d.staff;
  const sid = s.id;
  const refresh = () => qc.invalidateQueries({ queryKey: ["staff", id] });
  const clearance = (items: any[], kind: string) => (
    <DataTable rows={items} rowKey={(r: any) => r.id} empty={<div className="card-body muted">No {kind} checklist.</div>} columns={[
      { key: "item", header: "Item" }, { key: "ownerRole", header: "Owner", render: (r: any) => humanize(r.ownerRole) },
      { key: "status", header: "Status", render: (r: any) => <StatusBadge status={r.status === "DONE" ? "COMPLETED" : r.status} /> },
      { key: "doneByName", header: "Done by", render: (r: any) => r.doneByName ? `${r.doneByName}, ${fmtDate(r.doneAt)}` : "—" },
      { key: "act", header: "", render: (r: any) => r.canComplete && r.status === "PENDING" ? (
        <div className="row">
          <Button size="sm" onClick={async () => { await put(`/api/v1/staff/${sid}/clearance/${r.id}`, { status: "DONE" }); refresh(); }}>Done</Button>
          <ConfirmButton size="sm" label="Waive" title="Waive item" requireReason onConfirm={async (n) => { await put(`/api/v1/staff/${sid}/clearance/${r.id}`, { status: "WAIVED", note: n }); refresh(); }} />
        </div>) : null },
    ]} />
  );
  return (
    <>
      <PageHeader title={s.fullName} crumbs={!idOverride && <Link to="/staff">Staff</Link>}
        description={<>{s.employeeNo} · {s.designation}, {s.departmentName} · <StatusBadge status={s.status} /></>}
        actions={d.canManage && <>
          <Button onClick={() => setDialog("edit")}>Edit</Button>
          {s.status === "ONBOARDING" && <ConfirmButton label="Activate" variant="primary" title="Activate staff member" message="Onboarding items should be complete." onConfirm={async () => { await post(`/api/v1/staff/${sid}/activate`); toast("success", "Activated"); refresh(); }} />}
          {s.status === "ACTIVE" && <Button onClick={() => setDialog("transfer")}>Transfer</Button>}
          {s.status === "ACTIVE" && <Button variant="danger" onClick={() => setDialog("exit")}>Start exit</Button>}
          {s.status === "EXITING" && <ConfirmButton label="Complete exit" variant="danger" title="Complete exit" message="All exit clearance items must be done or waived. The account will be suspended." onConfirm={async () => { await post(`/api/v1/staff/${sid}/exit/complete`); toast("success", "Exit completed"); refresh(); }} />}
        </>} />
      <div className="grid-2">
        <Card title="Profile">
          <Details items={[
            ["Email", s.email], ["Phone", s.phone ?? "—"], ["Type", humanize(s.staffType)], ["Joined", fmtDate(s.joiningDate)],
            ["Date of birth", fmtDate(d.dateOfBirth)], ["Specialization", d.specialization ?? "—"], ...(d.exitDate ? [["Last working day", fmtDate(d.exitDate)] as [string, string]] : []),
          ]} />
        </Card>
        {d.workload && <Card title="Workload">
          <Details items={[
            ["Timetabled hours/week", `${d.workload.timetableHours} of ${d.workload.maxWeeklyHours}`],
            ["Sessions this week", d.workload.sessionsThisWeek], ["Substitutions this week", d.workload.substitutionsThisWeek],
            ["Classes", d.workload.offerings.join(", ") || "—"],
          ]} />
        </Card>}
      </div>
      <Card title="Qualifications" actions={d.canManage && <Button size="sm" onClick={() => setDialog("qualification")}>Add</Button>} bodyless>
        <DataTable rows={d.qualifications} rowKey={(r: any) => r.id} empty={<div className="card-body muted">None recorded.</div>} columns={[
          { key: "degree", header: "Degree" }, { key: "institution", header: "Institution" }, { key: "yearCompleted", header: "Year" },
          { key: "specialization", header: "Specialization", render: (r: any) => r.specialization ?? "" },
          { key: "x", header: "", render: (r: any) => d.canManage && <ConfirmButton size="sm" label="Remove" title="Remove qualification" onConfirm={async () => { await del(`/api/v1/staff/${sid}/qualifications/${r.id}`); refresh(); }} /> },
        ]} />
      </Card>
      <Card title="Department history" bodyless>
        <DataTable rows={d.assignments} rowKey={(r: any) => r.id ?? r.fromDate} columns={[
          { key: "fromDate", header: "From", render: (r: any) => fmtDate(r.fromDate) }, { key: "toDate", header: "To", render: (r: any) => r.toDate ? fmtDate(r.toDate) : "current" },
          { key: "departmentName", header: "Department" }, { key: "designation", header: "Designation" }, { key: "note", header: "Note", render: (r: any) => r.note ?? "" },
        ]} />
      </Card>
      {d.onboarding.length > 0 && <Card title="Onboarding checklist" bodyless>{clearance(d.onboarding, "onboarding")}</Card>}
      {d.exit.length > 0 && <Card title="Exit clearance" bodyless>{clearance(d.exit, "exit")}</Card>}

      <FormDialog title="Edit staff record" open={dialog === "edit"} onClose={() => setDialog(null)} wide editing fields={STAFF_FIELDS.map((f) => f.name === "departmentId" || f.name === "email" ? { ...f, disabled: true } : f)}
        initial={{ ...s, dateOfBirth: d.dateOfBirth, gender: d.gender, specialization: d.specialization, maxWeeklyHours: d.maxWeeklyHours }}
        onSubmit={async (v) => { await put(`/api/v1/staff/${sid}`, { ...v, version: d.version }); toast("success", "Saved"); refresh(); }} />
      <FormDialog title="Transfer" open={dialog === "transfer"} onClose={() => setDialog(null)}
        fields={[
          { name: "departmentId", label: "New department", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/departments", label: "name" } },
          { name: "designation", label: "Designation", required: true }, { name: "effectiveFrom", label: "Effective from", type: "date", required: true }, { name: "note", label: "Note", span: 2 },
        ]}
        initial={{ designation: s.designation, effectiveFrom: todayIso() }}
        onSubmit={async (v) => { await post(`/api/v1/staff/${sid}/transfer`, v); toast("success", "Transferred"); refresh(); }} />
      <FormDialog title="Add qualification" open={dialog === "qualification"} onClose={() => setDialog(null)}
        fields={[{ name: "degree", label: "Degree", required: true }, { name: "institution", label: "Institution", required: true }, { name: "yearCompleted", label: "Year", type: "number", min: 1950, max: 2100 }, { name: "specialization", label: "Specialization" }]}
        onSubmit={async (v) => { await post(`/api/v1/staff/${sid}/qualifications`, v); refresh(); }} />
      <FormDialog title="Start exit" open={dialog === "exit"} onClose={() => setDialog(null)} intro={<p>Creates the exit clearance checklist (library, accounts, assets, IT…).</p>}
        fields={[{ name: "lastWorkingDay", label: "Last working day", type: "date", required: true }, { name: "reason", label: "Reason", type: "textarea", span: 2 }]}
        onSubmit={async (v) => { await post(`/api/v1/staff/${sid}/exit`, v); toast("success", "Exit started"); refresh(); }} />
    </>
  );
}

export function MyStaffRecordPage() {
  return <StaffDetailPage idOverride="me" />;
}

export function ClearanceTasksPage() {
  const navigate = useNavigate();
  const q = useQuery({ queryKey: ["clearance-tasks"], queryFn: () => get<any[]>("/api/v1/staff/clearance-tasks") });
  return (
    <>
      <PageHeader title="Clearance tasks" description="Onboarding and exit checklist items assigned to your role." />
      <Card bodyless>
        <DataTable rows={q.data} loading={q.isLoading} error={q.error} rowKey={(r) => r.id} onRowClick={(r) => navigate(`/staff/${r.staffId}`)}
          empty={<EmptyState title="Nothing pending" />}
          columns={Object.keys(q.data?.[0] ?? { staffName: 1, item: 1, kind: 1 }).filter((k) => !k.toLowerCase().endsWith("id")).slice(0, 6).map((k) => ({ key: k, header: humanize(k.replace(/([A-Z])/g, "_$1").toUpperCase()), render: (r: any) => String(r[k] ?? "") }))} />
      </Card>
    </>
  );
}

// ================================================================== recruitment

export function RecruitmentPage() {
  const qc = useQueryClient();
  const toast = useToast();
  const [opening, setOpening] = useState<any | null>(null);
  const [adding, setAdding] = useState(false);
  const [moving, setMoving] = useState<any | null>(null);
  const candidates = useQuery({ queryKey: ["candidates", opening?.id], queryFn: () => get<any[]>(`/api/v1/staff/recruitment/openings/${opening.id}/candidates`), enabled: !!opening });
  return (
    <>
      {!opening ? (
        <CrudPage config={{
          title: "Recruitment", description: "Job openings and candidates. Hiring a candidate creates an onboarding staff record.",
          endpoint: "/api/v1/staff/recruitment/openings", itemEndpoint: (r: any) => `/api/v1/staff/recruitment/openings/${r.id}`,
          createPerm: "staff.recruitment", editPerm: "staff.recruitment", createLabel: "New opening",
          rowActions: (r: any) => <Button size="sm" onClick={() => setOpening(r)}>Candidates ({r.candidates})</Button>,
          columns: [
            { key: "title", header: "Opening" }, { key: "departmentName", header: "Department" }, { key: "staffType", header: "Type", render: (r: any) => humanize(r.staffType) },
            { key: "positions", header: "Positions", render: (r: any) => `${r.hired}/${r.positions} filled` }, { key: "closesOn", header: "Closes", render: (r: any) => fmtDate(r.closesOn) },
            { key: "status", header: "Status", render: (r: any) => <StatusBadge status={r.status} /> },
          ],
          fields: [
            { name: "title", label: "Title", required: true, span: 2 },
            { name: "departmentId", label: "Department", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/departments", label: "name" } },
            { name: "staffType", label: "Type", type: "select", required: true, options: ["TEACHING", "NON_TEACHING"] },
            { name: "positions", label: "Positions", type: "number", required: true, min: 1, max: 100 }, { name: "closesOn", label: "Closes on", type: "date" },
            { name: "status", label: "Status", type: "select", options: ["OPEN", "ON_HOLD", "CLOSED"] }, { name: "description", label: "Description", type: "textarea", span: 2 },
          ],
          defaultValues: { staffType: "TEACHING", positions: 1, status: "OPEN" },
        }} />
      ) : (
        <>
          <PageHeader title={opening.title} crumbs={<a href="#" onClick={(e) => { e.preventDefault(); setOpening(null); }}>Recruitment</a>}
            description={`${opening.departmentName} · ${opening.hired}/${opening.positions} filled`} actions={<Button variant="primary" onClick={() => setAdding(true)}>Add candidate</Button>} />
          <Card bodyless>
            <DataTable rows={candidates.data} loading={candidates.isLoading} error={candidates.error} rowKey={(r) => r.id} empty={<EmptyState title="No candidates yet" />} columns={[
              { key: "fullName", header: "Candidate" }, { key: "email", header: "Email" },
              { key: "stage", header: "Stage", render: (r) => <StatusBadge status={r.stage} /> },
              { key: "interviewAt", header: "Interview", render: (r) => fmtDateTime(r.interviewAt) },
              { key: "x", header: "", render: (r) => r.staffId ? <Link className="btn btn-sm" to={`/staff/${r.staffId}`}>Staff record</Link>
                : !["HIRED", "REJECTED", "WITHDRAWN"].includes(r.stage) && <Button size="sm" onClick={() => setMoving(r)}>Move stage</Button> },
            ]} />
          </Card>
          <FormDialog title="Add candidate" open={adding} onClose={() => setAdding(false)}
            fields={[{ name: "fullName", label: "Name", required: true }, { name: "email", label: "Email", type: "email", required: true }, { name: "phone", label: "Phone" }, { name: "notes", label: "Notes", type: "textarea", span: 2 }]}
            onSubmit={async (v) => { await post(`/api/v1/staff/recruitment/openings/${opening.id}/candidates`, v); qc.invalidateQueries({ queryKey: ["candidates"] }); }} />
          <FormDialog title={`Move ${moving?.fullName ?? ""}`} open={!!moving} onClose={() => setMoving(null)}
            fields={[
              { name: "stage", label: "Stage", type: "select", required: true, options: ["SHORTLISTED", "INTERVIEW", "OFFERED", "HIRED", "REJECTED", "WITHDRAWN"] },
              { name: "interviewAt", label: "Interview at", type: "datetime", hidden: (v) => v.stage !== "INTERVIEW" },
              { name: "designation", label: "Designation", required: false, hidden: (v) => v.stage !== "HIRED" },
              { name: "joiningDate", label: "Joining date", type: "date", hidden: (v) => v.stage !== "HIRED" },
              { name: "notes", label: "Notes", type: "textarea", span: 2 },
            ]}
            onSubmit={async (v) => {
              await post(`/api/v1/staff/recruitment/candidates/${moving.id}/stage`, { ...v, interviewAt: v.interviewAt ? new Date(v.interviewAt).toISOString() : undefined });
              toast("success", v.stage === "HIRED" ? "Hired — onboarding record created" : "Stage updated");
              qc.invalidateQueries({ queryKey: ["candidates"] });
            }} />
        </>
      )}
    </>
  );
}
