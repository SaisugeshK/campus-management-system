import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useParams } from "react-router";
import { Lock } from "lucide-react";
import { get, post, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Badge, Button, Card, ConfirmButton, Details, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtDateTime, humanize, todayIso } from "../../lib/format";

interface Comment { author: string; body: string; internal: boolean; at: string }
interface Ticket { id: string; ticketNo: string; raisedBy: string; category: string; priority: string; subject: string; description: string; status: string; assignedTo: string | null; createdAt: string; resolvedAt: string | null; comments: Comment[]; canManage: boolean }
interface Grievance { id: string; grievanceNo: string; raisedBy: string; anonymous: boolean; category: string; subject: string; description: string; status: string; resolution: string | null; createdAt: string; resolvedAt: string | null }
interface LostFound { id: string; kind: string; description: string; location: string | null; eventDate: string; reportedBy: string | null; status: string; returnedTo: string | null; createdAt: string; mine: boolean }
interface Discipline { id: string; studentId: string; studentName: string; rollNo: string; incidentDate: string; description: string; action: string; actionDetail: string | null; status: string; recordedBy: string; createdAt: string }
interface ClearanceItem { office: string; cleared: boolean; detail: string }
interface Clearance { id: string; studentId: string; studentName: string; reason: string; status: string; createdAt: string; clearedAt: string | null; items: ClearanceItem[]; allClear: boolean }

export function HelpdeskPage() {
  const { can } = useAuth();
  const staff = can("tickets.manage");
  const qc = useQueryClient();
  const toast = useToast();
  const [tab, setTab] = useState<"mine" | "all">(staff ? "all" : "mine");
  const [raising, setRaising] = useState(false);
  const q = useQuery({ queryKey: ["tickets", tab], queryFn: () => get<Ticket[]>("/api/v1/services/tickets", { all: tab === "all" }) });
  return (
    <>
      <PageHeader title="Help desk" description="Raise a problem with IT, facilities, fees and more; follow its progress here." actions={<Button variant="primary" onClick={() => setRaising(true)}>New ticket</Button>} />
      {staff && <Tabs value={tab} onChange={setTab} tabs={[{ id: "all", label: "All tickets" }, { id: "mine", label: "Mine" }]} />}
      <Card bodyless>
        <DataTable rows={q.data ?? []} loading={q.isLoading} error={q.error} rowKey={(t) => t.id} empty={<EmptyState title="No tickets" />} columns={[
          { key: "t", header: "Ticket", render: (t) => <Link to={`/services/tickets/${t.id}`}>{t.ticketNo} — {t.subject}</Link> },
          { key: "c", header: "Category", render: (t) => humanize(t.category) },
          ...(tab === "all" ? [{ key: "r", header: "From", render: (t: Ticket) => t.raisedBy }] : []),
          { key: "p", header: "Priority", render: (t) => t.priority === "HIGH" ? <Badge tone="danger">High</Badge> : humanize(t.priority) },
          { key: "s", header: "Status", render: (t) => <StatusBadge status={t.status} /> },
          { key: "d", header: "Opened", render: (t) => fmtDateTime(t.createdAt) },
        ]} />
      </Card>
      <FormDialog title="New ticket" open={raising} onClose={() => setRaising(false)} wide submitLabel="Submit"
        fields={[{ name: "category", label: "About", type: "select", required: true, options: ["IT", "FACILITIES", "ACADEMIC", "FEES", "HOSTEL", "TRANSPORT", "OTHER"] },
          { name: "priority", label: "Priority", type: "select", options: ["LOW", "NORMAL", "HIGH"] }, { name: "subject", label: "Subject", required: true, span: 2 },
          { name: "description", label: "Details", type: "textarea", required: true, span: 2 }]}
        initial={{ category: "IT", priority: "NORMAL" }}
        onSubmit={async (v) => { await post("/api/v1/services/tickets", v); toast("success", "Ticket raised"); qc.invalidateQueries({ queryKey: ["tickets"] }); }} />
    </>
  );
}

export function TicketPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const [comment, setComment] = useState("");
  const [internal, setInternal] = useState(false);
  const q = useQuery({ queryKey: ["ticket", id], queryFn: () => get<Ticket>(`/api/v1/services/tickets/${id}`) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const t = q.data!;
  const update = async (body: Record<string, unknown>) => { qc.setQueryData(["ticket", id], await put<Ticket>(`/api/v1/services/tickets/${id}`, { internal: false, ...body })); qc.invalidateQueries({ queryKey: ["tickets"] }); };
  return (
    <>
      <PageHeader title={`${t.ticketNo} — ${t.subject}`} crumbs={<Link to="/services/tickets">Help desk</Link>} description={<>{humanize(t.category)} · <StatusBadge status={t.status} /></>}
        actions={t.canManage && <>
          {t.status === "OPEN" && <Button onClick={() => update({ status: "IN_PROGRESS" })}>Start</Button>}
          {["OPEN", "IN_PROGRESS"].includes(t.status) && <Button variant="primary" onClick={() => update({ status: "RESOLVED" })}>Resolve</Button>}
          {t.status === "RESOLVED" && <Button onClick={() => update({ status: "CLOSED" })}>Close</Button>}
        </>} />
      <div className="grid-2-1">
        <div className="stack">
          <Card title={<h3>Problem</h3>}><p style={{ whiteSpace: "pre-wrap" }}>{t.description}</p></Card>
          <Card title={<h3>Conversation</h3>}>
            <div className="stack">
              {t.comments.length === 0 && <p className="muted small">No replies yet.</p>}
              {t.comments.map((c, i) => <p key={i} className="small"><strong>{c.author}</strong> · {fmtDateTime(c.at)}{c.internal && <> <Badge tone="warning"><Lock size={10} aria-hidden="true" /> Staff only</Badge></>}<br />{c.body}</p>)}
              {t.status !== "CLOSED" && <>
                <textarea className="input" rows={3} value={comment} onChange={(e) => setComment(e.target.value)} aria-label="Reply" placeholder="Write a reply" />
                <div className="row">
                  {t.canManage && <label className="checkbox"><input type="checkbox" checked={internal} onChange={(e) => setInternal(e.target.checked)} /> Staff-only note</label>}
                  <Button disabled={!comment.trim()} onClick={async () => { await update({ comment, internal }); setComment(""); setInternal(false); }}>Send</Button>
                </div>
              </>}
            </div>
          </Card>
        </div>
        <Card title={<h3>Details</h3>}><Details items={[["From", t.raisedBy], ["Priority", humanize(t.priority)], ["Opened", fmtDateTime(t.createdAt)], ["Resolved", t.resolvedAt ? fmtDateTime(t.resolvedAt) : "—"]]} /></Card>
      </div>
    </>
  );
}

export function GrievancesPage() {
  const { can } = useAuth();
  const handler = can("grievances.manage");
  const qc = useQueryClient();
  const toast = useToast();
  const [tab, setTab] = useState<"mine" | "handle">(handler ? "handle" : "mine");
  const [raising, setRaising] = useState(false);
  const [deciding, setDeciding] = useState<Grievance | null>(null);
  const q = useQuery({ queryKey: ["grievances", tab], queryFn: () => get<Grievance[]>("/api/v1/services/grievances", { handle: tab === "handle" }) });
  return (
    <>
      <PageHeader title="Grievances" description="Raise a concern confidentially. You can choose to stay anonymous: the committee will not see your name." actions={<Button variant="primary" onClick={() => setRaising(true)}>Raise a grievance</Button>} />
      {handler && <Tabs value={tab} onChange={setTab} tabs={[{ id: "handle", label: "To handle" }, { id: "mine", label: "Mine" }]} />}
      <Card bodyless>
        <DataTable rows={q.data ?? []} loading={q.isLoading} error={q.error} rowKey={(g) => g.id} onRowClick={tab === "handle" ? setDeciding : undefined} empty={<EmptyState title="No grievances" />} columns={[
          { key: "n", header: "Grievance", render: (g) => <>{g.grievanceNo} — {g.subject}<br /><span className="muted small">{humanize(g.category)} · {g.raisedBy}</span></> },
          { key: "s", header: "Status", render: (g) => <StatusBadge status={g.status} /> },
          { key: "r", header: "Outcome", render: (g) => g.resolution ?? "—" },
          { key: "d", header: "Raised", render: (g) => fmtDate(g.createdAt.slice(0, 10)) },
        ]} />
      </Card>
      <FormDialog title="Raise a grievance" open={raising} onClose={() => setRaising(false)} wide submitLabel="Submit"
        fields={[{ name: "category", label: "About", type: "select", required: true, options: ["ACADEMIC", "HARASSMENT", "DISCRIMINATION", "FACILITIES", "ADMINISTRATION", "OTHER"] },
          { name: "anonymous", label: "Keep my name hidden from the committee", type: "checkbox" }, { name: "subject", label: "Subject", required: true, span: 2 },
          { name: "description", label: "What happened", type: "textarea", required: true, span: 2 }]}
        initial={{ category: "ACADEMIC", anonymous: false }}
        onSubmit={async (v) => { await post("/api/v1/services/grievances", { ...v, anonymous: !!v.anonymous }); toast("success", "Submitted to the grievance committee"); qc.invalidateQueries({ queryKey: ["grievances"] }); }} />
      <FormDialog title={deciding ? `${deciding.grievanceNo}: ${deciding.subject}` : ""} open={deciding !== null} onClose={() => setDeciding(null)} wide
        intro={deciding && <p style={{ whiteSpace: "pre-wrap" }}>{deciding.description}</p>}
        fields={[{ name: "status", label: "Status", type: "select", required: true, options: ["UNDER_REVIEW", "RESOLVED", "REJECTED"] },
          { name: "resolution", label: "Outcome (shown to the person who raised it)", type: "textarea", span: 2 }]}
        initial={{ status: "UNDER_REVIEW", resolution: deciding?.resolution ?? "" }}
        onSubmit={async (v) => { await put(`/api/v1/services/grievances/${deciding!.id}`, { status: v.status, resolution: v.resolution || null }); qc.invalidateQueries({ queryKey: ["grievances"] }); }} />
    </>
  );
}

export function LostFoundPage() {
  const { can } = useAuth();
  const qc = useQueryClient();
  const [reporting, setReporting] = useState(false);
  const [closing, setClosing] = useState<LostFound | null>(null);
  const q = useQuery({ queryKey: ["lost-found"], queryFn: () => get<LostFound[]>("/api/v1/services/lost-found") });
  return (
    <>
      <PageHeader title="Lost & found" description="Report something you lost or found. Collect found items from the office." actions={<Button variant="primary" onClick={() => setReporting(true)}>Report an item</Button>} />
      <Card bodyless>
        <DataTable rows={q.data ?? []} loading={q.isLoading} error={q.error} rowKey={(x) => x.id} empty={<EmptyState title="Nothing reported" />} columns={[
          { key: "k", header: "", render: (x) => <Badge tone={x.kind === "FOUND" ? "success" : "warning"}>{humanize(x.kind)}</Badge> },
          { key: "d", header: "Item", render: (x) => <>{x.description}{x.location && <span className="muted small"> · {x.location}</span>}</> },
          { key: "w", header: "When", render: (x) => fmtDate(x.eventDate) },
          { key: "s", header: "Status", render: (x) => <><StatusBadge status={x.status} />{x.returnedTo && <span className="muted small"> to {x.returnedTo}</span>}</> },
          { key: "x", header: "", render: (x) => can("tickets.manage") && x.status === "OPEN" && <Button size="sm" onClick={() => setClosing(x)}>Close</Button> },
        ]} />
      </Card>
      <FormDialog title="Report an item" open={reporting} onClose={() => setReporting(false)}
        fields={[{ name: "kind", label: "I", type: "select", required: true, options: [{ value: "LOST", label: "Lost something" }, { value: "FOUND", label: "Found something" }] },
          { name: "eventDate", label: "When", type: "date", required: true }, { name: "description", label: "Description", type: "textarea", required: true, span: 2 }, { name: "location", label: "Where" }]}
        initial={{ kind: "LOST", eventDate: todayIso() }}
        onSubmit={async (v) => { await post("/api/v1/services/lost-found", v); qc.invalidateQueries({ queryKey: ["lost-found"] }); }} />
      <FormDialog title="Close item" open={closing !== null} onClose={() => setClosing(null)}
        fields={[{ name: "status", label: "Outcome", type: "select", required: true, options: ["RETURNED", "CLOSED"] }, { name: "returnedTo", label: "Returned to (name)" }]}
        initial={{ status: "RETURNED" }}
        onSubmit={async (v) => { await put(`/api/v1/services/lost-found/${closing!.id}`, { status: v.status, returnedTo: v.returnedTo || null }); qc.invalidateQueries({ queryKey: ["lost-found"] }); }} />
    </>
  );
}

export function DisciplinePage() {
  const { can } = useAuth();
  const staff = can("discipline.manage");
  const qc = useQueryClient();
  const [recording, setRecording] = useState(false);
  const q = useQuery({ queryKey: ["discipline", staff], queryFn: () => get<Discipline[]>(staff ? "/api/v1/services/discipline" : "/api/v1/services/discipline/me") });
  return (
    <>
      <PageHeader title={staff ? "Disciplinary records" : "My disciplinary record"} description={staff ? "Restricted: every view is logged." : "Records about you, for your information."}
        actions={staff && <Button variant="primary" onClick={() => setRecording(true)}>Record incident</Button>} />
      <Card bodyless>
        <DataTable rows={q.data ?? []} loading={q.isLoading} error={q.error} rowKey={(d) => d.id} empty={<EmptyState title="No records" />} columns={[
          ...(staff ? [{ key: "s", header: "Student", render: (d: Discipline) => <>{d.studentName}<span className="muted small"> · {d.rollNo}</span></> }] : []),
          { key: "i", header: "Incident", render: (d) => <>{fmtDate(d.incidentDate)} — {d.description}</> },
          { key: "a", header: "Action", render: (d) => <>{humanize(d.action)}{d.actionDetail && <span className="muted small"> · {d.actionDetail}</span>}</> },
          { key: "t", header: "Status", render: (d) => <StatusBadge status={d.status} /> },
          ...(staff ? [{ key: "x", header: "", render: (d: Discipline) => d.status === "OPEN" && <ConfirmButton size="sm" label="Close" title="Close this record?"
            onConfirm={async () => { await post(`/api/v1/services/discipline/${d.id}/close`, {}); qc.invalidateQueries({ queryKey: ["discipline"] }); }} /> }] : []),
        ]} />
      </Card>
      <FormDialog title="Record incident" open={recording} onClose={() => setRecording(false)} wide
        fields={[{ name: "studentId", label: "Student", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/students", query: { status: "ACTIVE", size: 200 }, label: (r: { rollNo: string; fullName: string }) => `${r.rollNo} · ${r.fullName}` } },
          { name: "incidentDate", label: "Date", type: "date", required: true }, { name: "action", label: "Action", type: "select", required: true, options: ["WARNING", "FINE", "SUSPENSION", "OTHER"] },
          { name: "actionDetail", label: "Action detail" }, { name: "description", label: "What happened", type: "textarea", required: true, span: 2 }]}
        initial={{ action: "WARNING", incidentDate: todayIso() }}
        onSubmit={async (v) => { await post("/api/v1/services/discipline", { ...v, actionDetail: v.actionDetail || null }); qc.invalidateQueries({ queryKey: ["discipline"] }); }} />
    </>
  );
}

export function ClearancePage() {
  const { can } = useAuth();
  const office = can("tickets.manage") || can("students.manage");
  const qc = useQueryClient();
  const toast = useToast();
  const [requesting, setRequesting] = useState(false);
  const q = useQuery({ queryKey: ["clearances", office], queryFn: () => get<Clearance[]>("/api/v1/services/clearances", { mine: !office }) });
  return (
    <>
      <PageHeader title="Clearance (no dues)" description="Before leaving the college, every office must be clear: library, fees, hostel and transport."
        actions={!office && <Button variant="primary" onClick={() => setRequesting(true)}>Request clearance</Button>} />
      {q.isLoading ? <Spinner /> : q.error ? <ErrorBox error={q.error} /> : q.data!.length === 0 ? <EmptyState title="No clearance requests" /> : (
        <div className="stack">
          {q.data!.map((c) => (
            <Card key={c.id} title={<h3>{c.studentName} <span className="muted small">· {humanize(c.reason)} · {fmtDate(c.createdAt.slice(0, 10))}</span> <StatusBadge status={c.status} /></h3>}
              actions={office && c.status === "IN_PROGRESS" && <Button variant="primary" disabled={!c.allClear} onClick={async () => { await post(`/api/v1/services/clearances/${c.id}/complete`, {}); toast("success", "Clearance completed"); qc.invalidateQueries({ queryKey: ["clearances"] }); }}>Complete</Button>}>
              <ul className="plain-list">{c.items.map((i) => <li key={i.office}><Badge tone={i.cleared ? "success" : "danger"}>{i.cleared ? "Clear" : "Pending"}</Badge> {i.office} — <span className="muted small">{i.detail}</span></li>)}</ul>
            </Card>
          ))}
        </div>
      )}
      <FormDialog title="Request clearance" open={requesting} onClose={() => setRequesting(false)} submitLabel="Request"
        fields={[{ name: "reason", label: "Reason", type: "select", required: true, options: ["GRADUATION", "TRANSFER", "WITHDRAWAL"] }]} initial={{ reason: "GRADUATION" }}
        onSubmit={async (v) => { await post("/api/v1/services/clearances", v); qc.invalidateQueries({ queryKey: ["clearances"] }); }} />
    </>
  );
}
