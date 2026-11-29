import { useMemo, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router";
import { del, get, post, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { CrudPage } from "../../components/CrudPage";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { useOptions } from "../../components/Form";
import { Badge, Button, Card, ConfirmButton, Dialog, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { addDays, fmtDate, fmtDateTime, fmtNumber, fmtTime, humanize, todayIso } from "../../lib/format";

// ------------------------------------------------------------------ types

export interface SessionView {
  id: string; offeringId: string; offeringLabel: string; sectionId: string; sectionName: string; sessionDate: string;
  slotId: string; slotName: string; startAt: string; endAt: string; roomId: string | null; roomCode: string | null;
  scheduledStaffId: string; scheduledStaffName: string; assignedStaffId: string; assignedStaffName: string;
  status: string; cancelReason: string | null; attendanceStatus: string; origin: string; substitution: boolean;
}
interface Slot { id: string; seq: number; name: string; startTime: string; endTime: string; slotType: string }
interface Entry { id: string; dayOfWeek: number; slotId: string; offeringId: string; offeringLabel: string; roomId: string | null; roomCode: string | null; staffName: string }
interface Version { id: string; termId: string; sectionId: string; sectionName: string; versionNo: number; status: string; effectiveFrom: string; publishedAt: string | null; note: string | null; entries: number }
interface VersionDetail { version: Version; entries: Entry[]; conflicts: { kind: string; dayOfWeek: number; slotId: string; detail: string }[]; canManage: boolean }
interface SheetRow { studentId: string; rollNo: string; fullName: string; status: string | null; originalStatus: string | null; remarks: string | null; recordId: string | null; onApprovedLeave: boolean; correctionPending: boolean }
interface Sheet { session: SessionView; rows: SheetRow[]; canMark: boolean; canRequestCorrection: boolean; markingOpensAt: string | null; lockAt: string | null; message: string | null }
interface SubjectStats { offeringId: string; subject: string; conducted: number; present: number; late: number; absent: number; excused: number; percent: number; shortage: boolean }
interface StudentAttendance { studentId: string; fullName: string; rollNo: string; overallPercent: number; minimumPercent: number; excusedInDenominator: boolean; subjects: SubjectStats[] }
interface Correction { id: string; studentName: string; sessionLabel: string; sessionDate: string; fromStatus: string; toStatus: string; reason: string; status: string; approvalRequestId: string | null; createdAt: string }
interface StaffDayRow { staffId: string; employeeNo: string; fullName: string; departmentName: string; status: string | null; checkIn: string | null; checkOut: string | null; source: string | null; remarks: string | null }

const DAYS = ["", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];
const MARKS = ["PRESENT", "ABSENT", "LATE", "EXCUSED"] as const;

function weekStart(iso: string) {
  const d = new Date(iso + "T00:00:00");
  const dow = (d.getDay() + 6) % 7;
  return addDays(iso, -dow);
}

// ------------------------------------------------------------------ my schedule

export function MySchedulePage() {
  const navigate = useNavigate();
  const [start, setStart] = useState(weekStart(todayIso()));
  const sessions = useQuery({
    queryKey: ["sessions", "mine", start],
    queryFn: () => get<SessionView[]>("/api/v1/sessions", { mine: true, from: start, to: addDays(start, 5) }),
  });
  const pending = useQuery({ queryKey: ["attendance-pending"], queryFn: () => get<SessionView[]>("/api/v1/attendance/pending") });
  const days = [0, 1, 2, 3, 4, 5].map((i) => addDays(start, i));
  return (
    <>
      <PageHeader title="My classes" description="Your teaching sessions this week, including substitutions you accepted."
        actions={<>
          <Button size="sm" onClick={() => setStart(addDays(start, -7))}>← Previous week</Button>
          <Button size="sm" onClick={() => setStart(weekStart(todayIso()))}>This week</Button>
          <Button size="sm" onClick={() => setStart(addDays(start, 7))}>Next week →</Button>
          <Link className="btn btn-sm" to="/timetable/swaps">Swaps</Link>
          <ExtraClassButton />
        </>} />
      {(pending.data ?? []).length > 0 && (
        <Card title={<h3>Attendance to take <Badge tone="warning">{pending.data!.length}</Badge></h3>} bodyless>
          <DataTable rows={pending.data} rowKey={(r) => r.id} onRowClick={(r) => navigate(`/attendance/sessions/${r.id}`)} columns={[
            { key: "when", header: "When", render: (r) => `${fmtDate(r.sessionDate)} ${r.slotName}` },
            { key: "offeringLabel", header: "Class" },
            { key: "roomCode", header: "Room", render: (r) => r.roomCode ?? "—" },
            { key: "go", header: "", render: () => <Button size="sm" variant="primary">Take attendance</Button> },
          ]} />
        </Card>
      )}
      <Card title={`Week of ${fmtDate(start)}`}>
        {sessions.isLoading ? <Spinner /> : <ErrorBox error={sessions.error} />}
        {sessions.data && (sessions.data.length === 0 ? <EmptyState title="No classes this week" /> : (
          <div className="grid-3">
            {days.map((d) => {
              const list = sessions.data!.filter((s) => s.sessionDate === d);
              return (
                <div key={d}>
                  <h4>{new Date(d + "T00:00:00").toLocaleDateString(undefined, { weekday: "long", day: "numeric", month: "short" })}</h4>
                  {list.length === 0 ? <p className="muted small">No classes</p> : list.map((s) => (
                    <Link key={s.id} to={`/attendance/sessions/${s.id}`} className={`slot ${s.status === "CANCELLED" ? "cancelled" : s.substitution ? "substituted" : ""}`} style={{ display: "block" }}>
                      <strong>{s.slotName} · {fmtTime(s.startAt)}</strong> {s.roomCode && <span className="muted">{s.roomCode}</span>}
                      <div>{s.offeringLabel}</div>
                      <div className="small">
                        {s.substitution && <Badge tone="warning">Substitution for {s.scheduledStaffName}</Badge>}{" "}
                        <StatusBadge status={s.status === "CANCELLED" ? "CANCELLED" : s.attendanceStatus} />
                      </div>
                    </Link>
                  ))}
                </div>
              );
            })}
          </div>
        ))}
      </Card>
    </>
  );
}

// ------------------------------------------------------------------ attendance sheet

export function AttendanceSheetPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const toast = useToast();
  const sheet = useQuery({ queryKey: ["attendance-sheet", id], queryFn: () => get<Sheet>(`/api/v1/attendance/sessions/${id}`) });
  const [marks, setMarks] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [correcting, setCorrecting] = useState<SheetRow | null>(null);
  if (sheet.isLoading) return <Spinner />;
  if (sheet.error) return <ErrorBox error={sheet.error} retry={sheet.refetch} />;
  const sh = sheet.data!;
  const s = sh.session;
  const value = (r: SheetRow) => marks[r.studentId] ?? r.status ?? (r.onApprovedLeave ? "EXCUSED" : "PRESENT");
  const counts = MARKS.map((m) => [m, sh.rows.filter((r) => value(r) === m).length] as const);
  const submit = async () => {
    setBusy(true);
    setError(null);
    try {
      await post(`/api/v1/attendance/sessions/${id}`, { marks: sh.rows.map((r) => ({ studentId: r.studentId, status: value(r) })) });
      toast("success", "Attendance submitted");
      setMarks({});
      qc.invalidateQueries({ queryKey: ["attendance-sheet", id] });
      qc.invalidateQueries({ queryKey: ["attendance-pending"] });
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  };
  return (
    <>
      <PageHeader title={s.offeringLabel} crumbs={<Link to="/classes">My classes</Link>}
        description={<>{fmtDate(s.sessionDate)} · {s.slotName} {fmtTime(s.startAt)}–{fmtTime(s.endAt)} · {s.roomCode ?? "No room"} · <StatusBadge status={s.attendanceStatus} /></>}
        actions={<>
          <SessionChangeActions session={s} onChanged={() => qc.invalidateQueries({ queryKey: ["attendance-sheet", id] })} />
          {sh.canMark && <Button variant="primary" loading={busy} onClick={submit}>Submit attendance</Button>}
        </>} />
      {s.substitution && <div className="alert alert-warning">You are substituting for {s.scheduledStaffName}. Your marking access lasts only for this session.</div>}
      {sh.message && <div className="alert alert-info">{sh.message}</div>}
      {sh.lockAt && sh.canMark && <p className="muted">Attendance locks at {fmtDateTime(sh.lockAt)}; after that changes need an approved correction.</p>}
      <ErrorBox error={error} />
      <Card title={<h3>Roster ({sh.rows.length}) <span className="muted small">{counts.map(([m, n]) => `${humanize(m)} ${n}`).join(" · ")}</span></h3>}
        actions={sh.canMark && <Button size="sm" onClick={() => setMarks(Object.fromEntries(sh.rows.map((r) => [r.studentId, "PRESENT"])))}>Mark all present</Button>} bodyless>
        {sh.rows.length === 0 ? <EmptyState title="No students enrolled in this section on this date" /> : sh.rows.map((r) => (
          <div className="att-row" key={r.studentId}>
            <div>
              <strong>{r.rollNo}</strong> {r.fullName}
              {r.onApprovedLeave && <> <Badge tone="info">On approved leave</Badge></>}
              {r.originalStatus && r.originalStatus !== r.status && <span className="muted small"> (originally {humanize(r.originalStatus)})</span>}
              {r.correctionPending && <> <Badge tone="warning">Correction pending</Badge></>}
            </div>
            {sh.canMark ? (
              <div className="seg" role="group" aria-label={`Attendance for ${r.fullName}`}>
                {MARKS.map((m) => <button key={m} type="button" aria-pressed={value(r) === m} onClick={() => setMarks({ ...marks, [r.studentId]: m })}>{humanize(m)}</button>)}
              </div>
            ) : (
              <div className="row">
                <StatusBadge status={r.status} />
                {sh.canRequestCorrection && r.recordId && !r.correctionPending && <Button size="sm" onClick={() => setCorrecting(r)}>Request correction</Button>}
              </div>
            )}
          </div>
        ))}
      </Card>
      <FormDialog title={`Correct attendance — ${correcting?.fullName ?? ""}`} open={!!correcting} onClose={() => setCorrecting(null)} submitLabel="Request correction"
        intro={<p>The original value is kept. The change applies only after approval.</p>}
        fields={[
          { name: "toStatus", label: "Change to", type: "select", required: true, options: MARKS.filter((m) => m !== correcting?.status) as unknown as string[] },
          { name: "reason", label: "Reason", type: "textarea", required: true, span: 2 },
        ]}
        onSubmit={async (v) => {
          await post("/api/v1/attendance/corrections", { recordId: correcting!.recordId, ...v });
          toast("success", "Correction requested");
          qc.invalidateQueries({ queryKey: ["attendance-sheet", id] });
        }} />
    </>
  );
}

export function MyCorrectionsPage() {
  const navigate = useNavigate();
  const q = useQuery({ queryKey: ["corrections-mine"], queryFn: () => get<Correction[]>("/api/v1/attendance/corrections/mine") });
  return (
    <>
      <PageHeader title="Attendance corrections" description="Corrections you requested and their approval status." />
      <Card bodyless>
        <DataTable rows={q.data} loading={q.isLoading} error={q.error} rowKey={(r) => r.id}
          onRowClick={(r) => r.approvalRequestId && navigate(`/requests/${r.approvalRequestId}`)}
          empty={<EmptyState title="No corrections requested" />}
          columns={[
            { key: "sessionDate", header: "Class", render: (r) => `${fmtDate(r.sessionDate)} ${r.sessionLabel}` },
            { key: "studentName", header: "Student" },
            { key: "change", header: "Change", render: (r) => `${humanize(r.fromStatus)} → ${humanize(r.toStatus)}` },
            { key: "reason", header: "Reason" },
            { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
          ]} />
      </Card>
    </>
  );
}

// ------------------------------------------------------------------ student attendance (student, guardian, staff)

export function StudentAttendanceView({ studentId }: { studentId: string }) {
  const q = useQuery({ queryKey: ["student-attendance", studentId], queryFn: () => get<StudentAttendance>(`/api/v1/attendance/students/${studentId}`) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} />;
  const a = q.data!;
  const short = a.overallPercent < a.minimumPercent;
  return (
    <Card title={<h3>Attendance <Badge tone={short ? "danger" : "success"}>{fmtNumber(a.overallPercent, 1)}%</Badge></h3>} bodyless>
      <div className="card-body">
        <p className={short ? "" : "muted"}>
          {short ? `Below the ${a.minimumPercent}% minimum required for exam eligibility.` : `Minimum required: ${a.minimumPercent}%.`}{" "}
          Cancelled classes are never counted{a.excusedInDenominator ? "" : "; excused absences are excluded from the total"}.
        </p>
      </div>
      <DataTable rows={a.subjects} rowKey={(r) => r.offeringId} empty={<div className="card-body muted">No classes conducted yet.</div>} columns={[
        { key: "subject", header: "Subject" },
        { key: "conducted", header: "Conducted" },
        { key: "present", header: "Present" },
        { key: "late", header: "Late" },
        { key: "absent", header: "Absent" },
        { key: "excused", header: "Excused" },
        { key: "percent", header: "%", render: (r) => <Badge tone={r.shortage ? "danger" : "success"}>{fmtNumber(r.percent, 1)}</Badge> },
      ]} />
    </Card>
  );
}

export function MyAttendancePage() {
  const { me } = useAuth();
  const studentId = me?.links?.studentId as string | undefined;
  return (
    <>
      <PageHeader title="My attendance" />
      {studentId ? <StudentAttendanceView studentId={studentId} /> : <EmptyState title="No student record is linked to your account" />}
    </>
  );
}

// ------------------------------------------------------------------ timetables

export function TimetablePage() {
  const { can } = useAuth();
  const qc = useQueryClient();
  const toast = useToast();
  const terms = useOptions({ endpoint: "/api/v1/college/terms", label: "name" });
  const sections = useOptions({ endpoint: "/api/v1/college/sections", label: (r: any) => r.label ?? `${r.batchName ?? ""} ${r.name}` });
  const [termId, setTermId] = useState("");
  const [sectionId, setSectionId] = useState("");
  const [editingId, setEditingId] = useState<string | null>(null);
  const [cell, setCell] = useState<{ day: number; slot: Slot; entry?: Entry } | null>(null);
  const [creating, setCreating] = useState(false);
  const term = termId || terms[0]?.value || "";
  const slots = useQuery({ queryKey: ["tt-slots"], queryFn: () => get<Slot[]>("/api/v1/timetables/slots") });
  const versions = useQuery({ queryKey: ["tt-versions", term, sectionId], queryFn: () => get<Version[]>("/api/v1/timetables", { termId: term, sectionId }), enabled: !!term && !!sectionId });
  const published = versions.data?.find((v) => v.status === "PUBLISHED");
  const draft = versions.data?.find((v) => v.status === "DRAFT");
  const shownId = editingId ?? published?.id ?? draft?.id ?? null;
  const detail = useQuery({ queryKey: ["tt-detail", shownId], queryFn: () => get<VersionDetail>(`/api/v1/timetables/${shownId}`), enabled: !!shownId });
  const offerings = useQuery({ queryKey: ["offerings", term, sectionId], queryFn: () => get<any[]>("/api/v1/offerings", { termId: term, sectionId }), enabled: !!term && !!sectionId });
  const rooms = useOptions({ endpoint: "/api/v1/college/rooms", label: (r: any) => `${r.code} ${r.name}` });
  const classSlots = (slots.data ?? []).filter((s) => s.slotType === "CLASS");
  const d = detail.data;
  const isDraft = d?.version.status === "DRAFT";
  const refresh = () => {
    qc.invalidateQueries({ queryKey: ["tt-versions"] });
    qc.invalidateQueries({ queryKey: ["tt-detail"] });
  };
  return (
    <>
      <PageHeader title="Timetables" description="Weekly class timetable per section. Edit a draft, check conflicts, then publish to generate class sessions."
        actions={can("timetable.manage") && sectionId && (
          <Button onClick={() => setCreating(true)} disabled={!!draft}>{draft ? "Draft in progress" : "New draft version"}</Button>
        )} />
      <Card>
        <div className="row wrap">
          <label className="field">Term
            <select className="input" value={term} onChange={(e) => { setTermId(e.target.value); setEditingId(null); }}>
              {terms.map((t) => <option key={t.value} value={t.value}>{t.label}</option>)}
            </select>
          </label>
          <label className="field">Section
            <select className="input" value={sectionId} onChange={(e) => { setSectionId(e.target.value); setEditingId(null); }}>
              <option value="">Select a section…</option>
              {sections.map((s) => <option key={s.value} value={s.value}>{s.label}</option>)}
            </select>
          </label>
          {(versions.data ?? []).length > 0 && (
            <label className="field">Version
              <select className="input" value={shownId ?? ""} onChange={(e) => setEditingId(e.target.value)}>
                {versions.data!.map((v) => <option key={v.id} value={v.id}>v{v.versionNo} · {humanize(v.status)}</option>)}
              </select>
            </label>
          )}
        </div>
      </Card>
      {!sectionId ? <EmptyState title="Choose a section to view its timetable" /> : !shownId ? (
        <EmptyState title="No timetable yet" action={can("timetable.manage") && <Button onClick={() => setCreating(true)}>Create draft</Button>} />
      ) : detail.isLoading ? <Spinner /> : d && (
        <Card title={<h3>v{d.version.versionNo} <StatusBadge status={d.version.status} /> <span className="muted small">effective {fmtDate(d.version.effectiveFrom)}</span></h3>}
          actions={isDraft && d.canManage && <>
            <ConfirmButton label="Discard draft" variant="danger" title="Discard this draft?" onConfirm={async () => { await del(`/api/v1/timetables/${d.version.id}`); setEditingId(null); refresh(); }} />
            <ConfirmButton label="Publish" variant="primary" title="Publish timetable" confirmLabel="Publish"
              message="Publishing replaces the current timetable from its effective date and regenerates future class sessions that have no attendance, substitutions or swaps."
              disabled={d.conflicts.length > 0}
              onConfirm={async () => { await post(`/api/v1/timetables/${d.version.id}/publish`); toast("success", "Timetable published"); setEditingId(null); refresh(); }} />
          </>}>
          {d.conflicts.length > 0 && <div className="alert alert-danger" role="alert"><strong>{d.conflicts.length} conflict(s):</strong><ul>{d.conflicts.map((c, i) => <li key={i}>{DAYS[c.dayOfWeek]} — {c.detail}</li>)}</ul></div>}
          {isDraft && d.canManage && <p className="muted small">Click a cell to assign a class. Faculty and room clashes with other published timetables are checked as you go.</p>}
          <div className="tt-grid" role="table" aria-label="Weekly timetable">
            <div className="head" role="columnheader">Period</div>
            {DAYS.slice(1).map((day) => <div key={day} className="head" role="columnheader">{day}</div>)}
            {classSlots.map((slot) => (
              <TimetableRow key={slot.id} slot={slot} entries={d.entries} editable={isDraft && d.canManage} onCell={(day, entry) => setCell({ day, slot, entry })} />
            ))}
          </div>
        </Card>
      )}
      <FormDialog title="New timetable draft" open={creating} onClose={() => setCreating(false)}
        fields={[
          { name: "effectiveFrom", label: "Effective from", type: "date", required: true },
          { name: "copyFromPublished", label: "Start from the published timetable", type: "checkbox" },
          { name: "note", label: "Note", span: 2 },
        ]}
        initial={{ effectiveFrom: todayIso(), copyFromPublished: !!published }}
        onSubmit={async (v) => {
          const r = await post<VersionDetail>("/api/v1/timetables", { ...v, termId: term, sectionId });
          setEditingId(r.version.id);
          refresh();
        }} />
      <FormDialog title={cell ? `${DAYS[cell.day]} ${cell.slot.name} (${cell.slot.startTime.slice(0, 5)})` : ""} open={!!cell} onClose={() => setCell(null)}
        fields={[
          { name: "offeringId", label: "Class", type: "select", required: true, options: (offerings.data ?? []).map((o) => ({ value: o.id, label: `${o.subjectCode} ${o.subjectName} — ${o.staffName}` })) },
          { name: "roomId", label: "Room", type: "select", options: rooms },
        ]}
        initial={{ offeringId: cell?.entry?.offeringId, roomId: cell?.entry?.roomId }}
        intro={cell?.entry && <div className="row"><ConfirmButton size="sm" variant="danger" label="Clear this cell" title="Remove class from this period" onConfirm={async () => {
          await del(`/api/v1/timetables/${shownId}/entries/${cell.entry!.id}`); setCell(null); refresh();
        }} /></div>}
        onSubmit={async (v) => {
          await put(`/api/v1/timetables/${shownId}/entries`, { dayOfWeek: cell!.day, slotId: cell!.slot.id, ...v });
          refresh();
        }} />
    </>
  );
}

function TimetableRow({ slot, entries, editable, onCell }: { slot: Slot; entries: Entry[]; editable: boolean; onCell: (day: number, e?: Entry) => void }) {
  return (
    <>
      <div className="head" role="rowheader">{slot.name}<div className="muted small">{slot.startTime.slice(0, 5)}–{slot.endTime.slice(0, 5)}</div></div>
      {[1, 2, 3, 4, 5, 6].map((day) => {
        const e = entries.find((x) => x.dayOfWeek === day && x.slotId === slot.id);
        const content = e ? <div className="slot"><strong>{e.offeringLabel.split(" — ")[0]}</strong><div className="small">{e.staffName}{e.roomCode ? ` · ${e.roomCode}` : ""}</div></div> : null;
        return (
          <div key={day} role="cell">
            {editable ? <button className="cell" aria-label={`${DAYS[day]} ${slot.name}${e ? ": " + e.offeringLabel : ": empty"}`} onClick={() => onCell(day, e)}>{content ?? <span className="muted small">+ Add</span>}</button> : content}
          </div>
        );
      })}
    </>
  );
}

// ------------------------------------------------------------------ subjects and offerings

export function SubjectsPage() {
  return <CrudPage config={{
    title: "Subjects", description: "Subjects taught by each department.", endpoint: "/api/v1/subjects",
    itemEndpoint: (r: any) => `/api/v1/subjects/${r.id}`, createPerm: "timetable.manage", editPerm: "timetable.manage",
    filters: [{ name: "departmentId", label: "Department", type: "select", optionsFrom: { endpoint: "/api/v1/departments", label: "name" } }],
    columns: [
      { key: "code", header: "Code" }, { key: "name", header: "Name" }, { key: "departmentName", header: "Department" },
      { key: "credits", header: "Credits" }, { key: "subjectType", header: "Type", render: (r: any) => humanize(r.subjectType) },
      { key: "weeklyHours", header: "Hours/week" }, { key: "active", header: "Status", render: (r: any) => <StatusBadge status={r.active ? "ACTIVE" : "CLOSED"} /> },
    ],
    fields: [
      { name: "departmentId", label: "Department", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/departments", label: "name" } },
      { name: "code", label: "Code", required: true }, { name: "name", label: "Name", required: true, span: 2 },
      { name: "credits", label: "Credits", type: "number", required: true, min: 0, max: 40, step: 0.5 },
      { name: "subjectType", label: "Type", type: "select", required: true, options: ["THEORY", "LAB", "PROJECT", "ELECTIVE"] },
      { name: "weeklyHours", label: "Hours per week", type: "number", min: 0, max: 20 },
      { name: "active", label: "Active", type: "checkbox" },
    ],
    defaultValues: { subjectType: "THEORY", credits: 3, weeklyHours: 3, active: true },
  }} />;
}

export function OfferingsPage() {
  const terms = useQuery({ queryKey: ["terms"], queryFn: () => get<any[]>("/api/v1/college/terms") });
  if (terms.isLoading) return <Spinner />;
  const active = (terms.data ?? []).find((t) => t.status === "ACTIVE") ?? terms.data?.[0];
  if (!active) return <EmptyState title="Create a term first" />;
  return <CrudPage config={{
    baseQuery: { termId: active.id },
    title: "Class allocations", description: "Which faculty member teaches each subject to each section in a term. Workload limits are checked.",
    endpoint: "/api/v1/offerings", itemEndpoint: (r: any) => `/api/v1/offerings/${r.id}`, createPerm: "timetable.manage", editPerm: "timetable.manage",
    filters: [
      { name: "termId", label: "Term", type: "select", optionsFrom: { endpoint: "/api/v1/college/terms", label: "name" } },
      { name: "sectionId", label: "Section", type: "select", optionsFrom: { endpoint: "/api/v1/college/sections", label: (r: any) => r.label ?? `${r.batchName ?? ""} ${r.name}` } },
    ],
    columns: [
      { key: "subjectCode", header: "Subject", render: (r: any) => `${r.subjectCode} ${r.subjectName}` },
      { key: "sectionName", header: "Section" }, { key: "staffName", header: "Faculty" }, { key: "termName", header: "Term" },
      { key: "weeklyHours", header: "Hours/week" }, { key: "status", header: "Status", render: (r: any) => <StatusBadge status={r.status} /> },
    ],
    fields: [
      { name: "termId", label: "Term", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/college/terms", label: "name" } },
      { name: "sectionId", label: "Section", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/college/sections", label: (r: any) => r.label ?? `${r.batchName ?? ""} ${r.name}` } },
      { name: "subjectId", label: "Subject", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/subjects", label: (r: any) => `${r.code} ${r.name}` } },
      { name: "staffId", label: "Faculty", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/staff", query: { staffType: "TEACHING", status: "ACTIVE", size: 200 }, label: (r: any) => `${r.fullName} (${r.departmentName})` } },
      { name: "elective", label: "Elective", type: "checkbox" },
      { name: "allowOverload", label: "Allow workload overload", type: "checkbox" },
      { name: "overloadReason", label: "Overload reason", hidden: (v) => !v.allowOverload, span: 2 },
    ],
  }} />;
}

// ------------------------------------------------------------------ staff daily attendance

export function StaffAttendancePage() {
  const qc = useQueryClient();
  const toast = useToast();
  const [day, setDay] = useState(todayIso());
  const [tab, setTab] = useState<"day" | "me">("day");
  const { can } = useAuth();
  const rows = useQuery({ queryKey: ["staff-att", day], queryFn: () => get<StaffDayRow[]>("/api/v1/attendance/staff", { day }), enabled: tab === "day" && can("attendance.staff_manage") });
  const mine = useQuery({ queryKey: ["staff-att-me"], queryFn: () => get<StaffDayRow[]>("/api/v1/attendance/staff/me", { from: addDays(todayIso(), -30), to: todayIso() }), enabled: tab === "me" });
  const [edits, setEdits] = useState<Record<string, string>>({});
  const list = useMemo(() => rows.data ?? [], [rows.data]);
  const canManage = can("attendance.staff_manage");
  return (
    <>
      <PageHeader title="Staff attendance" description="Daily attendance for teaching and non-teaching staff, entered here or imported from a biometric export."
        actions={<>
          {canManage && <BiometricImportButton onDone={() => qc.invalidateQueries({ queryKey: ["staff-att"] })} />}
          {tab === "day" && canManage && Object.keys(edits).length > 0 && (
          <Button variant="primary" onClick={async () => {
            try {
              await post("/api/v1/attendance/staff", { day, marks: Object.entries(edits).map(([staffId, status]) => ({ staffId, status })) });
              setEdits({});
              qc.invalidateQueries({ queryKey: ["staff-att"] });
              toast("success", "Saved");
            } catch (e) { toast("error", (e as Error).message); }
          }}>Save {Object.keys(edits).length} change(s)</Button>
          )}
        </>} />
      <Tabs value={canManage ? tab : "me"} onChange={setTab} tabs={[...(canManage ? [{ id: "day" as const, label: "By day" }] : []), { id: "me" as const, label: "My record" }]} />
      {tab === "day" && canManage ? (
        <Card title={<input type="date" className="input" aria-label="Day" value={day} onChange={(e) => { setDay(e.target.value); setEdits({}); }} />} bodyless>
          <DataTable rows={list} loading={rows.isLoading} error={rows.error} rowKey={(r) => r.staffId} columns={[
            { key: "employeeNo", header: "Emp no" }, { key: "fullName", header: "Name" }, { key: "departmentName", header: "Department" },
            { key: "status", header: "Status", render: (r) => (
              <select className="input input-sm" aria-label={`Status for ${r.fullName}`} value={edits[r.staffId] ?? r.status ?? ""} onChange={(e) => setEdits({ ...edits, [r.staffId]: e.target.value })}>
                <option value="">Not marked</option>
                {["PRESENT", "ABSENT", "LATE", "HALF_DAY", "ON_LEAVE", "ON_DUTY"].map((s) => <option key={s} value={s}>{humanize(s)}</option>)}
              </select>
            ) },
            { key: "check", header: "In / out", render: (r) => r.checkIn ? `${r.checkIn.slice(0, 5)} – ${r.checkOut?.slice(0, 5) ?? "…"}` : "—" },
            { key: "source", header: "Source", render: (r) => r.source ? humanize(r.source) : "—" },
          ]} />
        </Card>
      ) : (
        <Card bodyless>
          <DataTable rows={mine.data?.map((r, i) => ({ ...r, key: String(i) }))} loading={mine.isLoading} error={mine.error} rowKey={(r) => r.key} empty={<EmptyState title="No attendance recorded in the last 30 days" />} columns={[
            { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
            { key: "check", header: "In / out", render: (r) => r.checkIn ? `${r.checkIn.slice(0, 5)} – ${r.checkOut?.slice(0, 5) ?? "…"}` : "—" },
            { key: "remarks", header: "Day / remarks", render: (r) => r.remarks ?? "" },
          ]} />
        </Card>
      )}
    </>
  );
}

// ------------------------------------------------------------------ class changes: cancel, reschedule, extra, swaps

interface Swap {
  id: string; requesterStaffId: string; requesterName: string; counterpartStaffId: string; counterpartName: string;
  sessionA: SessionView; sessionB: SessionView; status: string; note: string | null; createdAt: string;
}

const sessionLabel = (s: SessionView) => `${fmtDate(s.sessionDate)} ${s.slotName} · ${s.offeringLabel.split(" — ")[0]}`;
const classSlotOptions = (slots?: Slot[]) =>
  (slots ?? []).filter((x) => x.slotType === "CLASS").map((x) => ({ value: x.id, label: `${x.name} ${x.startTime.slice(0, 5)}` }));
const roomLabel = (r: any) => `${r.code} ${r.name}`;

/** Cancel / reschedule (timetable managers) and offer a swap (the assigned teacher) for one upcoming class. */
function SessionChangeActions({ session, onChanged }: { session: SessionView; onChanged: () => void }) {
  const { can, me } = useAuth();
  const toast = useToast();
  const navigate = useNavigate();
  const [dialog, setDialog] = useState<null | "reschedule" | "swap">(null);
  const slots = useQuery({ queryKey: ["tt-slots"], queryFn: () => get<Slot[]>("/api/v1/timetables/slots"), enabled: dialog !== null });
  const others = useQuery({
    queryKey: ["swap-candidates", session.sectionId, session.sessionDate],
    queryFn: () => get<SessionView[]>("/api/v1/sessions", { sectionId: session.sectionId, from: todayIso(), to: addDays(session.sessionDate, 14) }),
    enabled: dialog === "swap",
  });
  const open = session.status === "SCHEDULED" && session.attendanceStatus === "NOT_TAKEN" && session.sessionDate >= todayIso();
  if (!open) return null;
  const mine = me?.links?.staffId === session.assignedStaffId;
  const manage = can("timetable.manage");
  return (
    <>
      {mine && <Button onClick={() => setDialog("swap")}>Offer swap</Button>}
      {manage && <Button onClick={() => setDialog("reschedule")}>Reschedule</Button>}
      {manage && <ConfirmButton label="Cancel class" variant="danger" title="Cancel this class" requireReason
        message="Students and the teacher are notified. Cancelled classes never count towards attendance."
        onConfirm={async (reason) => { await post(`/api/v1/sessions/${session.id}/cancel`, { reason }); toast("success", "Class cancelled"); onChanged(); }} />}
      <FormDialog title="Reschedule class" open={dialog === "reschedule"} onClose={() => setDialog(null)} submitLabel="Reschedule"
        intro={<p>Teacher, section and room availability are checked. The original class is kept as cancelled.</p>}
        fields={[
          { name: "date", label: "New date", type: "date", required: true },
          { name: "slotId", label: "Period", type: "select", required: true, options: classSlotOptions(slots.data) },
          { name: "roomId", label: "Room (blank keeps the current one)", type: "select", optionsFrom: { endpoint: "/api/v1/college/rooms", label: roomLabel } },
          { name: "reason", label: "Reason", type: "textarea", required: true, span: 2 },
        ]}
        initial={{ date: session.sessionDate, slotId: session.slotId }}
        onSubmit={async (v) => {
          const moved = await post<SessionView>(`/api/v1/sessions/${session.id}/reschedule`, v);
          toast("success", "Class rescheduled");
          navigate(`/attendance/sessions/${moved.id}`);
        }} />
      <FormDialog title="Offer a class swap" open={dialog === "swap"} onClose={() => setDialog(null)} submitLabel="Send request"
        intro={<p>The other teacher must accept. Swap {sessionLabel(session)} with:</p>}
        fields={[
          { name: "otherSessionId", label: "Their class", type: "select", required: true, span: 2,
            options: (others.data ?? []).filter((o) => o.assignedStaffId !== session.assignedStaffId && o.status === "SCHEDULED")
              .map((o) => ({ value: o.id, label: `${sessionLabel(o)} — ${o.assignedStaffName}` })) },
          { name: "note", label: "Note", type: "textarea", span: 2 },
        ]}
        onSubmit={async (v) => {
          await post("/api/v1/sessions/swaps", { mySessionId: session.id, ...v });
          toast("success", "Swap requested");
          navigate("/timetable/swaps");
        }} />
    </>
  );
}

function ExtraClassButton() {
  const { me } = useAuth();
  const toast = useToast();
  const qc = useQueryClient();
  const [open, setOpen] = useState(false);
  const staffId = me?.links?.staffId as string | undefined;
  const terms = useQuery({ queryKey: ["terms"], queryFn: () => get<any[]>("/api/v1/college/terms"), enabled: open });
  const term = (terms.data ?? []).find((t) => t.status === "ACTIVE");
  const offerings = useQuery({
    queryKey: ["my-offerings", term?.id], queryFn: () => get<any[]>("/api/v1/offerings", { termId: term.id, staffId }),
    enabled: open && !!term && !!staffId,
  });
  const slots = useQuery({ queryKey: ["tt-slots"], queryFn: () => get<Slot[]>("/api/v1/timetables/slots"), enabled: open });
  if (!staffId) return null;
  return (
    <>
      <Button size="sm" onClick={() => setOpen(true)}>Extra class</Button>
      <FormDialog title="Schedule an extra class" open={open} onClose={() => setOpen(false)} submitLabel="Schedule"
        fields={[
          { name: "offeringId", label: "Class", type: "select", required: true, span: 2,
            options: (offerings.data ?? []).map((o) => ({ value: o.id, label: `${o.subjectCode} ${o.subjectName} — ${o.sectionName}` })) },
          { name: "date", label: "Date", type: "date", required: true },
          { name: "slotId", label: "Period", type: "select", required: true, options: classSlotOptions(slots.data) },
          { name: "roomId", label: "Room", type: "select", optionsFrom: { endpoint: "/api/v1/college/rooms", label: roomLabel } },
        ]}
        initial={{ date: addDays(todayIso(), 1) }}
        onSubmit={async (v) => {
          await post("/api/v1/sessions/extra", v);
          toast("success", "Extra class scheduled");
          qc.invalidateQueries({ queryKey: ["sessions"] });
        }} />
    </>
  );
}

export function SwapsPage() {
  const { me } = useAuth();
  const qc = useQueryClient();
  const toast = useToast();
  const q = useQuery({ queryKey: ["swaps"], queryFn: () => get<Swap[]>("/api/v1/sessions/swaps") });
  const myStaff = me?.links?.staffId as string | undefined;
  const act = async (id: string, action: "accept" | "decline" | "cancel", msg: string) => {
    try {
      await post(`/api/v1/sessions/swaps/${id}/${action}`);
      toast("success", msg);
      qc.invalidateQueries({ queryKey: ["swaps"] });
      qc.invalidateQueries({ queryKey: ["sessions"] });
    } catch (e) {
      toast("error", (e as Error).message);
    }
  };
  return (
    <>
      <PageHeader title="Class swaps" crumbs={<Link to="/classes">My classes</Link>}
        description="Swap requests with other teachers. Offer a swap from one of your upcoming classes; the other teacher must accept." />
      <Card bodyless>
        <DataTable rows={q.data} loading={q.isLoading} error={q.error} rowKey={(r) => r.id} empty={<EmptyState title="No swap requests" />} columns={[
          { key: "createdAt", header: "Requested", render: (r) => fmtDateTime(r.createdAt) },
          { key: "who", header: "Between", render: (r) => `${r.requesterName} ↔ ${r.counterpartName}` },
          { key: "a", header: "Requester's class", render: (r) => sessionLabel(r.sessionA) },
          { key: "b", header: "Counterpart's class", render: (r) => sessionLabel(r.sessionB) },
          { key: "note", header: "Note", render: (r) => r.note ?? "" },
          { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
          { key: "act", header: "", render: (r) => r.status !== "PENDING" ? null : r.counterpartStaffId === myStaff ? (
            <div className="row">
              <Button size="sm" variant="primary" onClick={() => act(r.id, "accept", "Swap accepted")}>Accept</Button>
              <Button size="sm" onClick={() => act(r.id, "decline", "Swap declined")}>Decline</Button>
            </div>
          ) : r.requesterStaffId === myStaff ? <Button size="sm" onClick={() => act(r.id, "cancel", "Swap withdrawn")}>Withdraw</Button> : null },
        ]} />
      </Card>
    </>
  );
}

// ------------------------------------------------------------------ biometric import

interface ImportResult { imported: number; skipped: number; problems: string[] }

/** Parses "employeeNo,day,checkIn,checkOut" lines (header optional) and posts them to the import adapter. */
function BiometricImportButton({ onDone }: { onDone: () => void }) {
  const toast = useToast();
  const [open, setOpen] = useState(false);
  const [text, setText] = useState("");
  const [result, setResult] = useState<ImportResult | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const rows = text.split(/\r?\n/).map((l) => l.trim()).filter((l) => l && !/^employee/i.test(l)).map((l) => {
    const [employeeNo, day, checkIn, checkOut] = l.split(/[,;\t]/).map((x) => x.trim());
    return { employeeNo, day, checkIn: checkIn || undefined, checkOut: checkOut || undefined };
  });
  const run = async () => {
    setBusy(true);
    setError(null);
    try {
      const r = await post<ImportResult>("/api/v1/attendance/staff/import", { rows });
      setResult(r);
      toast("success", `Imported ${r.imported} row(s)`);
      onDone();
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  };
  return (
    <>
      <Button onClick={() => { setOpen(true); setResult(null); setError(null); }}>Import punches</Button>
      <Dialog title="Import biometric punches" open={open} onClose={() => setOpen(false)} wide footer={<>
        <Button onClick={() => setOpen(false)}>Close</Button>
        <Button variant="primary" loading={busy} disabled={rows.length === 0} onClick={run}>Import {rows.length} row(s)</Button>
      </>}>
        <p>Paste rows exported from the attendance device as <code>employeeNo,day,checkIn,checkOut</code> (day as YYYY-MM-DD, times as HH:MM), up to 5000 rows. Rows that cannot be matched are reported, not guessed.</p>
        <textarea className="textarea" rows={10} aria-label="Punch rows" value={text} onChange={(e) => setText(e.target.value)}
          placeholder="EMP00015,2026-11-27,09:02,17:05" style={{ fontFamily: "monospace" }} />
        <ErrorBox error={error} />
        {result && (
          <div className="alert alert-info">
            Imported {result.imported}, skipped {result.skipped}.
            {result.problems.length > 0 && <ul>{result.problems.slice(0, 20).map((p, i) => <li key={i}>{p}</li>)}</ul>}
          </div>
        )}
      </Dialog>
    </>
  );
}
