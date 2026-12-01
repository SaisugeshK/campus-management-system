import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router";
import { get, post, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Attachments } from "../../components/Attachments";
import { Badge, Button, Card, ConfirmButton, Details, Dialog, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { addDays, fmtDate, fmtDateTime, fmtNumber, humanize, todayIso } from "../../lib/format";

interface LeaveSummary {
  id: string; userId: string; requesterName: string; staffId: string | null; studentId: string | null; departmentName: string | null;
  leaveType: string; startDate: string; endDate: string; startHalf: string; endHalf: string; days: number; reason: string;
  emergency: boolean; status: string; coverageStatus: string | null; approvalRequestId: string | null; createdAt: string; version: number;
}
interface Coverage {
  id: string; sessionId: string; sessionDate: string; slotName: string; classLabel: string; sectionName: string;
  originalStaffId: string; originalStaffName: string; substituteStaffId: string | null; substituteName: string | null;
  status: string; offerExpiresAt: string | null; overrideReason: string | null; handoverNotes: string | null; sessionStatus: string; attendanceStatus: string;
}
interface LeaveDetail { leave: LeaveSummary; handoverNotes: string | null; cancelledReason: string | null; coverage: Coverage[]; allowedActions: string[]; canPlanCoverage: boolean }
interface Balance { leaveTypeId: string; code: string; name: string; entitled: number; used: number; pending: number; available: number }
interface LeaveType { id: string; code: string; name: string; appliesTo: string; allowHalfDay: boolean; requiresDocument: boolean; active: boolean }
interface Candidate { staffId: string; name: string; departmentName: string; sameDepartment: boolean; subjectMatch: boolean; eligible: boolean; sessionsThatDay: number; note: string | null }

const HALVES = [{ value: "FULL", label: "Full day" }, { value: "FIRST_HALF", label: "First half" }, { value: "SECOND_HALF", label: "Second half" }];

function period(l: LeaveSummary) {
  const half = (h: string) => (h && h !== "FULL" ? ` (${humanize(h).toLowerCase()})` : "");
  return l.startDate === l.endDate ? `${fmtDate(l.startDate)}${half(l.startHalf)}` : `${fmtDate(l.startDate)}${half(l.startHalf)} – ${fmtDate(l.endDate)}${half(l.endHalf)}`;
}

// ------------------------------------------------------------------ my leave

export function MyLeavePage() {
  const navigate = useNavigate();
  const toast = useToast();
  const qc = useQueryClient();
  const [applying, setApplying] = useState(false);
  const balances = useQuery({ queryKey: ["leave-balances"], queryFn: () => get<Balance[]>("/api/v1/leave/balances") });
  const mine = useQuery({ queryKey: ["leave-mine"], queryFn: () => get<LeaveSummary[]>("/api/v1/leave/mine") });
  const types = useQuery({ queryKey: ["leave-types"], queryFn: () => get<LeaveType[]>("/api/v1/leave/types") });
  const usable = new Set((balances.data ?? []).map((b) => b.leaveTypeId));
  return (
    <>
      <PageHeader title="My leave" description="Apply for leave and follow its approval and class coverage."
        actions={<Button variant="primary" onClick={() => setApplying(true)}>Apply for leave</Button>} />
      <Card title="Balances (current academic year)" bodyless>
        <DataTable rows={balances.data} loading={balances.isLoading} error={balances.error} rowKey={(r) => r.leaveTypeId} columns={[
          { key: "name", header: "Type" },
          { key: "entitled", header: "Entitled", render: (r) => fmtNumber(r.entitled, 1) },
          { key: "used", header: "Used", render: (r) => fmtNumber(r.used, 1) },
          { key: "pending", header: "Pending", render: (r) => fmtNumber(r.pending, 1) },
          { key: "available", header: "Available", render: (r) => <strong>{fmtNumber(r.available, 1)}</strong> },
        ]} />
      </Card>
      <Card title="Requests" bodyless>
        <DataTable rows={mine.data} loading={mine.isLoading} error={mine.error} rowKey={(r) => r.id} onRowClick={(r) => navigate(`/leave/${r.id}`)}
          empty={<EmptyState title="No leave requests yet" />}
          columns={[
            { key: "period", header: "Period", render: period },
            { key: "leaveType", header: "Type" },
            { key: "days", header: "Days", render: (r) => fmtNumber(r.days, 1) },
            { key: "status", header: "Decision", render: (r) => <>{r.emergency && <Badge tone="danger">Emergency</Badge>} <StatusBadge status={r.status} /></> },
            { key: "coverageStatus", header: "Class coverage", render: (r) => r.coverageStatus ? <StatusBadge status={r.coverageStatus} /> : "—" },
          ]} />
      </Card>
      <FormDialog title="Apply for leave" open={applying} onClose={() => setApplying(false)} wide submitLabel="Submit"
        intro={<p>Classes that fall in this period are identified automatically so your HOD can arrange substitutes.</p>}
        fields={[
          { name: "leaveTypeId", label: "Leave type", type: "select", required: true,
            options: (types.data ?? []).filter((t) => t.active && (usable.size === 0 || usable.has(t.id))).map((t) => ({ value: t.id, label: t.name })) },
          { name: "emergency", label: "Emergency (may be approved before all classes are covered)", type: "checkbox" },
          { name: "startDate", label: "From", type: "date", required: true },
          { name: "startHalf", label: "From — part of day", type: "select", options: HALVES },
          { name: "endDate", label: "To", type: "date", required: true },
          { name: "endHalf", label: "To — part of day", type: "select", options: HALVES },
          { name: "reason", label: "Reason", type: "textarea", required: true, span: 2 },
          { name: "handoverNotes", label: "Handover notes for substitutes", type: "textarea", span: 2 },
        ]}
        initial={{ startDate: addDays(todayIso(), 1), endDate: addDays(todayIso(), 1), startHalf: "FULL", endHalf: "FULL" }}
        onSubmit={async (v) => {
          const d = await post<LeaveDetail>("/api/v1/leave", v);
          toast("success", d.coverage.length ? `Submitted — ${d.coverage.length} class(es) need cover` : "Submitted");
          qc.invalidateQueries({ queryKey: ["leave-mine"] });
          qc.invalidateQueries({ queryKey: ["leave-balances"] });
          navigate(`/leave/${d.leave.id}`);
        }} />
    </>
  );
}

// ------------------------------------------------------------------ leave detail with coverage planning

export function LeaveDetailPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const toast = useToast();
  const [planning, setPlanning] = useState<Coverage | null>(null);
  const [handover, setHandover] = useState(false);
  const q = useQuery({ queryKey: ["leave", id], queryFn: () => get<LeaveDetail>(`/api/v1/leave/${id}`) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const d = q.data!;
  const l = d.leave;
  const refresh = () => qc.invalidateQueries({ queryKey: ["leave", id] });
  const uncovered = d.coverage.filter((c) => c.status === "UNCOVERED").length;
  return (
    <>
      <PageHeader title={`${l.leaveType} — ${l.requesterName}`} crumbs={<Link to="/leave">Leave</Link>} description={period(l)}
        actions={<>
          {l.approvalRequestId && <Link className="btn" to={`/requests/${l.approvalRequestId}`}>Approval</Link>}
          {d.allowedActions.includes("HANDOVER") && <Button onClick={() => setHandover(true)}>Handover notes</Button>}
          {d.allowedActions.includes("CANCEL") && <ConfirmButton label="Cancel leave" variant="danger" title="Cancel this leave?" requireReason
            message="Substitutes and the timetable are updated; history is kept."
            onConfirm={async (r) => { await post(`/api/v1/leave/${id}/cancel`, { reason: r }); toast("success", "Leave cancelled"); refresh(); }} />}
        </>} />
      {uncovered > 0 && l.status === "PENDING" && !l.emergency && (
        <div className="alert alert-warning">{uncovered} class(es) still need a substitute. Elective leave can be finally approved only once classes are covered.</div>
      )}
      {uncovered > 0 && l.emergency && <div className="alert alert-danger">Emergency leave: {uncovered} class(es) are uncovered.</div>}
      <div className="grid-2">
        <Card title="Request">
          <Details items={[
            ["Decision", <StatusBadge status={l.status} />],
            ["Coverage", l.coverageStatus ? <StatusBadge status={l.coverageStatus} /> : "No classes affected"],
            ["Days", fmtNumber(l.days, 1)],
            ["Department", l.departmentName ?? "—"],
            ["Reason", l.reason],
            ["Handover notes", d.handoverNotes ?? "—"],
            ...(d.cancelledReason ? [["Cancellation reason", d.cancelledReason] as [string, string]] : []),
          ]} />
        </Card>
        <Card title="Supporting documents">
          <Attachments entityType="LeaveRequest" entityId={l.id} canUpload={["PENDING", "RETURNED", "APPROVED"].includes(l.status)} />
        </Card>
      </div>
      <Card title={`Affected classes (${d.coverage.length})`} bodyless>
        <DataTable rows={d.coverage} rowKey={(r) => r.id} empty={<div className="card-body muted">No teaching sessions fall in this period.</div>} columns={[
          { key: "when", header: "When", render: (r) => `${fmtDate(r.sessionDate)} ${r.slotName}` },
          { key: "classLabel", header: "Class" },
          { key: "substituteName", header: "Substitute", render: (r) => r.substituteName ?? "—" },
          { key: "status", header: "Status", render: (r) => <>
            <StatusBadge status={r.status} />
            {r.status === "OFFERED" && r.offerExpiresAt && <span className="muted small"> until {fmtDateTime(r.offerExpiresAt)}</span>}
            {r.overrideReason && <Badge tone="warning">Override</Badge>}
          </> },
          { key: "plan", header: "", render: (r) => d.canPlanCoverage && ["UNCOVERED", "DECLINED", "EXPIRED"].includes(r.status) && r.sessionStatus !== "CANCELLED"
            ? <Button size="sm" variant="primary" onClick={() => setPlanning(r)}>Find substitute</Button> : null },
        ]} />
      </Card>
      {planning && <SubstituteDialog coverage={planning} defaultNotes={d.handoverNotes} onClose={() => setPlanning(null)} onDone={() => { setPlanning(null); refresh(); }} />}
      <FormDialog title="Handover notes" open={handover} onClose={() => setHandover(false)} wide
        fields={[{ name: "handoverNotes", label: "Notes for substitutes", type: "textarea", span: 2 }]}
        initial={{ handoverNotes: d.handoverNotes ?? "" }}
        onSubmit={async (v) => { await put(`/api/v1/leave/${id}/handover`, v); toast("success", "Saved"); refresh(); }} />
    </>
  );
}

function SubstituteDialog({ coverage, defaultNotes, onClose, onDone }: { coverage: Coverage; defaultNotes: string | null; onClose: () => void; onDone: () => void }) {
  const { can } = useAuth();
  const toast = useToast();
  const [wide, setWide] = useState(false);
  const [choice, setChoice] = useState<Candidate | null>(null);
  const [reason, setReason] = useState("");
  const [notes, setNotes] = useState(coverage.handoverNotes ?? defaultNotes ?? "");
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const list = useQuery({ queryKey: ["candidates", coverage.id, wide], queryFn: () => get<Candidate[]>(`/api/v1/coverage/${coverage.id}/candidates`, { includeOtherDepartments: wide }) });
  // Same rule as the server: only candidates outside the eligible pool (other department, never taught the subject) need an override.
  const needsOverride = !!choice && !choice.eligible;
  return (
    <Dialog title={`Substitute for ${fmtDate(coverage.sessionDate)} ${coverage.slotName}`} open onClose={onClose} wide footer={<>
      <Button onClick={onClose}>Close</Button>
      <Button variant="primary" loading={busy} disabled={!choice || (!!needsOverride && !reason.trim())} onClick={async () => {
        setBusy(true);
        setError(null);
        try {
          await post(`/api/v1/coverage/${coverage.id}/offer`, { substituteStaffId: choice!.staffId, overrideReason: reason || undefined, handoverNotes: notes || undefined });
          toast("success", `Offer sent to ${choice!.name}`);
          onDone();
        } catch (e) {
          setError(e);
        } finally {
          setBusy(false);
        }
      }}>Send offer</Button>
    </>}>
      <p>{coverage.classLabel} — originally {coverage.originalStaffName}.</p>
      <label className="row"><input type="checkbox" checked={wide} onChange={(e) => setWide(e.target.checked)} /> Include other departments</label>
      {list.isLoading ? <Spinner /> : <ErrorBox error={list.error} />}
      {list.data && (list.data.length === 0 ? <EmptyState title="No candidates found" /> : (
        <ul className="list" role="listbox" aria-label="Candidates">
          {list.data.map((c) => (
            <li key={c.staffId}>
              <button className={`list-item ${choice?.staffId === c.staffId ? "selected" : ""}`} role="option" aria-selected={choice?.staffId === c.staffId}
                disabled={!c.eligible && !can("coverage.override")} onClick={() => setChoice(c)}>
                <strong>{c.name}</strong> <span className="muted">{c.departmentName} · {c.sessionsThatDay} class(es) that day</span>{" "}
                {c.subjectMatch && <Badge tone="success">Teaches subject</Badge>}{" "}
                {!c.eligible && <Badge tone="danger">{c.note ?? "Not eligible"}</Badge>}
              </button>
            </li>
          ))}
        </ul>
      ))}
      {needsOverride && (
        <div className="field">
          <label htmlFor="override">Override reason (required)</label>
          <textarea id="override" className="textarea" value={reason} onChange={(e) => setReason(e.target.value)} />
        </div>
      )}
      <div className="field">
        <label htmlFor="handover">Handover notes</label>
        <textarea id="handover" className="textarea" value={notes} onChange={(e) => setNotes(e.target.value)} />
      </div>
      <ErrorBox error={error} />
    </Dialog>
  );
}

// ------------------------------------------------------------------ department coverage board (HOD)

export function CoverageBoardPage() {
  const navigate = useNavigate();
  const { can } = useAuth();
  // Leave approvers without coverage.manage (HR, principal) see only the leave list; planning cover is the department's job.
  const plansCover = can("coverage.manage");
  const [tab, setTab] = useState<"coverage" | "leave">(plansCover ? "coverage" : "leave");
  const [from, setFrom] = useState(todayIso());
  const open = useQuery({ queryKey: ["coverage-open", from], queryFn: () => get<(Coverage & { leaveRequestId?: string })[]>("/api/v1/coverage", { from, to: addDays(from, 14) }), enabled: tab === "coverage" });
  const leave = useQuery({ queryKey: ["leave-search"], queryFn: () => get<LeaveSummary[]>("/api/v1/leave", { from: addDays(todayIso(), -30), to: addDays(todayIso(), 60) }), enabled: tab === "leave" });
  return (
    <>
      <PageHeader title="Leave & coverage" description="Department leave and classes that still need a substitute." />
      {plansCover && <Tabs value={tab} onChange={setTab} tabs={[{ id: "coverage", label: "Classes needing cover" }, { id: "leave", label: "Leave requests" }]} />}
      {tab === "coverage" ? (
        <Card title={<input type="date" className="input" aria-label="From date" value={from} onChange={(e) => setFrom(e.target.value)} />} bodyless>
          <DataTable rows={open.data} loading={open.isLoading} error={open.error} rowKey={(r) => r.id}
            onRowClick={(r) => r.leaveRequestId && navigate(`/leave/${r.leaveRequestId}`)}
            empty={<EmptyState title="Every class in the next two weeks is covered" />}
            columns={[
              { key: "when", header: "When", render: (r) => `${fmtDate(r.sessionDate)} ${r.slotName}` },
              { key: "classLabel", header: "Class" },
              { key: "originalStaffName", header: "Absent" },
              { key: "substituteName", header: "Offered to", render: (r) => r.substituteName ?? "—" },
              { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
            ]} />
        </Card>
      ) : (
        <Card bodyless>
          <DataTable rows={leave.data} loading={leave.isLoading} error={leave.error} rowKey={(r) => r.id} onRowClick={(r) => navigate(`/leave/${r.id}`)}
            empty={<EmptyState title="No leave requests in this period" />}
            columns={[
              { key: "requesterName", header: "Who" },
              { key: "period", header: "Period", render: period },
              { key: "leaveType", header: "Type" },
              { key: "status", header: "Decision", render: (r) => <StatusBadge status={r.status} /> },
              { key: "coverageStatus", header: "Coverage", render: (r) => r.coverageStatus ? <StatusBadge status={r.coverageStatus} /> : "—" },
            ]} />
        </Card>
      )}
    </>
  );
}

// ------------------------------------------------------------------ my substitutions

export function MySubstitutionsPage() {
  const qc = useQueryClient();
  const toast = useToast();
  const q = useQuery({ queryKey: ["coverage-mine"], queryFn: () => get<Coverage[]>("/api/v1/coverage/mine") });
  const refresh = () => { qc.invalidateQueries({ queryKey: ["coverage-mine"] }); qc.invalidateQueries({ queryKey: ["dashboard"] }); };
  return (
    <>
      <PageHeader title="Substitutions" description="Classes you have been asked to cover. Acknowledge to take the class; your attendance access lasts for that session only." />
      <Card bodyless>
        <DataTable rows={q.data} loading={q.isLoading} error={q.error} rowKey={(r) => r.id} empty={<EmptyState title="No substitution requests" />} columns={[
          { key: "when", header: "When", render: (r) => `${fmtDate(r.sessionDate)} ${r.slotName}` },
          { key: "classLabel", header: "Class" },
          { key: "originalStaffName", header: "Covering for" },
          { key: "handoverNotes", header: "Handover", render: (r) => r.handoverNotes ?? "—" },
          { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
          { key: "act", header: "", render: (r) => r.status === "OFFERED" ? (
            <div className="row">
              <Button size="sm" variant="primary" onClick={async () => {
                try { await post(`/api/v1/coverage/${r.id}/acknowledge`, {}); toast("success", "Substitution accepted"); refresh(); } catch (e) { toast("error", (e as Error).message); }
              }}>Accept</Button>
              <ConfirmButton size="sm" label="Decline" title="Decline substitution" requireReason onConfirm={async (reason) => {
                await post(`/api/v1/coverage/${r.id}/decline`, { reason }); toast("success", "Declined"); refresh();
              }} />
            </div>
          ) : r.status === "ACCEPTED" ? <Link className="btn btn-sm" to={`/attendance/sessions/${r.sessionId}`}>Attendance</Link> : null },
        ]} />
      </Card>
    </>
  );
}
