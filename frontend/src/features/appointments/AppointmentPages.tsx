import { useMemo, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router";
import { del, get, post, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Attachments } from "../../components/Attachments";
import { Badge, Button, Card, ConfirmButton, Details, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { addDays, fmtDate, fmtDateTime, fmtTime, humanize, todayIso } from "../../lib/format";

// ------------------------------------------------------------------ types

export interface AppointmentSummary {
  id: string; hostId: string; hostName: string; requesterId: string; requesterName: string; title: string;
  startAt: string; endAt: string; location: string | null; mode: string; status: string;
  reservationExpiresAt: string | null; proposedStartAt: string | null; proposedEndAt: string | null;
  seriesId: string | null; occurrenceNo: number | null; myRole: "HOST" | "ASSISTANT" | "REQUESTER" | "PARTICIPANT";
}
interface Participant { userId: string; name: string; response: string }
interface Note { id: string; authorName: string; content: string; visibility: string; createdAt: string }
interface ActionItem { id: string; appointmentId: string; appointmentTitle: string; title: string; assigneeId: string | null; assigneeName: string | null; dueDate: string | null; status: string }
interface AppointmentDetail {
  summary: AppointmentSummary; purpose: string | null; decisionNote: string | null; decidedByName: string | null;
  decidedOnBehalfOfName: string | null; proposedByName: string | null; cancelReason: string | null;
  participants: Participant[]; notes: Note[]; actions: ActionItem[];
  series: { id: string; frequency: string; occurrences: number; status: string } | null;
  allowedActions: string[]; hostTimezone: string;
}
interface Host { hostId: string; hostName: string; timezone: string; roles: string[] }
interface Slot { startAt: string; endAt: string; available: boolean; reason: string | null; location: string | null; mode: string }
interface Calendar { hostId: string; hostName: string; own: boolean; timezone: string }
interface Rule {
  id: string; hostId: string; dayOfWeek: number; startTime: string; endTime: string; slotMinutes: number; bufferMinutes: number;
  maxPerDay: number; location: string | null; mode: string; timezone: string; validFrom: string; validTo: string | null; active: boolean;
}
interface Block { id: string; startAt: string; endAt: string; reason: string | null }

const DAYS = ["", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"];
const live = (s: string) => ["PENDING", "ACCEPTED", "RESCHEDULE_PROPOSED"].includes(s);

function when(a: { startAt: string; endAt: string }) {
  return `${fmtDateTime(a.startAt)} – ${fmtTime(a.endAt)}`;
}

// ------------------------------------------------------------------ my appointments

export function AppointmentsPage() {
  const navigate = useNavigate();
  const [tab, setTab] = useState<"upcoming" | "past" | "actions">("upcoming");
  const now = new Date().toISOString();
  const list = useQuery({
    queryKey: ["appointments", tab],
    queryFn: () => get<AppointmentSummary[]>("/api/v1/appointments", tab === "past"
      ? { from: new Date(Date.now() - 180 * 864e5).toISOString(), to: now }
      : { from: new Date(Date.now() - 864e5).toISOString(), to: new Date(Date.now() + 180 * 864e5).toISOString() }),
    enabled: tab !== "actions",
  });
  const actions = useQuery({ queryKey: ["my-actions"], queryFn: () => get<ActionItem[]>("/api/v1/appointments/actions/mine"), enabled: tab === "actions" });
  const rows = (list.data ?? []).filter((a) => tab === "past" ? true : a.endAt >= now || live(a.status));
  return (
    <>
      <PageHeader title="Appointments" description="Meetings you requested, host or were invited to."
        actions={<Button variant="primary" onClick={() => navigate("/appointments/book")}>Book an appointment</Button>} />
      <Tabs value={tab} onChange={setTab} tabs={[{ id: "upcoming", label: "Upcoming" }, { id: "past", label: "Past" }, { id: "actions", label: "My action items" }]} />
      <Card bodyless>
        {tab === "actions" ? (
          <DataTable rows={actions.data} loading={actions.isLoading} error={actions.error} rowKey={(r) => r.id}
            onRowClick={(r) => navigate(`/appointments/${r.appointmentId}`)}
            empty={<EmptyState title="No open action items" />}
            columns={[
              { key: "title", header: "Action" },
              { key: "appointmentTitle", header: "From meeting" },
              { key: "dueDate", header: "Due", render: (r) => fmtDate(r.dueDate) },
              { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
            ]} />
        ) : (
          <DataTable rows={rows} loading={list.isLoading} error={list.error} rowKey={(r) => r.id}
            onRowClick={(r) => navigate(`/appointments/${r.id}`)}
            empty={<EmptyState title="No appointments" action={<Button onClick={() => navigate("/appointments/book")}>Book one</Button>} />}
            columns={[
              { key: "startAt", header: "When", render: when },
              { key: "title", header: "Title", render: (r) => <>{r.title}{r.seriesId && <> <Badge tone="info">Series #{r.occurrenceNo}</Badge></>}</> },
              { key: "hostName", header: "With", render: (r) => r.myRole === "HOST" || r.myRole === "ASSISTANT" ? r.requesterName : r.hostName },
              { key: "myRole", header: "Your role", render: (r) => humanize(r.myRole) },
              { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
            ]} />
        )}
      </Card>
    </>
  );
}

// ------------------------------------------------------------------ booking

export function BookAppointmentPage() {
  const navigate = useNavigate();
  const toast = useToast();
  const [q, setQ] = useState("");
  const [host, setHost] = useState<Host | null>(null);
  const [from, setFrom] = useState(addDays(todayIso(), 1));
  const [slot, setSlot] = useState<Slot | null>(null);
  const hosts = useQuery({ queryKey: ["appt-hosts", q], queryFn: () => get<Host[]>("/api/v1/appointments/hosts", { q }) });
  const slots = useQuery({
    queryKey: ["appt-slots", host?.hostId, from],
    queryFn: () => get<Slot[]>(`/api/v1/appointments/hosts/${host!.hostId}/slots`, { from, to: addDays(from, 6) }),
    enabled: !!host,
  });
  const byDay = useMemo(() => {
    const m = new Map<string, Slot[]>();
    for (const s of slots.data ?? []) {
      const d = new Date(s.startAt).toLocaleDateString(undefined, { weekday: "short", day: "numeric", month: "short", timeZone: host?.timezone });
      m.set(d, [...(m.get(d) ?? []), s]);
    }
    return [...m.entries()];
  }, [slots.data, host]);

  return (
    <>
      <PageHeader title="Book an appointment" crumbs={<Link to="/appointments">Appointments</Link>}
        description="Pick an authority, then a free slot. Your request holds the slot until the host responds or the reservation expires." />
      <div className="grid-2">
        <Card title="1. Choose who to meet">
          <div className="stack">
            <input className="input" aria-label="Search hosts" placeholder="Search by name…" value={q} onChange={(e) => setQ(e.target.value)} />
            {hosts.isLoading ? <Spinner /> : (hosts.data ?? []).length === 0 ? <EmptyState title="No hosts publish availability yet" /> : (
              <ul className="list" role="listbox" aria-label="Hosts">
                {hosts.data!.map((h) => (
                  <li key={h.hostId}>
                    <button className={`list-item ${host?.hostId === h.hostId ? "selected" : ""}`} role="option" aria-selected={host?.hostId === h.hostId}
                      onClick={() => { setHost(h); setSlot(null); }}>
                      <strong>{h.hostName}</strong>
                      <span className="muted"> {h.roles.join(", ")}</span>
                    </button>
                  </li>
                ))}
              </ul>
            )}
          </div>
        </Card>
        <Card title="2. Choose a slot" actions={host && (
          <>
            <Button size="sm" onClick={() => setFrom(addDays(from, -7))} disabled={from <= todayIso()}>← Earlier</Button>
            <Button size="sm" onClick={() => setFrom(addDays(from, 7))}>Later →</Button>
          </>
        )}>
          {!host ? <EmptyState title="Select a host first" /> : slots.isLoading ? <Spinner /> : <ErrorBox error={slots.error} /> }
          {host && slots.data && (byDay.length === 0 ? <EmptyState title="No published slots this week" /> : (
            <div className="stack">
              <p className="muted">Times shown in {host.timezone}.</p>
              {byDay.map(([day, list]) => (
                <div key={day}>
                  <h4>{day}</h4>
                  <div className="row wrap">
                    {list.map((s) => (
                      <Button key={s.startAt} size="sm" variant={slot?.startAt === s.startAt ? "primary" : "default"} disabled={!s.available}
                        title={s.available ? undefined : s.reason ?? "Unavailable"} onClick={() => setSlot(s)}
                        aria-label={`${fmtDateTime(s.startAt)} ${s.available ? "available" : s.reason}`}>
                        {new Date(s.startAt).toLocaleTimeString(undefined, { hour: "2-digit", minute: "2-digit", timeZone: host.timezone })}
                      </Button>
                    ))}
                  </div>
                </div>
              ))}
            </div>
          ))}
        </Card>
      </div>
      <FormDialog title={`Request ${host?.hostName ?? ""}`} open={!!slot} onClose={() => setSlot(null)} submitLabel="Send request"
        intro={slot && <p>{when(slot)}{slot.location ? ` · ${slot.location}` : ""}</p>}
        fields={[
          { name: "title", label: "Subject", required: true, span: 2, maxLength: 300 },
          { name: "purpose", label: "Purpose", type: "textarea", span: 2, hint: "Visible only to the host side and invited participants" },
          { name: "mode", label: "Mode", type: "select", options: ["IN_PERSON", "ONLINE"] },
        ]}
        initial={{ mode: slot?.mode ?? "IN_PERSON" }}
        onSubmit={async (v) => {
          const d = await post<AppointmentDetail>("/api/v1/appointments", { hostId: host!.hostId, startAt: slot!.startAt, endAt: slot!.endAt, ...v });
          toast("success", "Request sent");
          navigate(`/appointments/${d.summary.id}`);
        }} />
    </>
  );
}

// ------------------------------------------------------------------ detail

export function AppointmentDetailPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const toast = useToast();
  const [dialog, setDialog] = useState<null | "propose" | "note" | "action">(null);
  const q = useQuery({ queryKey: ["appointment", id], queryFn: () => get<AppointmentDetail>(`/api/v1/appointments/${id}`) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const d = q.data!;
  const a = d.summary;
  const can = (x: string) => d.allowedActions.includes(x);
  const refresh = () => {
    qc.invalidateQueries({ queryKey: ["appointment", id] });
    qc.invalidateQueries({ queryKey: ["appointments"] });
  };
  const act = async (path: string, body: unknown, msg: string) => {
    await post(`/api/v1/appointments/${id}/${path}`, body);
    toast("success", msg);
    refresh();
  };
  const people = [{ value: a.hostId, label: a.hostName }, { value: a.requesterId, label: a.requesterName },
    ...d.participants.map((p) => ({ value: p.userId, label: p.name }))];

  return (
    <>
      <PageHeader title={a.title} crumbs={<Link to="/appointments">Appointments</Link>}
        description={<>{when(a)} · <StatusBadge status={a.status} /></>}
        actions={<>
          {can("ACCEPT") && <Button variant="primary" onClick={() => act("decision", { action: "ACCEPT", scope: a.seriesId ? "SERIES" : "SINGLE" }, "Accepted")}>Accept{a.seriesId ? " series" : ""}</Button>}
          {can("REJECT") && <ConfirmButton label="Reject" variant="danger" title="Reject request" requireReason reasonLabel="Reason for the requester"
            onConfirm={(r) => act("decision", { action: "REJECT", note: r }, "Rejected")} />}
          {can("PROPOSE") && <Button onClick={() => setDialog("propose")}>Propose new time</Button>}
          {can("RESPOND_PROPOSAL") && <>
            <Button variant="primary" onClick={() => act("proposal-response", { accept: true }, "New time confirmed")}>Confirm new time</Button>
            <ConfirmButton label="Decline new time" title="Decline proposed time" requireReason
              onConfirm={(r) => act("proposal-response", { accept: false, note: r }, "Proposal declined")} />
          </>}
          {can("COMPLETE") && <Button onClick={() => act("outcome", { status: "COMPLETED" }, "Marked completed")}>Mark completed</Button>}
          {can("NO_SHOW") && <Button onClick={() => act("outcome", { status: "NO_SHOW" }, "Marked no-show")}>No-show</Button>}
          {can("RSVP") && <>
            <Button size="sm" onClick={() => act("rsvp", { response: "ACCEPTED" }, "Attendance confirmed")}>Attend</Button>
            <Button size="sm" onClick={() => act("rsvp", { response: "DECLINED" }, "Declined")}>Can't attend</Button>
          </>}
          {can("CANCEL") && <ConfirmButton label="Cancel" variant="danger" title={a.seriesId ? "Cancel this and later occurrences" : "Cancel appointment"}
            requireReason onConfirm={(r) => act("cancel", { reason: r, scope: a.seriesId ? "FOLLOWING" : "SINGLE" }, "Cancelled")} />}
        </>} />
      <div className="grid-2">
        <Card title="Details">
          <Details items={[
            ["Host", a.hostName],
            ["Requested by", a.requesterName],
            ["Where", `${a.location ?? "—"} (${humanize(a.mode)})`],
            ["Times shown", `Your timezone; host uses ${d.hostTimezone}`],
            ...(a.status === "PENDING" && a.reservationExpiresAt ? [["Reserved until", fmtDateTime(a.reservationExpiresAt)] as [string, string]] : []),
            ...(a.proposedStartAt ? [["Proposed new time", `${when({ startAt: a.proposedStartAt, endAt: a.proposedEndAt! })} by ${d.proposedByName}`] as [string, string]] : []),
            ...(d.purpose ? [["Purpose", d.purpose] as [string, string]] : []),
            ...(d.decisionNote ? [["Note", d.decisionNote] as [string, string]] : []),
            ...(d.decidedByName ? [["Decided by", d.decidedByName + (d.decidedOnBehalfOfName ? ` on behalf of ${d.decidedOnBehalfOfName}` : "")] as [string, string]] : []),
            ...(d.cancelReason ? [["Cancellation reason", d.cancelReason] as [string, string]] : []),
            ...(d.series ? [["Series", `${humanize(d.series.frequency)}, ${d.series.occurrences} occurrences (this is #${a.occurrenceNo})`] as [string, string]] : []),
          ]} />
          <p className="muted small">Accepting an appointment does not approve any related event, budget or permission request.</p>
        </Card>
        <Card title="Participants">
          {d.participants.length === 0 ? <p className="muted">No additional participants.</p> : (
            <ul className="list">{d.participants.map((p) => <li key={p.userId}>{p.name} <StatusBadge status={p.response} /></li>)}</ul>
          )}
          <h4>Attachments</h4>
          <Attachments entityType="Appointment" entityId={a.id} canUpload={live(a.status) && (a.myRole !== "PARTICIPANT")} />
        </Card>
      </div>
      <Card title="Meeting notes" actions={can("ADD_NOTE") && <Button size="sm" onClick={() => setDialog("note")}>Add note</Button>}>
        {d.notes.length === 0 ? <p className="muted">No notes yet.</p> : d.notes.map((n) => (
          <div key={n.id} className="note">
            <div className="row-between"><strong>{n.authorName}</strong><span className="muted small">{fmtDateTime(n.createdAt)} {n.visibility === "HOST_ONLY" && <Badge tone="warning">Host only</Badge>}</span></div>
            <p style={{ whiteSpace: "pre-wrap" }}>{n.content}</p>
          </div>
        ))}
      </Card>
      <Card title="Action items" actions={can("ADD_ACTION") && <Button size="sm" onClick={() => setDialog("action")}>Add action</Button>} bodyless>
        <DataTable rows={d.actions} rowKey={(r) => r.id} empty={<div className="card-body muted">No action items.</div>} columns={[
          { key: "title", header: "Action" },
          { key: "assigneeName", header: "Owner", render: (r) => r.assigneeName ?? "—" },
          { key: "dueDate", header: "Due", render: (r) => fmtDate(r.dueDate) },
          { key: "status", header: "Status", render: (r) => (
            <select className="input input-sm" aria-label={`Status of ${r.title}`} value={r.status} onChange={async (e) => {
              try { await put(`/api/v1/appointments/actions/${r.id}`, { status: e.target.value }); refresh(); } catch (err) { toast("error", String((err as Error).message)); }
            }}>
              {["OPEN", "DONE", "DROPPED"].map((s) => <option key={s} value={s}>{humanize(s)}</option>)}
            </select>
          ) },
        ]} />
      </Card>

      <FormDialog title="Propose a new time" open={dialog === "propose"} onClose={() => setDialog(null)} submitLabel="Send proposal"
        intro={<p>The other side must confirm before the meeting moves.</p>}
        fields={[
          { name: "startAt", label: "Start", type: "datetime", required: true },
          { name: "endAt", label: "End", type: "datetime", required: true },
          { name: "note", label: "Note", type: "textarea", span: 2 },
        ]}
        onSubmit={async (v) => {
          await post(`/api/v1/appointments/${id}/propose`, { ...v, startAt: new Date(v.startAt).toISOString(), endAt: new Date(v.endAt).toISOString() });
          toast("success", "Proposal sent");
          refresh();
        }} />
      <FormDialog title="Add meeting note" open={dialog === "note"} onClose={() => setDialog(null)} wide
        fields={[
          { name: "content", label: "Notes / minutes", type: "textarea", required: true, span: 2 },
          ...(a.myRole === "HOST" || a.myRole === "ASSISTANT" ? [{ name: "visibility", label: "Visible to", type: "select" as const, options: [
            { value: "PARTICIPANTS", label: "Everyone in the meeting" }, { value: "HOST_ONLY", label: "Host only" }] }] : []),
        ]}
        initial={{ visibility: "PARTICIPANTS" }}
        onSubmit={async (v) => { await post(`/api/v1/appointments/${id}/notes`, v); toast("success", "Note added"); refresh(); }} />
      <FormDialog title="Add action item" open={dialog === "action"} onClose={() => setDialog(null)}
        fields={[
          { name: "title", label: "Action", required: true, span: 2 },
          { name: "assigneeId", label: "Owner", type: "select", options: people },
          { name: "dueDate", label: "Due", type: "date" },
        ]}
        onSubmit={async (v) => { await post(`/api/v1/appointments/${id}/actions`, v); toast("success", "Action added"); refresh(); }} />
    </>
  );
}

// ------------------------------------------------------------------ calendar management (host / assistant)

export function ManageCalendarPage() {
  const { me } = useAuth();
  const qc = useQueryClient();
  const toast = useToast();
  const navigate = useNavigate();
  const calendars = useQuery({ queryKey: ["appt-calendars"], queryFn: () => get<Calendar[]>("/api/v1/appointments/calendars") });
  const [hostId, setHostId] = useState<string | null>(null);
  const host = hostId ?? calendars.data?.[0]?.hostId ?? null;
  const [tab, setTab] = useState<"requests" | "availability" | "blocks">("requests");
  const [editing, setEditing] = useState<Rule | null | "new">(null);
  const [blocking, setBlocking] = useState(false);
  const [scheduling, setScheduling] = useState(false);

  const bookings = useQuery({
    queryKey: ["appointments", "host", host],
    queryFn: () => get<AppointmentSummary[]>("/api/v1/appointments", { hostId: host!, from: new Date(Date.now() - 864e5).toISOString(), to: new Date(Date.now() + 120 * 864e5).toISOString() }),
    enabled: !!host && tab === "requests",
  });
  const rules = useQuery({ queryKey: ["appt-rules", host], queryFn: () => get<Rule[]>("/api/v1/appointments/availability", { hostId: host! }), enabled: !!host && tab === "availability" });
  const blocks = useQuery({ queryKey: ["appt-blocks", host], queryFn: () => get<Block[]>("/api/v1/appointments/blocks", { hostId: host! }), enabled: !!host && tab === "blocks" });

  if (calendars.isLoading) return <Spinner />;
  if ((calendars.data ?? []).length === 0) {
    return <><PageHeader title="Manage calendar" /><EmptyState title="No calendars to manage">You need hosting permission or a delegation from an authority.</EmptyState></>;
  }
  const current = calendars.data!.find((c) => c.hostId === host)!;
  const pending = (bookings.data ?? []).filter((b) => b.status === "PENDING" || b.status === "RESCHEDULE_PROPOSED");
  const upcoming = (bookings.data ?? []).filter((b) => b.status === "ACCEPTED");

  return (
    <>
      <PageHeader title="Manage calendar" description={current.own ? "Your availability and incoming requests." : `Managing ${current.hostName}'s calendar as their assistant.`}
        actions={<>
          {calendars.data!.length > 1 && (
            <select className="input" aria-label="Calendar" value={host ?? ""} onChange={(e) => setHostId(e.target.value)}>
              {calendars.data!.map((c) => <option key={c.hostId} value={c.hostId}>{c.own ? "My calendar" : c.hostName}</option>)}
            </select>
          )}
          <Button variant="primary" onClick={() => setScheduling(true)}>Schedule meeting</Button>
        </>} />
      <Tabs value={tab} onChange={setTab} tabs={[
        { id: "requests", label: <>Requests {pending.length > 0 && <Badge tone="warning">{pending.length}</Badge>}</> },
        { id: "availability", label: "Weekly availability" }, { id: "blocks", label: "Blocked time" }]} />

      {tab === "requests" && <>
        <Card title="Awaiting response" bodyless>
          <DataTable rows={pending} loading={bookings.isLoading} error={bookings.error} rowKey={(r) => r.id} onRowClick={(r) => navigate(`/appointments/${r.id}`)}
            empty={<div className="card-body muted">Nothing waiting.</div>}
            columns={[
              { key: "startAt", header: "Requested time", render: when },
              { key: "requesterName", header: "From" },
              { key: "title", header: "Subject" },
              { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
              { key: "exp", header: "Reserved until", render: (r) => r.reservationExpiresAt ? fmtDateTime(r.reservationExpiresAt) : "—" },
            ]} />
        </Card>
        <Card title="Upcoming confirmed" bodyless>
          <DataTable rows={upcoming} rowKey={(r) => r.id} onRowClick={(r) => navigate(`/appointments/${r.id}`)}
            empty={<div className="card-body muted">No confirmed meetings.</div>}
            columns={[{ key: "startAt", header: "When", render: when }, { key: "requesterName", header: "With" }, { key: "title", header: "Subject" }]} />
        </Card>
      </>}

      {tab === "availability" && (
        <Card title="Weekly availability" actions={<Button size="sm" onClick={() => setEditing("new")}>Add window</Button>} bodyless>
          <DataTable rows={rules.data} loading={rules.isLoading} error={rules.error} rowKey={(r) => r.id} onRowClick={(r) => setEditing(r)}
            empty={<div className="card-body"><EmptyState title="No availability published">Add office-hour windows so people can book you.</EmptyState></div>}
            columns={[
              { key: "dayOfWeek", header: "Day", render: (r) => DAYS[r.dayOfWeek] },
              { key: "time", header: "Hours", render: (r) => `${r.startTime.slice(0, 5)}–${r.endTime.slice(0, 5)} (${r.timezone})` },
              { key: "slot", header: "Slots", render: (r) => `${r.slotMinutes} min + ${r.bufferMinutes} min buffer, max ${r.maxPerDay}/day` },
              { key: "location", header: "Where", render: (r) => `${r.location ?? "—"} · ${humanize(r.mode)}` },
              { key: "valid", header: "Valid", render: (r) => `${fmtDate(r.validFrom)} → ${r.validTo ? fmtDate(r.validTo) : "ongoing"}` },
              { key: "active", header: "Status", render: (r) => <StatusBadge status={r.active ? "ACTIVE" : "CLOSED"} /> },
            ]} />
        </Card>
      )}

      {tab === "blocks" && (
        <Card title="Blocked time" actions={<Button size="sm" onClick={() => setBlocking(true)}>Block time</Button>} bodyless>
          <DataTable rows={blocks.data} loading={blocks.isLoading} error={blocks.error} rowKey={(r) => r.id}
            empty={<div className="card-body muted">No blocked periods.</div>}
            columns={[
              { key: "startAt", header: "From", render: (r) => fmtDateTime(r.startAt) },
              { key: "endAt", header: "To", render: (r) => fmtDateTime(r.endAt) },
              { key: "reason", header: "Reason", render: (r) => r.reason ?? "—" },
              { key: "x", header: "", render: (r) => <ConfirmButton size="sm" label="Remove" title="Remove blocked time" onConfirm={async () => {
                await del(`/api/v1/appointments/blocks/${r.id}`); qc.invalidateQueries({ queryKey: ["appt-blocks"] }); toast("success", "Removed");
              }} /> },
            ]} />
        </Card>
      )}

      <FormDialog title={editing === "new" ? "Add availability window" : "Edit availability window"} open={editing !== null} onClose={() => setEditing(null)} editing={editing !== "new"}
        fields={[
          { name: "dayOfWeek", label: "Day", type: "select", required: true, options: DAYS.slice(1).map((d, i) => ({ value: String(i + 1), label: d })) },
          { name: "mode", label: "Mode", type: "select", options: ["IN_PERSON", "ONLINE"] },
          { name: "startTime", label: "From", type: "time", required: true },
          { name: "endTime", label: "To", type: "time", required: true },
          { name: "slotMinutes", label: "Slot length (minutes)", type: "number", required: true, min: 5, max: 240 },
          { name: "bufferMinutes", label: "Buffer between slots (minutes)", type: "number", min: 0, max: 120 },
          { name: "maxPerDay", label: "Max bookings per day", type: "number", min: 1, max: 50 },
          { name: "location", label: "Location" },
          { name: "validFrom", label: "Valid from", type: "date", required: true },
          { name: "validTo", label: "Valid to", type: "date" },
          { name: "timezone", label: "Timezone", hint: "IANA name; defaults to the institution's" },
          { name: "active", label: "Active", type: "checkbox" },
        ]}
        initial={editing && editing !== "new" ? { ...editing, dayOfWeek: String(editing.dayOfWeek) }
          : { dayOfWeek: "1", startTime: "14:00", endTime: "16:00", slotMinutes: 30, bufferMinutes: 0, maxPerDay: 6, validFrom: todayIso(), mode: "IN_PERSON", active: true, timezone: me?.institutionTimezone }}
        onSubmit={async (v) => {
          const body = { ...v, hostId: host, dayOfWeek: Number(v.dayOfWeek) };
          if (editing === "new") await post("/api/v1/appointments/availability", body);
          else await put(`/api/v1/appointments/availability/${(editing as Rule).id}`, body);
          qc.invalidateQueries({ queryKey: ["appt-rules"] });
          toast("success", "Availability saved");
        }} />
      <FormDialog title="Block time" open={blocking} onClose={() => setBlocking(false)}
        intro={<p>Existing bookings in this period are not cancelled automatically; you will be told about clashes.</p>}
        fields={[
          { name: "startAt", label: "From", type: "datetime", required: true },
          { name: "endAt", label: "To", type: "datetime", required: true },
          { name: "reason", label: "Reason (private)", span: 2 },
        ]}
        onSubmit={async (v) => {
          await post("/api/v1/appointments/blocks", { hostId: host, reason: v.reason, startAt: new Date(v.startAt).toISOString(), endAt: new Date(v.endAt).toISOString() });
          qc.invalidateQueries({ queryKey: ["appt-blocks"] });
          toast("success", "Time blocked");
        }} />
      <FormDialog title="Schedule a meeting" open={scheduling} onClose={() => setScheduling(false)} wide submitLabel="Schedule"
        intro={<p>Meetings you schedule on this calendar are confirmed immediately. Invited people are notified.</p>}
        fields={[
          { name: "title", label: "Title", required: true, span: 2 },
          { name: "startAt", label: "Start", type: "datetime", required: true },
          { name: "endAt", label: "End", type: "datetime", required: true },
          { name: "participantId", label: "Invite", type: "user", required: true },
          { name: "location", label: "Location" },
          { name: "frequency", label: "Repeat", type: "select", options: [{ value: "", label: "Does not repeat" }, { value: "WEEKLY", label: "Weekly" }, { value: "BIWEEKLY", label: "Every two weeks" }, { value: "MONTHLY", label: "Monthly" }] },
          { name: "occurrences", label: "Occurrences", type: "number", min: 2, max: 26, hidden: (v) => !v.frequency },
          { name: "purpose", label: "Agenda", type: "textarea", span: 2 },
        ]}
        onSubmit={async (v) => {
          const d = await post<AppointmentDetail>("/api/v1/appointments", {
            hostId: host, title: v.title, purpose: v.purpose, location: v.location,
            startAt: new Date(v.startAt).toISOString(), endAt: new Date(v.endAt).toISOString(), participantIds: [v.participantId],
            recurrence: v.frequency ? { frequency: v.frequency, occurrences: Number(v.occurrences || 4) } : undefined,
          });
          toast("success", "Meeting scheduled");
          navigate(`/appointments/${d.summary.id}`);
        }} />
    </>
  );
}
