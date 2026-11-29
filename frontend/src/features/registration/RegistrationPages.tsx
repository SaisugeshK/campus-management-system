import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { del, get, post, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Badge, Button, Card, ConfirmButton, Dialog, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDateTime, fmtNumber, humanize } from "../../lib/format";

interface Prerequisite { subjectId: string; code: string; satisfied: boolean }
interface SubjectOption {
  subjectId: string; code: string; name: string; category: string; credits: number; electiveGroup: string | null; offeringId: string | null;
  capacity: number | null; taken: number; prerequisites: Prerequisite[]; prerequisitesMet: boolean; registrationStatus: string | null; registrationId: string | null;
}
interface Window { id: string; termId: string; termName: string; batchId: string; batchName: string; opensAt: string; closesAt: string; minCredits: number; maxCredits: number; open: boolean }
interface MyRegistration {
  studentId: string; studentName: string; termId: string | null; termName: string | null; termNo: number; curriculumId: string | null; curriculumTitle: string | null;
  window: Window | null; subjects: SubjectOption[]; selectedCredits: number; overallStatus: string; decisionNote: string | null; problems: string[];
}
interface DegreeProgress {
  studentId: string; studentName: string; curriculumTitle: string | null; requiredCredits: number; earnedCredits: number; registeredCredits: number;
  percentComplete: number; byCategory: { category: string; required: number; earned: number }[]; backlogs: { subjectId: string; code: string; name: string; lastResult: string }[];
  cgpa: number | null;
}
interface Pending { studentId: string; rollNo: string; fullName: string; section: string; termId: string; termName: string; subjects: number; credits: number; submittedAt: string }

// ================================================================== student

export function MyRegistrationPage() {
  const qc = useQueryClient();
  const toast = useToast();
  const q = useQuery({ queryKey: ["registration-me"], queryFn: () => get<MyRegistration>("/api/v1/registrations/me") });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const r = q.data!;
  const editable = r.window?.open && (r.overallStatus === "IN_PROGRESS" || r.overallStatus === "NOT_STARTED");
  const refresh = () => qc.invalidateQueries({ queryKey: ["registration-me"] });
  const act = async (fn: () => Promise<unknown>) => {
    try { await fn(); refresh(); } catch (e) { toast("error", (e as Error).message); }
  };
  const cores = r.subjects.filter((s) => s.category !== "ELECTIVE");
  const groups = [...new Set(r.subjects.filter((s) => s.category === "ELECTIVE").map((s) => s.electiveGroup!))];
  return (
    <>
      <PageHeader title="Subject registration" description={r.termName ? `${r.termName} · semester ${r.termNo}${r.curriculumTitle ? ` · ${r.curriculumTitle}` : ""}` : undefined}
        actions={editable && <ConfirmButton label="Submit registration" variant="primary" title="Submit for adviser approval?"
          message="After submitting you cannot change your choices unless your adviser returns the registration."
          disabled={r.problems.length > 0} onConfirm={async () => { await post("/api/v1/registrations/me/submit"); toast("success", "Submitted to your adviser"); refresh(); }} />} />
      <div className="row wrap" style={{ marginBottom: 16 }}>
        <StatusBadge status={r.overallStatus} />
        {r.window && <span className="muted small">Window {r.window.open ? "open" : "closed"}: {fmtDateTime(r.window.opensAt)} – {fmtDateTime(r.window.closesAt)} · {r.window.minCredits}–{r.window.maxCredits} credits</span>}
        <Badge tone="info">{fmtNumber(r.selectedCredits, 1)} credits selected</Badge>
      </div>
      {r.decisionNote && r.overallStatus === "IN_PROGRESS" && <div className="alert alert-warning">Returned by your adviser: {r.decisionNote}</div>}
      {r.problems.length > 0 && <div className="alert alert-info"><strong>Before you can submit:</strong><ul>{r.problems.map((p) => <li key={p}>{p}</li>)}</ul></div>}
      <div className="stack-lg">
      {r.subjects.length === 0 ? <EmptyState title="Nothing to register yet">{r.problems[0]}</EmptyState> : <>
        <Card title="Core subjects (included automatically)" bodyless>
          <DataTable rows={cores} rowKey={(s) => s.subjectId} columns={[
            { key: "code", header: "Subject", render: (s) => <><strong>{s.code}</strong> {s.name}</> },
            { key: "category", header: "Type", render: (s) => humanize(s.category) },
            { key: "credits", header: "Credits", render: (s) => fmtNumber(s.credits, 1) },
            { key: "pre", header: "Prerequisites", render: (s) => s.prerequisites.length === 0 ? "—" : s.prerequisites.map((p) => <Badge key={p.subjectId} tone={p.satisfied ? "success" : "danger"}>{p.code}</Badge>) },
            { key: "status", header: "Status", render: (s) => s.registrationStatus ? <StatusBadge status={s.registrationStatus} /> : <span className="muted small">On submit</span> },
          ]} />
        </Card>
        {groups.map((g) => (
          <Card key={g} title={<h3>{g} <span className="muted small">choose one</span></h3>} bodyless>
            <ul className="list" role="radiogroup" aria-label={g}>
              {r.subjects.filter((s) => s.electiveGroup === g).map((s) => {
                const chosen = !!s.registrationStatus;
                const full = s.capacity !== null && s.taken >= s.capacity && !chosen;
                return (
                  <li key={s.subjectId} className="row-between">
                    <label className="row" style={{ cursor: editable ? "pointer" : undefined }}>
                      <input type="radio" name={g} checked={chosen} disabled={!editable || full || !s.prerequisitesMet || !s.offeringId}
                        onChange={() => act(() => post("/api/v1/registrations/me/subjects", { subjectId: s.subjectId }))} />
                      <span><strong>{s.code}</strong> {s.name} <span className="muted small">· {fmtNumber(s.credits, 1)} credits</span></span>
                    </label>
                    <span className="row">
                      {s.capacity !== null && <Badge tone={full ? "danger" : undefined}>{s.taken}/{s.capacity} seats</Badge>}
                      {!s.offeringId && <Badge tone="warning">Not offered to your section</Badge>}
                      {s.registrationStatus && <StatusBadge status={s.registrationStatus} />}
                      {chosen && editable && <Button size="sm" onClick={() => act(() => del(`/api/v1/registrations/me/subjects/${s.subjectId}`))}>Clear</Button>}
                    </span>
                  </li>
                );
              })}
            </ul>
          </Card>
        ))}
      </>}
      <DegreeProgressCard url="/api/v1/registrations/progress" />
      </div>
    </>
  );
}

export function DegreeProgressCard({ url }: { url: string }) {
  const q = useQuery({ queryKey: ["degree-progress", url], queryFn: () => get<DegreeProgress>(url) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} />;
  const p = q.data!;
  return (
    <Card title={<h3>Degree progress {p.cgpa !== null && <Badge tone="info">CGPA {fmtNumber(p.cgpa, 2)}</Badge>}</h3>}>
      <div className="stack">
        <p className="muted small">{p.curriculumTitle ?? "No curriculum mapped"} · {fmtNumber(p.earnedCredits, 1)} of {fmtNumber(p.requiredCredits, 1)} credits earned · {fmtNumber(p.registeredCredits, 1)} in progress</p>
        <div className="progress" role="progressbar" aria-valuenow={p.percentComplete} aria-valuemin={0} aria-valuemax={100}><span style={{ width: `${p.percentComplete}%` }} /></div>
        <div className="row wrap">{p.byCategory.map((c) => <Badge key={c.category}>{humanize(c.category)}: {fmtNumber(c.earned, 1)}/{fmtNumber(c.required, 1)}</Badge>)}</div>
        {p.backlogs.length > 0 && <div className="alert alert-danger"><strong>Backlogs:</strong> {p.backlogs.map((b) => `${b.code} ${b.name}`).join(", ")}</div>}
      </div>
    </Card>
  );
}

// ================================================================== advisers and department

export function RegistrationAdminPage() {
  const { can } = useAuth();
  const qc = useQueryClient();
  const toast = useToast();
  const [tab, setTab] = useState<"pending" | "windows">("pending");
  const [open, setOpen] = useState<Pending | null>(null);
  const [windowForm, setWindowForm] = useState<Window | "new" | null>(null);
  const pending = useQuery({ queryKey: ["registrations-pending"], queryFn: () => get<Pending[]>("/api/v1/registrations/pending") });
  const windows = useQuery({ queryKey: ["registration-windows"], queryFn: () => get<Window[]>("/api/v1/registrations/windows"), enabled: tab === "windows" });
  const detail = useQuery({ queryKey: ["registration-student", open?.studentId], queryFn: () => get<MyRegistration>(`/api/v1/registrations/students/${open!.studentId}`), enabled: !!open });
  const manage = can("registration.manage");
  const decide = async (action: "APPROVE" | "RETURN", note?: string) => {
    await post(`/api/v1/registrations/students/${open!.studentId}/decision`, { termId: open!.termId, action, note });
    toast("success", action === "APPROVE" ? "Registration approved" : "Returned to the student");
    setOpen(null);
    qc.invalidateQueries({ queryKey: ["registrations-pending"] });
  };
  return (
    <>
      <PageHeader title="Registrations" description="Subject registrations waiting for you as adviser or HOD, and registration windows."
        actions={tab === "windows" && manage && <Button variant="primary" onClick={() => setWindowForm("new")}>New window</Button>} />
      <Tabs value={tab} onChange={setTab} tabs={[{ id: "pending", label: `To approve (${pending.data?.length ?? 0})` }, ...(manage ? [{ id: "windows" as const, label: "Windows" }] : [])]} />
      {tab === "pending" ? (
        <Card bodyless>
          <DataTable rows={pending.data} loading={pending.isLoading} error={pending.error} rowKey={(r) => r.studentId + r.termId} onRowClick={setOpen}
            empty={<EmptyState title="Nothing waiting" />} columns={[
              { key: "rollNo", header: "Roll no" }, { key: "fullName", header: "Student" }, { key: "section", header: "Section" },
              { key: "subjects", header: "Subjects" }, { key: "credits", header: "Credits", render: (r) => fmtNumber(r.credits, 1) },
              { key: "submittedAt", header: "Submitted", render: (r) => fmtDateTime(r.submittedAt) },
            ]} />
        </Card>
      ) : (
        <Card bodyless>
          <DataTable rows={windows.data} loading={windows.isLoading} error={windows.error} rowKey={(r) => r.id} onRowClick={(r) => manage && setWindowForm(r)}
            empty={<EmptyState title="No registration windows" />} columns={[
              { key: "termName", header: "Term" }, { key: "batchName", header: "Batch" },
              { key: "dates", header: "Open", render: (r) => `${fmtDateTime(r.opensAt)} – ${fmtDateTime(r.closesAt)}` },
              { key: "credits", header: "Credits", render: (r) => `${r.minCredits}–${r.maxCredits}` },
              { key: "open", header: "Status", render: (r) => <StatusBadge status={r.open ? "OPEN" : "CLOSED"} /> },
            ]} />
        </Card>
      )}
      <Dialog title={open ? `${open.fullName} (${open.rollNo})` : ""} open={!!open} onClose={() => setOpen(null)} wide footer={open && <>
        <ConfirmButton label="Return for changes" title="Return registration" requireReason reasonLabel="What should the student change?" onConfirm={(r) => decide("RETURN", r)} />
        <Button variant="primary" onClick={() => decide("APPROVE")}>Approve</Button>
      </>}>
        {detail.isLoading ? <Spinner /> : detail.data && (
          <DataTable rows={detail.data.subjects.filter((s) => s.registrationStatus)} rowKey={(s) => s.subjectId} columns={[
            { key: "code", header: "Subject", render: (s) => <><strong>{s.code}</strong> {s.name}</> },
            { key: "category", header: "Type", render: (s) => <>{humanize(s.category)}{s.electiveGroup && <> · {s.electiveGroup}</>}</> },
            { key: "credits", header: "Credits", render: (s) => fmtNumber(s.credits, 1) },
            { key: "pre", header: "Prerequisites", render: (s) => s.prerequisitesMet ? "Met" : <Badge tone="danger">Not met</Badge> },
          ]} />
        )}
      </Dialog>
      <FormDialog title={windowForm === "new" ? "New registration window" : "Edit registration window"} open={windowForm !== null} onClose={() => setWindowForm(null)} editing={windowForm !== "new"}
        fields={[
          { name: "termId", label: "Term", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/college/terms", label: "name" }, disabled: windowForm !== "new" },
          { name: "batchId", label: "Batch", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/college/batches", label: (r: any) => r.label ?? r.name }, disabled: windowForm !== "new" },
          { name: "opensAt", label: "Opens", type: "datetime", required: true }, { name: "closesAt", label: "Closes", type: "datetime", required: true },
          { name: "minCredits", label: "Minimum credits", type: "number", required: true, min: 0, max: 60 },
          { name: "maxCredits", label: "Maximum credits", type: "number", required: true, min: 0, max: 60 },
        ]}
        initial={windowForm && windowForm !== "new" ? { ...windowForm, opensAt: windowForm.opensAt.slice(0, 16), closesAt: windowForm.closesAt.slice(0, 16) } : { minCredits: 16, maxCredits: 26 }}
        onSubmit={async (v) => {
          const body = { ...v, opensAt: new Date(v.opensAt).toISOString(), closesAt: new Date(v.closesAt).toISOString(), minCredits: Number(v.minCredits), maxCredits: Number(v.maxCredits) };
          if (windowForm === "new") await post("/api/v1/registrations/windows", body); else await put(`/api/v1/registrations/windows/${(windowForm as Window).id}`, body);
          qc.invalidateQueries({ queryKey: ["registration-windows"] });
        }} />
    </>
  );
}
