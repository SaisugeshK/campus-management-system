import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useParams } from "react-router";
import { Printer, Trophy } from "lucide-react";
import { del, get, post, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Badge, Button, Card, ConfirmButton, Details, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtDateTime, humanize } from "../../lib/format";

interface Club { id: string; name: string; kind: string; description: string | null; coordinatorUserId: string | null; coordinatorName: string | null; maxMembers: number | null; active: boolean; members: number; myRole: string | null; canManage: boolean }
interface Event { id: string; clubId: string | null; clubName: string | null; title: string; kind: string; description: string | null; venue: string | null; startsAt: string; endsAt: string; capacity: number | null; registrationDeadline: string | null; status: string; registered: number; waitlisted: number; myStatus: string | null; myCertificateNo: string | null; canManage: boolean; canRegister: boolean }
interface Registration { id: string; studentId: string; rollNo: string; name: string; status: string; registeredAt: string; certificateNo: string | null }
interface Certificate { certificateNo: string; code: string; studentName: string; rollNo: string; eventTitle: string; clubName: string | null; eventDate: string; college: string }

export function ActivitiesPage() {
  const { can } = useAuth();
  const qc = useQueryClient();
  const toast = useToast();
  const [tab, setTab] = useState<"events" | "clubs">("events");
  const [club, setClub] = useState<Club | "new" | null>(null);
  const [creating, setCreating] = useState(false);
  const events = useQuery({ queryKey: ["activity-events"], queryFn: () => get<Event[]>("/api/v1/activities", { includePast: true }) });
  const clubs = useQuery({ queryKey: ["clubs"], queryFn: () => get<Club[]>("/api/v1/clubs") });
  const refresh = () => { qc.invalidateQueries({ queryKey: ["activity-events"] }); qc.invalidateQueries({ queryKey: ["clubs"] }); };
  const organiser = can("activities.manage") || (clubs.data ?? []).some((c) => c.canManage);
  return (
    <>
      <PageHeader title="Clubs & activities" description="Join clubs, register for events and download participation certificates."
        actions={<>
          {can("activities.manage") && <Button onClick={() => setClub("new")}>New club</Button>}
          {organiser && <Button variant="primary" onClick={() => setCreating(true)}>New event</Button>}
        </>} />
      <Tabs value={tab} onChange={setTab} tabs={[{ id: "events", label: "Events" }, { id: "clubs", label: "Clubs" }]} />
      {tab === "events" && (events.isLoading ? <Spinner /> : events.error ? <ErrorBox error={events.error} /> : events.data!.length === 0 ? <EmptyState title="No events yet" /> : (
        <div className="stack">
          {events.data!.map((e) => (
            <Link key={e.id} to={`/activities/${e.id}`} className="post-card">
              <span className="post-icon" aria-hidden="true"><Trophy size={18} /></span>
              <span className="post-main">
                <strong>{e.title}</strong>
                <span className="muted small">{humanize(e.kind)}{e.clubName ? ` · ${e.clubName}` : ""} · {fmtDateTime(e.startsAt)}{e.venue ? ` · ${e.venue}` : ""}{e.capacity ? ` · ${e.registered}/${e.capacity} places` : ""}</span>
              </span>
              {e.myStatus ? <StatusBadge status={e.myStatus} /> : e.status !== "OPEN" && <StatusBadge status={e.status} />}
            </Link>
          ))}
        </div>
      ))}
      {tab === "clubs" && (
        <Card bodyless>
          <DataTable rows={clubs.data ?? []} loading={clubs.isLoading} error={clubs.error} rowKey={(c) => c.id} empty={<EmptyState title="No clubs yet" />} columns={[
            { key: "n", header: "Club", render: (c) => <>{c.name}<span className="muted small"> · {humanize(c.kind)}</span>{c.description && <><br /><span className="muted small">{c.description}</span></>}</> },
            { key: "c", header: "Coordinator", render: (c) => c.coordinatorName ?? "—" },
            { key: "m", header: "Members", render: (c) => `${c.members}${c.maxMembers ? ` / ${c.maxMembers}` : ""}` },
            { key: "x", header: "", render: (c) => <div className="row">
              {c.myRole ? <><Badge tone="success">Member</Badge><ConfirmButton size="sm" label="Leave" title={`Leave ${c.name}?`} onConfirm={async () => { await del(`/api/v1/clubs/${c.id}/members/me`); refresh(); }} /></>
                : can("activities.participate") && c.active && <Button size="sm" onClick={async () => { await post(`/api/v1/clubs/${c.id}/members`, {}); toast("success", `Joined ${c.name}`); refresh(); }}>Join</Button>}
              {c.canManage && <Button size="sm" onClick={() => setClub(c)}>Edit</Button>}
            </div> },
          ]} />
        </Card>
      )}
      <FormDialog title={club === "new" ? "New club" : "Edit club"} open={club !== null} onClose={() => setClub(null)} wide editing={club !== "new"}
        fields={[{ name: "name", label: "Name", required: true }, { name: "kind", label: "Kind", type: "select", required: true, options: ["CLUB", "SPORT", "CULTURAL", "SOCIAL"] },
          { name: "coordinatorUserId", label: "Coordinator", type: "user" }, { name: "maxMembers", label: "Member limit", type: "number", min: 1 },
          { name: "active", label: "Active", type: "checkbox" }, { name: "description", label: "Description", type: "textarea", span: 2 }]}
        initial={club && club !== "new" ? club : { kind: "CLUB", active: true }}
        onSubmit={async (v) => {
          const body = { ...v, coordinatorUserId: v.coordinatorUserId || null, maxMembers: v.maxMembers ? Number(v.maxMembers) : null, active: !!v.active, description: v.description || null };
          if (club === "new") await post("/api/v1/clubs", body); else await put(`/api/v1/clubs/${(club as Club).id}`, body);
          refresh();
        }} />
      <EventEditor open={creating} onClose={() => setCreating(false)} clubs={(clubs.data ?? []).filter((c) => c.canManage)} onSaved={refresh} />
    </>
  );
}

function EventEditor({ open, onClose, clubs, existing, onSaved }: { open: boolean; onClose: () => void; clubs: Club[]; existing?: Event; onSaved: () => void }) {
  const local = (iso?: string | null) => iso ? new Date(new Date(iso).getTime() - new Date().getTimezoneOffset() * 60000).toISOString().slice(0, 16) : "";
  return (
    <FormDialog title={existing ? "Edit event" : "New event"} open={open} onClose={onClose} wide editing={!!existing}
      fields={[
        { name: "title", label: "Title", required: true, span: 2 },
        { name: "clubId", label: "Club", type: "select", options: clubs.map((c) => ({ value: c.id, label: c.name })) },
        { name: "kind", label: "Kind", type: "select", required: true, options: ["EVENT", "COMPETITION", "WORKSHOP", "MATCH", "PERFORMANCE"] },
        { name: "startsAt", label: "Starts", type: "datetime", required: true }, { name: "endsAt", label: "Ends", type: "datetime", required: true },
        { name: "venue", label: "Venue" }, { name: "capacity", label: "Places (empty = no limit)", type: "number", min: 1 },
        { name: "registrationDeadline", label: "Registration closes", type: "datetime" }, { name: "description", label: "Description", type: "textarea", span: 2 },
      ]}
      initial={existing ? { ...existing, startsAt: local(existing.startsAt), endsAt: local(existing.endsAt), registrationDeadline: local(existing.registrationDeadline) } : { kind: "EVENT" }}
      onSubmit={async (v) => {
        const body = { clubId: v.clubId || null, title: v.title, kind: v.kind, description: v.description || null, venue: v.venue || null,
          startsAt: new Date(v.startsAt).toISOString(), endsAt: new Date(v.endsAt).toISOString(), capacity: v.capacity ? Number(v.capacity) : null,
          registrationDeadline: v.registrationDeadline ? new Date(v.registrationDeadline).toISOString() : null };
        if (existing) await put(`/api/v1/activities/${existing.id}`, body); else await post("/api/v1/activities", body);
        onSaved();
      }} />
  );
}

export function ActivityEventPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const toast = useToast();
  const [editing, setEditing] = useState(false);
  const [attended, setAttended] = useState<Set<string>>(new Set());
  const [showCert, setShowCert] = useState(false);
  const q = useQuery({ queryKey: ["activity-event", id], queryFn: () => get<Event>(`/api/v1/activities/${id}`) });
  const regs = useQuery({ queryKey: ["activity-regs", id], queryFn: () => get<Registration[]>(`/api/v1/activities/${id}/registrations`), enabled: !!q.data?.canManage });
  const cert = useQuery({ queryKey: ["activity-cert", id], queryFn: () => get<Certificate>(`/api/v1/activities/${id}/certificate`), enabled: showCert });
  const clubs = useQuery({ queryKey: ["clubs"], queryFn: () => get<Club[]>("/api/v1/clubs"), enabled: editing });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const e = q.data!;
  const refresh = () => { qc.invalidateQueries({ queryKey: ["activity-event", id] }); qc.invalidateQueries({ queryKey: ["activity-regs", id] }); qc.invalidateQueries({ queryKey: ["activity-events"] }); };
  const status = async (s: string) => { await post(`/api/v1/activities/${id}/status`, { status: s }); refresh(); };
  const started = new Date(e.startsAt) <= new Date();
  return (
    <>
      <PageHeader title={e.title} crumbs={<Link to="/activities">Clubs & activities</Link>} description={<>{humanize(e.kind)}{e.clubName ? ` · ${e.clubName}` : ""} · <StatusBadge status={e.status} /></>}
        actions={<>
          {e.canRegister && <Button variant="primary" onClick={async () => { const x = await post<Event>(`/api/v1/activities/${id}/register`, {}); toast("success", x.myStatus === "WAITLISTED" ? "Full — you are on the waitlist" : "Registered"); refresh(); }}>Register</Button>}
          {(e.myStatus === "REGISTERED" || e.myStatus === "WAITLISTED") && ["OPEN", "CLOSED"].includes(e.status) && <ConfirmButton label="Cancel registration" title="Cancel your registration?" onConfirm={async () => { await del(`/api/v1/activities/${id}/register`); refresh(); }} />}
          {e.myCertificateNo && <Button onClick={() => setShowCert(true)}><Printer size={16} aria-hidden="true" /> Certificate</Button>}
          {e.canManage && ["OPEN", "CLOSED"].includes(e.status) && <>
            <Button onClick={() => setEditing(true)}>Edit</Button>
            {e.status === "OPEN" ? <Button onClick={() => status("CLOSED")}>Close registration</Button> : <Button onClick={() => status("OPEN")}>Reopen registration</Button>}
            <ConfirmButton variant="danger" label="Cancel event" title="Cancel this event?" message="Registered students are told." onConfirm={() => status("CANCELLED")} />
          </>}
        </>} />
      <div className="grid-2-1">
        <div className="stack">
          {e.description && <Card title={<h3>About</h3>}><p style={{ whiteSpace: "pre-wrap" }}>{e.description}</p></Card>}
          {e.canManage && (
            <Card title={<h3>Registrations <span className="muted small">{e.registered} registered{e.waitlisted ? ` · ${e.waitlisted} waitlisted` : ""}</span></h3>}
              actions={["OPEN", "CLOSED"].includes(e.status) && started && <ConfirmButton variant="primary" label={`Complete: ${attended.size} attended`} title="Record attendance and complete?"
                message="Ticked students get a participation certificate; other registered students are marked absent. This cannot be changed later."
                onConfirm={async () => { await post(`/api/v1/activities/${id}/complete`, { attended: [...attended] }); toast("success", "Event completed"); refresh(); }} />} bodyless>
              <DataTable rows={regs.data ?? []} loading={regs.isLoading} rowKey={(r) => r.id} empty={<div className="card-body muted">No registrations.</div>} columns={[
                ...(["OPEN", "CLOSED"].includes(e.status) && started ? [{ key: "a", header: "Attended", render: (r: Registration) => r.status === "REGISTERED" &&
                  <input type="checkbox" aria-label={`${r.name} attended`} checked={attended.has(r.studentId)} onChange={(ev) => { const n = new Set(attended); if (ev.target.checked) n.add(r.studentId); else n.delete(r.studentId); setAttended(n); }} /> }] : []),
                { key: "n", header: "Student", render: (r) => <>{r.name}<span className="muted small"> · {r.rollNo}</span></> },
                { key: "s", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
                { key: "c", header: "Certificate", render: (r) => r.certificateNo ?? "—" },
              ]} />
              {!started && ["OPEN", "CLOSED"].includes(e.status) && <p className="card-body muted small">Attendance can be recorded once the event starts.</p>}
            </Card>
          )}
        </div>
        <Card title={<h3>Details</h3>}>
          <Details items={[["Starts", fmtDateTime(e.startsAt)], ["Ends", fmtDateTime(e.endsAt)], ["Venue", e.venue ?? "—"],
            ["Places", e.capacity ? `${e.registered} of ${e.capacity}` : `${e.registered} registered`], ["Registration closes", e.registrationDeadline ? fmtDateTime(e.registrationDeadline) : "When it starts"],
            ...(e.myStatus ? [["You", <StatusBadge status={e.myStatus} />] as [string, React.ReactNode]] : [])]} />
        </Card>
      </div>
      {showCert && cert.data && (
        <article className="certificate">
          <header><h2>{cert.data.college}</h2><h3>Certificate of participation</h3><p className="muted small">No. {cert.data.certificateNo}</p></header>
          <p>This is to certify that <strong>{cert.data.studentName}</strong> ({cert.data.rollNo}) took part in <strong>{cert.data.eventTitle}</strong>{cert.data.clubName ? `, organised by ${cert.data.clubName},` : ""} on {fmtDate(cert.data.eventDate.slice(0, 10))}.</p>
          <footer className="muted small">Verify at {window.location.origin}/api/v1/public/activity-certificates/{cert.data.code}</footer>
          <Button onClick={() => window.print()}><Printer size={16} aria-hidden="true" /> Print</Button>
        </article>
      )}
      {editing && <EventEditor open onClose={() => setEditing(false)} clubs={(clubs.data ?? []).filter((c) => c.canManage)} existing={e} onSaved={refresh} />}
    </>
  );
}
