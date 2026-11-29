import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router";
import { del, get, post, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Badge, Button, Card, ConfirmButton, Details, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtDateTime, fmtNumber, humanize } from "../../lib/format";

// ================================================================== types

interface ExamSummary { id: string; termId: string; termName: string; name: string; examType: string; status: string; minAttendance: number; countsForCredits: boolean; papers: number; papersModerated: number; publishedAt: string | null }
interface Paper {
  id: string; examId: string; offeringId: string | null; subjectId: string; subjectCode: string; subjectName: string; sectionId: string | null; sectionName: string;
  teacherName: string | null; examDate: string | null; startTime: string | null; durationMin: number; roomId: string | null; roomCode: string | null; maxMarks: number;
  credits: number; status: string; eligible: number; notEligible: number; marked: number; moderationNote: string | null;
}
interface ExamDetail { summary: ExamSummary; gradeRule: string; revaluationDays: number; papers: Paper[]; hallTickets: number; ticketsWithheld: number; allowedActions: string[] }
interface Eligibility { id: string; paperId: string; subjectCode: string; studentId: string; rollNo: string; studentName: string; attendancePercent: number | null; eligible: boolean; reason: string | null; overridden: boolean; overrideReason: string | null }
interface MarkRow { studentId: string; rollNo: string; studentName: string; eligible: boolean; marks: number | null; absent: boolean }
interface MarkSheet { paper: Paper; examName: string; examStatus: string; rows: MarkRow[]; canEnter: boolean; canSubmit: boolean; canModerate: boolean; published: boolean }
interface Stats { paperId: string; subjectCode: string; sectionName: string; appeared: number; passed: number; absent: number; notEligible: number; average: number | null; passPercent: number | null }
interface Revision { id: string; paperId: string; subjectCode: string; studentId: string; studentName: string; oldMarks: number | null; newMarks: number | null; newAbsent: boolean; reason: string; source: string; status: string; approvalRequestId: string | null; createdAt: string }
interface ResultRow { id: string; paperId: string; subjectCode: string; subjectName: string; marks: number | null; maxMarks: number; percent: number | null; grade: string; gradePoint: number; credits: number; passed: boolean; status: string; resultVersion: number; canRequestRevaluation: boolean; revaluationStatus: string | null }
interface ExamResult { examId: string; examName: string; examType: string; termName: string; publishedAt: string; sgpa: number | null; creditsEarned: number; results: ResultRow[] }
interface StudentResults { studentId: string; studentName: string; rollNo: string; exams: ExamResult[] }
interface Revaluation { id: string; resultId: string; paperId: string; examName: string; subjectCode: string; studentId: string; studentName: string; rollNo: string; currentMarks: number | null; maxMarks: number; reason: string; status: string; reviewedMarks: number | null; decisionNote: string | null; createdAt: string; decidedAt: string | null }
interface HallTicket { id: string; ticketNo: string; examId: string; examName: string; termName: string; studentName: string; rollNo: string; program: string; issuedAt: string; papers: { subjectCode: string; subjectName: string; examDate: string | null; startTime: string | null; durationMin: number; roomCode: string | null }[]; notEligibleSubjects: string[]; feeDuesWarning: boolean; collegeName: string }

const STEPS = ["DRAFT", "SCHEDULED", "ELIGIBILITY_FROZEN", "HALL_TICKETS_ISSUED", "MARKS_ENTRY", "PUBLISHED"];

// ================================================================== exam office

export function ExamsPage() {
  const navigate = useNavigate();
  const { can } = useAuth();
  const [creating, setCreating] = useState(false);
  const q = useQuery({ queryKey: ["exams"], queryFn: () => get<ExamSummary[]>("/api/v1/exams") });
  return (
    <>
      <PageHeader title="Exams" description="Internal, semester and supplementary exams from scheduling to published results."
        actions={<>
          {can("exams.manage") && <Link className="btn" to="/exams/revaluations">Revaluations</Link>}
          {can("exams.manage") && <Button variant="primary" onClick={() => setCreating(true)}>New exam</Button>}
        </>} />
      <Card bodyless>
        <DataTable rows={q.data} loading={q.isLoading} error={q.error} rowKey={(r) => r.id} onRowClick={(r) => navigate(`/exams/${r.id}`)}
          empty={<EmptyState title="No exams yet" />} columns={[
            { key: "name", header: "Exam" }, { key: "examType", header: "Type", render: (r) => humanize(r.examType) }, { key: "termName", header: "Term" },
            { key: "papers", header: "Papers moderated", render: (r) => `${r.papersModerated} / ${r.papers}` },
            { key: "publishedAt", header: "Published", render: (r) => fmtDateTime(r.publishedAt) },
            { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
          ]} />
      </Card>
      <FormDialog title="New exam" open={creating} onClose={() => setCreating(false)}
        fields={[
          { name: "name", label: "Name", required: true, span: 2 },
          { name: "termId", label: "Term", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/college/terms", label: "name" } },
          { name: "examType", label: "Type", type: "select", required: true, options: ["INTERNAL", "SEMESTER", "SUPPLEMENTARY"] },
          { name: "gradeRuleId", label: "Grading rule", type: "select", optionsFrom: { endpoint: "/api/v1/exams/grade-rules", label: (r: any) => `${r.name} v${r.versionNo} (pass ${r.passPercent}%)` } },
          { name: "minAttendance", label: "Minimum attendance %", type: "number", min: 0, max: 100, hint: "Defaults to the attendance policy" },
          { name: "revaluationDays", label: "Revaluation window (days)", type: "number", min: 0, max: 60 },
        ]}
        initial={{ examType: "SEMESTER" }}
        onSubmit={async (v) => {
          const d = await post<ExamDetail>("/api/v1/exams", { ...v, minAttendance: v.minAttendance ? Number(v.minAttendance) : null, revaluationDays: v.revaluationDays ? Number(v.revaluationDays) : null });
          navigate(`/exams/${d.summary.id}`);
        }} />
    </>
  );
}

export function ExamDetailPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const toast = useToast();
  const navigate = useNavigate();
  const [tab, setTab] = useState<"papers" | "eligibility" | "results" | "revisions">("papers");
  const [scheduling, setScheduling] = useState<Paper | null>(null);
  const [overriding, setOverriding] = useState<Eligibility | null>(null);
  const q = useQuery({ queryKey: ["exam", id], queryFn: () => get<ExamDetail>(`/api/v1/exams/${id}`) });
  const elig = useQuery({ queryKey: ["exam-elig", id], queryFn: () => get<Eligibility[]>(`/api/v1/exams/${id}/eligibility`, { exceptionsOnly: true }), enabled: tab === "eligibility" });
  const stats = useQuery({ queryKey: ["exam-stats", id], queryFn: () => get<Stats[]>(`/api/v1/exams/${id}/stats`), enabled: tab === "results" });
  const revisions = useQuery({ queryKey: ["exam-revisions", id], queryFn: () => get<Revision[]>(`/api/v1/exams/${id}/revisions`), enabled: tab === "revisions" });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const d = q.data!;
  const s = d.summary;
  const can = (a: string) => d.allowedActions.includes(a);
  const refresh = () => { qc.invalidateQueries({ queryKey: ["exam", id] }); qc.invalidateQueries({ queryKey: ["exams"] }); qc.invalidateQueries({ queryKey: ["exam-elig", id] }); };
  const step = (path: string, msg: string) => async () => {
    try { await post(`/api/v1/exams/${id}/${path}`); toast("success", msg); refresh(); } catch (e) { toast("error", (e as Error).message); }
  };
  const current = STEPS.indexOf(s.status);
  return (
    <>
      <PageHeader title={s.name} crumbs={<Link to="/exams">Exams</Link>}
        description={<>{humanize(s.examType)} · {s.termName} · {d.gradeRule} · minimum attendance {s.minAttendance}% · <StatusBadge status={s.status} /></>}
        actions={<>
          {can("GENERATE_PAPERS") && <Button onClick={step("papers/generate", "Papers added")}>Add papers from classes</Button>}
          {can("SCHEDULE") && <ConfirmButton label="Publish timetable" variant="primary" title="Publish the exam timetable?" message="Every paper needs a date and time." onConfirm={step("schedule", "Timetable published")} />}
          {can("FREEZE_ELIGIBILITY") && <ConfirmButton label="Freeze eligibility" variant="primary" title="Take the eligibility snapshot?"
            message={`Students below ${s.minAttendance}% attendance in a subject become not eligible for that paper. Overrides need a reason.`} onConfirm={step("eligibility/freeze", "Eligibility frozen")} />}
          {can("ISSUE_HALL_TICKETS") && <Button variant="primary" onClick={step("hall-tickets", "Hall tickets issued")}>Issue hall tickets</Button>}
          {can("OPEN_MARKS") && <ConfirmButton label="Open marks entry" title="Open marks entry?" message="Eligibility is then locked." onConfirm={step("open-marks", "Marks entry opened")} />}
          {can("PUBLISH") && <ConfirmButton label="Publish results" variant="primary" title="Publish results?" message="Students and permitted guardians will see their results. Marks are locked; later changes need an approved correction."
            onConfirm={step("publish", "Results published")} />}
          {can("CLOSE") && <ConfirmButton label="Close exam" title="Close this exam?" message="Revaluation requests will no longer be accepted." onConfirm={step("close", "Closed")} />}
        </>} />
      <ol className="stepper" aria-label="Exam progress">
        {STEPS.map((st, i) => <li key={st} className={i < current ? "done" : i === current ? "current" : ""}>{humanize(st)}</li>)}
      </ol>
      {d.ticketsWithheld > 0 && <div className="alert alert-warning">{d.ticketsWithheld} eligible student(s) have no hall ticket yet{s.status !== "ELIGIBILITY_FROZEN" ? " (withheld for overdue fees or newly allowed)" : ""}.</div>}
      <Tabs value={tab} onChange={setTab} tabs={[{ id: "papers", label: `Papers (${s.papers})` }, { id: "eligibility", label: "Eligibility exceptions" },
        { id: "results", label: "Results analysis" }, { id: "revisions", label: "Corrections" }]} />
      {tab === "papers" && (
        <Card bodyless>
          <DataTable rows={d.papers} rowKey={(r) => r.id} empty={<EmptyState title="No papers yet" />} columns={[
            { key: "subject", header: "Paper", render: (r) => <><strong>{r.subjectCode}</strong> {r.subjectName}<div className="muted small">{r.sectionName}{r.teacherName ? ` · ${r.teacherName}` : ""}</div></> },
            { key: "when", header: "When", render: (r) => r.examDate ? `${fmtDate(r.examDate)} ${r.startTime?.slice(0, 5)} (${r.durationMin} min)` : <Badge tone="warning">Not scheduled</Badge> },
            { key: "room", header: "Room", render: (r) => r.roomCode ?? "—" },
            { key: "max", header: "Max", render: (r) => fmtNumber(r.maxMarks, 0) },
            { key: "elig", header: "Eligible", render: (r) => s.status === "DRAFT" || s.status === "SCHEDULED" ? "—" : <>{r.eligible}{r.notEligible > 0 && <Badge tone="danger">{r.notEligible} NE</Badge>}</> },
            { key: "marked", header: "Marked", render: (r) => current >= 4 ? `${r.marked}/${r.eligible}` : "—" },
            { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
            { key: "x", header: "", render: (r) => <div className="row">
              {can("EDIT_PAPERS") && <Button size="sm" onClick={() => setScheduling(r)}>Schedule</Button>}
              {s.status === "DRAFT" && <ConfirmButton size="sm" variant="danger" label="Remove" title="Remove paper?" onConfirm={async () => { await del(`/api/v1/exams/${id}/papers/${r.id}`); refresh(); }} />}
              {current >= 4 && <Button size="sm" onClick={() => navigate(`/marks/${r.id}`)}>Marks</Button>}
            </div> },
          ]} />
        </Card>
      )}
      {tab === "eligibility" && (
        <Card bodyless>
          <DataTable rows={elig.data} loading={elig.isLoading} error={elig.error} rowKey={(r) => r.id}
            empty={<EmptyState title={current < 2 ? "Eligibility has not been frozen yet" : "Every student is eligible"} />} columns={[
              { key: "subjectCode", header: "Paper" }, { key: "rollNo", header: "Roll no" }, { key: "studentName", header: "Student" },
              { key: "att", header: "Attendance", render: (r) => r.attendancePercent === null ? "—" : `${fmtNumber(r.attendancePercent, 1)}%` },
              { key: "eligible", header: "Eligible", render: (r) => <>{r.eligible ? <Badge tone="success">Yes</Badge> : <Badge tone="danger">No</Badge>}{r.overridden && <span className="muted small"> overridden: {r.overrideReason}</span>}</> },
              { key: "reason", header: "Reason", render: (r) => r.reason ?? "" },
              { key: "x", header: "", render: (r) => can("OVERRIDE_ELIGIBILITY") && <Button size="sm" onClick={() => setOverriding(r)}>{r.eligible ? "Bar" : "Allow"}</Button> },
            ]} />
        </Card>
      )}
      {tab === "results" && (
        <Card bodyless>
          <DataTable rows={stats.data} loading={stats.isLoading} error={stats.error} rowKey={(r) => r.paperId} empty={<EmptyState title="No results yet" />} columns={[
            { key: "subjectCode", header: "Paper" }, { key: "sectionName", header: "Section" }, { key: "appeared", header: "Appeared" },
            { key: "passed", header: "Passed" }, { key: "absent", header: "Absent" }, { key: "notEligible", header: "Not eligible" },
            { key: "average", header: "Average %", render: (r) => fmtNumber(r.average, 1) },
            { key: "passPercent", header: "Pass %", render: (r) => r.passPercent === null ? "—" : <Badge tone={r.passPercent >= 60 ? "success" : "warning"}>{fmtNumber(r.passPercent, 1)}%</Badge> },
          ]} />
        </Card>
      )}
      {tab === "revisions" && (
        <Card bodyless>
          <DataTable rows={revisions.data} loading={revisions.isLoading} error={revisions.error} rowKey={(r) => r.id} empty={<EmptyState title="No corrections" />}
            onRowClick={(r) => r.approvalRequestId && navigate(`/requests/${r.approvalRequestId}`)} columns={[
              { key: "createdAt", header: "Requested", render: (r) => fmtDateTime(r.createdAt) }, { key: "subjectCode", header: "Paper" }, { key: "studentName", header: "Student" },
              { key: "change", header: "Change", render: (r) => `${r.oldMarks ?? "—"} → ${r.newAbsent ? "absent" : r.newMarks}` },
              { key: "source", header: "Source", render: (r) => humanize(r.source) }, { key: "reason", header: "Reason" },
              { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
            ]} />
        </Card>
      )}
      <FormDialog title={scheduling ? `Schedule ${scheduling.subjectCode} — ${scheduling.sectionName}` : ""} open={!!scheduling} onClose={() => setScheduling(null)}
        intro={<p className="muted small">The same section cannot have two papers at once, and a room cannot hold two papers at the same time.</p>}
        fields={[
          { name: "examDate", label: "Date", type: "date", required: true }, { name: "startTime", label: "Start", type: "time", required: true },
          { name: "durationMin", label: "Duration (minutes)", type: "number", required: true, min: 15, max: 600 },
          { name: "maxMarks", label: "Maximum marks", type: "number", required: true, min: 1, max: 1000 },
          { name: "roomId", label: "Room", type: "select", span: 2, optionsFrom: { endpoint: "/api/v1/college/rooms", label: (r: any) => `${r.code} ${r.name} (${r.capacity})` } },
        ]}
        initial={scheduling ? { examDate: scheduling.examDate, startTime: scheduling.startTime?.slice(0, 5), durationMin: scheduling.durationMin, maxMarks: scheduling.maxMarks, roomId: scheduling.roomId } : {}}
        onSubmit={async (v) => { await put(`/api/v1/exams/${id}/papers/${scheduling!.id}`, { ...v, durationMin: Number(v.durationMin), maxMarks: Number(v.maxMarks), roomId: v.roomId || null }); refresh(); }} />
      <FormDialog title={overriding ? `${overriding.eligible ? "Bar" : "Allow"} ${overriding.studentName} — ${overriding.subjectCode}` : ""} open={!!overriding} onClose={() => setOverriding(null)}
        intro={<p>Overrides are recorded with your name and reason.</p>}
        fields={[{ name: "reason", label: "Reason", type: "textarea", required: true, span: 2 }]}
        onSubmit={async (v) => { await post(`/api/v1/exams/${id}/eligibility/${overriding!.id}/override`, { eligible: !overriding!.eligible, reason: v.reason }); refresh(); }} />
    </>
  );
}

// ================================================================== marks

export function MarksPage() {
  const navigate = useNavigate();
  const q = useQuery({ queryKey: ["my-papers"], queryFn: () => get<Paper[]>("/api/v1/marks/papers") });
  return (
    <>
      <PageHeader title="Marks" description="Papers you enter marks for, and papers waiting for your moderation." />
      <Card bodyless>
        <DataTable rows={q.data} loading={q.isLoading} error={q.error} rowKey={(r) => r.id} onRowClick={(r) => navigate(`/marks/${r.id}`)}
          empty={<EmptyState title="No papers need you right now" />} columns={[
            { key: "subject", header: "Paper", render: (r) => <><strong>{r.subjectCode}</strong> {r.subjectName}</> }, { key: "sectionName", header: "Section" },
            { key: "date", header: "Exam date", render: (r) => fmtDate(r.examDate) }, { key: "marked", header: "Marked", render: (r) => `${r.marked}/${r.eligible}` },
            { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
          ]} />
      </Card>
    </>
  );
}

export function MarkSheetPage() {
  const { paperId } = useParams();
  const qc = useQueryClient();
  const toast = useToast();
  const { can } = useAuth();
  const [edits, setEdits] = useState<Record<string, { marks: string; absent: boolean }>>({});
  const [revising, setRevising] = useState<MarkRow | null>(null);
  const q = useQuery({ queryKey: ["mark-sheet", paperId], queryFn: () => get<MarkSheet>(`/api/v1/marks/papers/${paperId}`) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const d = q.data!;
  const p = d.paper;
  const refresh = () => { setEdits({}); qc.invalidateQueries({ queryKey: ["mark-sheet", paperId] }); qc.invalidateQueries({ queryKey: ["my-papers"] }); };
  const value = (r: MarkRow) => edits[r.studentId] ?? { marks: r.marks === null ? "" : String(r.marks), absent: r.absent };
  const save = async () => {
    const entries = Object.entries(edits).map(([studentId, e]) => ({ studentId, absent: e.absent, marks: e.absent || e.marks === "" ? null : Number(e.marks) }));
    if (entries.length === 0) return;
    try { await put(`/api/v1/marks/papers/${paperId}`, { entries }); toast("success", "Marks saved"); refresh(); } catch (e) { toast("error", (e as Error).message); }
  };
  return (
    <>
      <PageHeader title={`${p.subjectCode} ${p.subjectName}`} crumbs={<Link to="/marks">Marks</Link>}
        description={<>{d.examName} · {p.sectionName} · out of {fmtNumber(p.maxMarks, 0)} · <StatusBadge status={p.status} /></>}
        actions={<>
          {d.canEnter && Object.keys(edits).length > 0 && <Button variant="primary" onClick={save}>Save {Object.keys(edits).length} change(s)</Button>}
          {d.canSubmit && Object.keys(edits).length === 0 && <ConfirmButton label="Submit for moderation" variant="primary" title="Submit marks?" message="You cannot change them unless the moderator returns the paper."
            onConfirm={async () => { await post(`/api/v1/marks/papers/${paperId}/submit`); toast("success", "Submitted for moderation"); refresh(); }} />}
          {d.canModerate && <>
            <ConfirmButton label="Return to teacher" title="Return for correction" requireReason reasonLabel="What should be corrected?" onConfirm={async (r) => {
              await post(`/api/v1/marks/papers/${paperId}/moderate`, { action: "RETURN", note: r }); refresh();
            }} />
            <ConfirmButton label="Approve marks" variant="primary" title="Approve these marks?" onConfirm={async () => {
              await post(`/api/v1/marks/papers/${paperId}/moderate`, { action: "APPROVE" }); toast("success", "Approved"); refresh();
            }} />
          </>}
        </>} />
      {p.moderationNote && p.status === "MARKS_ENTRY" && <div className="alert alert-warning">Returned by the moderator: {p.moderationNote}</div>}
      {d.published && <div className="alert alert-info">Results are published and these marks are locked. Corrections go through an approved revision.</div>}
      <Card bodyless>
        <DataTable rows={d.rows} rowKey={(r) => r.studentId} empty={<EmptyState title="No students on this paper" />} columns={[
          { key: "rollNo", header: "Roll no" }, { key: "studentName", header: "Student" },
          { key: "marks", header: "Marks", render: (r) => {
            if (!r.eligible) return <Badge tone="danger">Not eligible</Badge>;
            const v = value(r);
            return d.canEnter ? (
              <input className="input input-sm" style={{ width: 90 }} type="number" min={0} max={p.maxMarks} step={0.5} aria-label={`Marks for ${r.studentName}`}
                value={v.absent ? "" : v.marks} disabled={v.absent} onChange={(e) => setEdits({ ...edits, [r.studentId]: { ...v, marks: e.target.value } })} />
            ) : r.absent ? "Absent" : r.marks ?? "—";
          } },
          { key: "absent", header: "Absent", render: (r) => r.eligible && d.canEnter ? (
            <input type="checkbox" aria-label={`${r.studentName} absent`} checked={value(r).absent} onChange={(e) => setEdits({ ...edits, [r.studentId]: { ...value(r), absent: e.target.checked } })} />
          ) : null },
          { key: "x", header: "", render: (r) => d.published && r.eligible && (can("exams.manage") || can("marks.moderate")) && <Button size="sm" onClick={() => setRevising(r)}>Request correction</Button> },
        ]} />
      </Card>
      <FormDialog title={`Correct marks — ${revising?.studentName ?? ""}`} open={!!revising} onClose={() => setRevising(null)} submitLabel="Send for approval"
        intro={<p>Currently {revising?.absent ? "absent" : revising?.marks}. The change applies after the exam officer and principal approve; the earlier result is kept as a previous version.</p>}
        fields={[
          { name: "newMarks", label: "Corrected marks", type: "number", min: 0, max: Number(p.maxMarks), step: 0.5, hidden: (v) => v.absent },
          { name: "absent", label: "Mark as absent", type: "checkbox" },
          { name: "reason", label: "Reason", type: "textarea", required: true, span: 2 },
        ]}
        onSubmit={async (v) => {
          await post(`/api/v1/marks/papers/${paperId}/revisions`, { studentId: revising!.studentId, newMarks: v.absent ? null : Number(v.newMarks), absent: !!v.absent, reason: v.reason });
          toast("success", "Correction sent for approval");
        }} />
    </>
  );
}

export function RevaluationsPage() {
  const qc = useQueryClient();
  const toast = useToast();
  const [status, setStatus] = useState("REQUESTED");
  const [deciding, setDeciding] = useState<Revaluation | null>(null);
  const q = useQuery({ queryKey: ["revaluations", status], queryFn: () => get<Revaluation[]>("/api/v1/revaluations", { status }) });
  return (
    <>
      <PageHeader title="Revaluation requests" crumbs={<Link to="/exams">Exams</Link>} description="A changed mark goes through the correction approval before students see it." />
      <Tabs value={status} onChange={setStatus} tabs={[{ id: "REQUESTED", label: "Waiting" }, { id: "CHANGE_PROPOSED", label: "Change pending approval" }, { id: "CHANGED", label: "Changed" }, { id: "UNCHANGED", label: "Unchanged" }]} />
      <Card bodyless>
        <DataTable rows={q.data} loading={q.isLoading} error={q.error} rowKey={(r) => r.id} empty={<EmptyState title="Nothing here" />} columns={[
          { key: "createdAt", header: "Requested", render: (r) => fmtDateTime(r.createdAt) }, { key: "examName", header: "Exam" }, { key: "subjectCode", header: "Paper" },
          { key: "student", header: "Student", render: (r) => `${r.studentName} (${r.rollNo})` },
          { key: "marks", header: "Marks", render: (r) => `${r.currentMarks ?? "—"} / ${r.maxMarks}${r.reviewedMarks !== null && r.status !== "UNCHANGED" ? ` → ${r.reviewedMarks}` : ""}` },
          { key: "reason", header: "Reason" },
          { key: "x", header: "", render: (r) => r.status === "REQUESTED" && <Button size="sm" variant="primary" onClick={() => setDeciding(r)}>Decide</Button> },
        ]} />
      </Card>
      <FormDialog title={deciding ? `Revaluation — ${deciding.studentName}, ${deciding.subjectCode}` : ""} open={!!deciding} onClose={() => setDeciding(null)} submitLabel="Record decision"
        intro={deciding && <p>Current marks {deciding.currentMarks} / {deciding.maxMarks}. Leave the reviewed marks empty or unchanged if the evaluation stands.</p>}
        fields={[{ name: "reviewedMarks", label: "Reviewed marks", type: "number", min: 0, max: deciding ? Number(deciding.maxMarks) : 100, step: 0.5 }, { name: "note", label: "Note", type: "textarea", span: 2 }]}
        onSubmit={async (v) => {
          await post(`/api/v1/revaluations/${deciding!.id}/decision`, { reviewedMarks: v.reviewedMarks === "" || v.reviewedMarks === undefined ? null : Number(v.reviewedMarks), note: v.note });
          toast("success", "Decision recorded");
          qc.invalidateQueries({ queryKey: ["revaluations"] });
        }} />
    </>
  );
}

// ================================================================== students

export function ResultsView({ url, self }: { url: string; self?: boolean }) {
  const qc = useQueryClient();
  const toast = useToast();
  const [requesting, setRequesting] = useState<ResultRow | null>(null);
  const q = useQuery({ queryKey: ["results", url], queryFn: () => get<StudentResults>(url) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} />;
  const r = q.data!;
  if (r.exams.length === 0) return <EmptyState title="No published results yet" />;
  return (
    <div className="stack-lg">
      {r.exams.map((e) => (
        <Card key={e.examId} title={<h3>{e.examName} <span className="muted small">{e.termName} · published {fmtDate(e.publishedAt)}</span></h3>}
          actions={e.sgpa !== null && <Badge tone="info">SGPA {fmtNumber(e.sgpa, 2)} · {fmtNumber(e.creditsEarned, 1)} credits</Badge>} bodyless>
          <DataTable rows={e.results} rowKey={(x) => x.id} columns={[
            { key: "subject", header: "Subject", render: (x) => <><strong>{x.subjectCode}</strong> {x.subjectName}</> },
            { key: "marks", header: "Marks", render: (x) => x.marks === null ? "—" : `${fmtNumber(x.marks, 1)} / ${fmtNumber(x.maxMarks, 0)}` },
            { key: "grade", header: "Grade", render: (x) => <Badge tone={x.passed ? "success" : "danger"}>{x.grade}</Badge> },
            { key: "status", header: "Result", render: (x) => <>{humanize(x.status)}{x.resultVersion > 1 && <span className="muted small"> (revised)</span>}</> },
            { key: "credits", header: "Credits", render: (x) => fmtNumber(x.credits, 1) },
            { key: "reval", header: "", render: (x) => x.revaluationStatus ? <StatusBadge status={x.revaluationStatus} />
              : self && x.canRequestRevaluation ? <Button size="sm" onClick={() => setRequesting(x)}>Request revaluation</Button> : null },
          ]} />
        </Card>
      ))}
      <FormDialog title={`Revaluation — ${requesting?.subjectCode ?? ""}`} open={!!requesting} onClose={() => setRequesting(null)} submitLabel="Request"
        intro={<p>Your paper is re-checked by the exam office. Any change is approved before it appears here. A fee may apply.</p>}
        fields={[{ name: "reason", label: "Why should it be re-checked?", type: "textarea", required: true, span: 2 }]}
        onSubmit={async (v) => { await post(`/api/v1/results/${requesting!.id}/revaluation`, v); toast("success", "Revaluation requested"); qc.invalidateQueries({ queryKey: ["results"] }); }} />
    </div>
  );
}

export function MyResultsPage() {
  return (
    <>
      <PageHeader title="My results" description="Published results only. Results you have not been told about yet are never shown early." />
      <ResultsView url="/api/v1/results/me" self />
    </>
  );
}

export function HallTicketsPage() {
  const q = useQuery({ queryKey: ["hall-tickets"], queryFn: () => get<HallTicket[]>("/api/v1/hall-tickets/me") });
  return (
    <>
      <PageHeader title="Hall tickets" description="Bring your hall ticket and college ID to every paper." />
      {q.isLoading ? <Spinner /> : <ErrorBox error={q.error} />}
      {q.data && (q.data.length === 0 ? <EmptyState title="No hall tickets issued" /> : q.data.map((t) => (
        <section key={t.id} className="hall-ticket" aria-label={`Hall ticket ${t.ticketNo}`}>
          <header>
            <div><strong>{t.collegeName}</strong><div className="muted small">{t.examName} · {t.termName}</div></div>
            <div className="ticket-no">{t.ticketNo}</div>
          </header>
          <Details items={[["Student", t.studentName], ["Roll no", t.rollNo], ["Program", t.program], ["Issued", fmtDateTime(t.issuedAt)]]} />
          {t.feeDuesWarning && <div className="alert alert-warning">You have overdue fees. Please clear them with the accounts office.</div>}
          <DataTable rows={t.papers} rowKey={(p) => p.subjectCode} columns={[
            { key: "subject", header: "Paper", render: (p) => <><strong>{p.subjectCode}</strong> {p.subjectName}</> },
            { key: "date", header: "Date", render: (p) => fmtDate(p.examDate) }, { key: "time", header: "Time", render: (p) => `${p.startTime?.slice(0, 5) ?? "—"} (${p.durationMin} min)` },
            { key: "room", header: "Room", render: (p) => p.roomCode ?? "To be announced" },
          ]} />
          {t.notEligibleSubjects.length > 0 && <p className="small"><Badge tone="danger">Not eligible</Badge> {t.notEligibleSubjects.join(", ")} — attendance below the minimum.</p>}
        </section>
      )))}
    </>
  );
}
