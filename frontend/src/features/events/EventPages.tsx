import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useParams } from "react-router";
import { CalendarDays, MapPin, Users } from "lucide-react";
import { del, get, post } from "../../api/client";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Badge, Button, Card, ConfirmButton, Details, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { addDays, fmtDate, fmtDateTime, humanize, todayIso } from "../../lib/format";
import { requestTypeLabel } from "../requests/requestForms";

interface EventView {
  id: string; requestId: string; kind: string; title: string; departmentName: string | null; organizerId: string; organizerName: string;
  startDate: string; endDate: string; venue: string | null; capacity: number | null; status: string; cancelReason: string | null;
  participants: number; confirmed: number; myConsent: string | null; canManage: boolean;
}
interface Participant { id: string; studentId: string; studentName: string; rollNo: string; section: string | null; consentStatus: string; consentAt: string | null }
interface EventDetail { event: EventView; participants: Participant[] }

const WITH_STUDENTS = ["EVENT", "INDUSTRIAL_VISIT"];

function when(e: EventView) {
  return e.startDate === e.endDate ? fmtDate(e.startDate) : `${fmtDate(e.startDate)} – ${fmtDate(e.endDate)}`;
}

function monthOf(iso: string) {
  return new Date(`${iso}T00:00:00`).toLocaleDateString(undefined, { month: "long", year: "numeric" });
}

export function EventsPage() {
  const [tab, setTab] = useState<"calendar" | "mine">("calendar");
  const from = todayIso();
  const calendar = useQuery({ queryKey: ["events", from], queryFn: () => get<EventView[]>("/api/v1/events", { from, to: addDays(from, 180) }), enabled: tab === "calendar" });
  const mine = useQuery({ queryKey: ["events", "mine"], queryFn: () => get<EventView[]>("/api/v1/events/mine") });
  const hasTrips = (mine.data?.length ?? 0) > 0;
  const list = tab === "calendar" ? calendar : mine;
  const groups = new Map<string, EventView[]>();
  for (const e of list.data ?? []) {
    const k = monthOf(e.startDate);
    groups.set(k, [...(groups.get(k) ?? []), e]);
  }
  return (
    <>
      <PageHeader title="Events & trips" description="Approved events, guest lectures, industrial visits and staff conference or exam permissions."
        actions={<Link className="btn btn-primary" to="/requests">Request an event</Link>} />
      {hasTrips && <Tabs value={tab} onChange={setTab} tabs={[{ id: "calendar", label: "Upcoming" }, { id: "mine", label: `My trips (${mine.data!.length})` }]} />}
      {list.isLoading ? <Spinner /> : list.error ? <ErrorBox error={list.error} retry={list.refetch} /> : groups.size === 0
        ? <EmptyState title={tab === "mine" ? "You are not on any trip" : "No approved events in the next six months"} /> : (
          <div className="stack">
            {[...groups.entries()].map(([month, events]) => (
              <section key={month} className="stack">
                <h2 className="section-title">{month}</h2>
                {events.map((e) => (
                  <Link key={e.id} to={`/events/${e.id}`} className="post-card">
                    <span className="post-icon" aria-hidden="true"><CalendarDays size={18} /></span>
                    <span className="post-main">
                      <strong>{e.title}</strong>
                      <span className="muted small">
                        {requestTypeLabel(e.kind)} · {when(e)}{e.venue && <> · <MapPin size={12} aria-hidden="true" /> {e.venue}</>}
                        {e.departmentName ? ` · ${e.departmentName}` : ""}
                      </span>
                    </span>
                    {e.status !== "SCHEDULED" && <StatusBadge status={e.status} />}
                    {e.myConsent && <Badge tone={e.myConsent === "CONFIRMED" ? "success" : e.myConsent === "DECLINED" ? "danger" : "warning"}>
                      {e.myConsent === "PENDING" ? "Please confirm" : humanize(e.myConsent)}</Badge>}
                    {e.capacity && e.canManage && <span className="muted small"><Users size={12} aria-hidden="true" /> {e.participants}/{e.capacity}</span>}
                  </Link>
                ))}
              </section>
            ))}
          </div>
        )}
    </>
  );
}

export function EventDetailPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const toast = useToast();
  const [adding, setAdding] = useState(false);
  const q = useQuery({ queryKey: ["event", id], queryFn: () => get<EventDetail>(`/api/v1/events/${id}`) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const { event: e, participants } = q.data!;
  const refresh = () => { qc.invalidateQueries({ queryKey: ["event", id] }); qc.invalidateQueries({ queryKey: ["events"] }); };
  const scheduled = e.status === "SCHEDULED";
  const takesStudents = WITH_STUDENTS.includes(e.kind);
  const consent = async (confirm: boolean) => { await post(`/api/v1/events/${id}/consent`, { confirm }); toast("success", confirm ? "Confirmed" : "Declined"); refresh(); };
  return (
    <>
      <PageHeader title={e.title} crumbs={<Link to="/events">Events & trips</Link>}
        description={<>{requestTypeLabel(e.kind)} · {when(e)} · organised by {e.organizerName}</>}
        actions={<>
          {e.myConsent && scheduled && <>
            <Button variant="primary" disabled={e.myConsent === "CONFIRMED"} onClick={() => consent(true)}>I will take part</Button>
            <Button disabled={e.myConsent === "DECLINED"} onClick={() => consent(false)}>I can't take part</Button>
          </>}
          {e.canManage && scheduled && takesStudents && <Button onClick={() => setAdding(true)}>Add students</Button>}
          {e.canManage && scheduled && <ConfirmButton variant="danger" label="Cancel event" title="Cancel this event?" requireReason confirmLabel="Cancel event"
            message="Students on it are told. The approval history is kept." onConfirm={async (reason) => { await post(`/api/v1/events/${id}/cancel`, { reason }); refresh(); }} />}
        </>} />
      {!scheduled && <p className="alert alert-warning">This event is {humanize(e.status).toLowerCase()}{e.cancelReason ? `: ${e.cancelReason}` : ""}.</p>}
      <div className="grid-2-1">
        <div className="stack">
          {e.canManage && takesStudents ? (
            <Card title={<h3>Participants <span className="muted small">{e.participants}{e.capacity ? ` of ${e.capacity} approved` : ""} · {e.confirmed} confirmed</span></h3>} bodyless>
              <DataTable rows={participants} rowKey={(r) => r.id} empty={<div className="card-body muted">No students added yet.</div>} columns={[
                { key: "roll", header: "Roll no", render: (r) => r.rollNo },
                { key: "name", header: "Student", render: (r) => r.studentName },
                { key: "section", header: "Section", render: (r) => r.section ?? "—" },
                { key: "consent", header: "Response", render: (r) => <><StatusBadge status={r.consentStatus} />{r.consentAt && <span className="muted small"> {fmtDateTime(r.consentAt)}</span>}</> },
                { key: "x", header: "", render: (r) => scheduled && <ConfirmButton size="sm" label="Remove" title={`Remove ${r.studentName}?`}
                  onConfirm={async () => { await del(`/api/v1/events/${id}/participants/${r.id}`); refresh(); }} /> },
              ]} />
            </Card>
          ) : (
            <Card title={<h3>About</h3>}>
              <p className="muted">{e.myConsent ? "You have been added to this event by the organizer. Let them know whether you will take part." : "This event was approved through the college's permission workflow."}</p>
            </Card>
          )}
        </div>
        <Card title={<h3>Details</h3>}>
          <Details items={[
            ["Kind", requestTypeLabel(e.kind)], ["When", when(e)], ["Where", e.venue ?? "—"], ["Department", e.departmentName ?? "—"],
            ["Organizer", e.organizerName], ["Status", <StatusBadge status={e.status} />],
            ...(e.capacity ? [["Approved for", `${e.capacity} students`] as [string, React.ReactNode]] : []),
            ...(e.canManage ? [["Approval", <Link to={`/requests/${e.requestId}`}>View request</Link>] as [string, React.ReactNode]] : []),
          ]} />
        </Card>
      </div>
      <FormDialog title="Add students" open={adding} onClose={() => setAdding(false)} submitLabel="Add"
        fields={[
          { name: "sectionId", label: "Whole section", type: "select", optionsFrom: { endpoint: "/api/v1/college/sections", label: (r: any) => r.label ?? r.name } },
          { name: "students", label: "Or pick students", type: "multiselect", optionsFrom: { endpoint: "/api/v1/students", query: { status: "ACTIVE", size: 200 }, label: (r: any) => `${r.rollNo} · ${r.fullName}` } },
        ]}
        initial={{}}
        intro={e.capacity ? <p className="muted small">{e.capacity - e.participants} place(s) left on the approval.</p> : undefined}
        onSubmit={async (v) => {
          await post(`/api/v1/events/${id}/participants`, { sectionId: v.sectionId || null, studentIds: v.students ?? [] });
          toast("success", "Students added and notified");
          refresh();
        }} />
    </>
  );
}
