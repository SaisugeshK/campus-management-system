import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ApiError, get, post, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Badge, Button, Card, EmptyState, PageHeader, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDateTime } from "../../lib/format";

interface Profile { id: string; fullName: string; email: string | null; graduationYear: number; program: string | null; currentOrg: string | null; jobTitle: string | null; city: string | null; linkedinUrl: string | null; consentDirectory: boolean; consentContact: boolean; mentorAvailable: boolean; mine: boolean }
interface Event { id: string; title: string; description: string | null; venue: string | null; startsAt: string; going: number; myRsvp: string | null }
interface Mentoring { id: string; profileId: string; alumnusName: string; studentName: string; contactEmail: string | null; message: string; status: string; createdAt: string }

export function AlumniPage() {
  const { can, me: account } = useAuth();
  const qc = useQueryClient();
  const toast = useToast();
  const [tab, setTab] = useState<"directory" | "events" | "mentoring" | "profile">("directory");
  const [q, setQ] = useState("");
  const [asking, setAsking] = useState<Profile | null>(null);
  const [editing, setEditing] = useState(false);
  const [creating, setCreating] = useState(false);
  const [adding, setAdding] = useState(false);
  const me = useQuery({ queryKey: ["alumni-me"], queryFn: () => get<Profile>("/api/v1/alumni/me"), retry: false });
  const isAlumnus = !!me.data;
  const dir = useQuery({ queryKey: ["alumni-dir", q], queryFn: () => get<Profile[]>("/api/v1/alumni/directory", { q: q || undefined }), enabled: tab === "directory" });
  const events = useQuery({ queryKey: ["alumni-events"], queryFn: () => get<Event[]>("/api/v1/alumni/events"), enabled: tab === "events" });
  const mentoring = useQuery({ queryKey: ["alumni-mentoring"], queryFn: () => get<Mentoring[]>("/api/v1/alumni/mentoring"), enabled: tab === "mentoring" });
  const refresh = () => qc.invalidateQueries({ predicate: (x) => String(x.queryKey[0]).startsWith("alumni") });
  const tabs: { id: typeof tab; label: string }[] = [{ id: "directory", label: "Directory" }, { id: "events", label: "Events" }, { id: "mentoring", label: "Mentoring" }];
  if (isAlumnus) tabs.push({ id: "profile", label: "My profile" });
  // Current students (not graduates) can ask alumni for mentoring.
  const student = !!account?.links?.studentId && me.error instanceof ApiError && me.error.status === 404;
  return (
    <>
      <PageHeader title="Alumni" description="Stay in touch: the directory lists only alumni who chose to be listed, and shows contact details only with their consent."
        actions={<>
          {can("alumni.manage") && <><Button onClick={() => setAdding(true)}>Add alumnus</Button><Button variant="primary" onClick={() => setCreating(true)}>New event</Button></>}
        </>} />
      <Tabs value={tab} onChange={setTab} tabs={tabs} />
      {tab === "directory" && (
        <div className="stack">
          <input className="input" placeholder="Search by name, company or city" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Search alumni" />
          <Card bodyless>
            <DataTable rows={dir.data ?? []} loading={dir.isLoading} error={dir.error} rowKey={(p) => p.id} empty={<EmptyState title="No alumni listed yet" />} columns={[
              { key: "n", header: "Name", render: (p) => <>{p.fullName}<span className="muted small"> · {p.graduationYear}{p.program ? ` · ${p.program}` : ""}</span></> },
              { key: "w", header: "Now", render: (p) => [p.jobTitle, p.currentOrg, p.city].filter(Boolean).join(" · ") || "—" },
              { key: "c", header: "Contact", render: (p) => p.email ? <a href={`mailto:${p.email}`}>{p.email}</a> : p.linkedinUrl ? <a href={p.linkedinUrl} target="_blank" rel="noreferrer noopener">LinkedIn</a> : <span className="muted">Private</span> },
              { key: "m", header: "", render: (p) => p.mentorAvailable && (student ? <Button size="sm" onClick={() => setAsking(p)}>Ask for mentoring</Button> : <Badge tone="info">Mentor</Badge>) },
            ]} />
          </Card>
        </div>
      )}
      {tab === "events" && (
        <Card bodyless>
          <DataTable rows={events.data ?? []} loading={events.isLoading} rowKey={(e) => e.id} empty={<EmptyState title="No alumni events" />} columns={[
            { key: "t", header: "Event", render: (e) => <>{e.title}{e.venue && <span className="muted small"> · {e.venue}</span>}</> },
            { key: "w", header: "When", render: (e) => fmtDateTime(e.startsAt) },
            { key: "g", header: "Going", render: (e) => e.going },
            { key: "x", header: "", render: (e) => isAlumnus && <div className="row">
              <Button size="sm" variant={e.myRsvp === "GOING" ? "primary" : "default"} onClick={async () => { await post(`/api/v1/alumni/events/${e.id}/rsvp`, { status: "GOING" }); refresh(); }}>Going</Button>
              <Button size="sm" variant={e.myRsvp === "NOT_GOING" ? "primary" : "default"} onClick={async () => { await post(`/api/v1/alumni/events/${e.id}/rsvp`, { status: "NOT_GOING" }); refresh(); }}>Not going</Button>
            </div> },
          ]} />
        </Card>
      )}
      {tab === "mentoring" && (
        <Card bodyless>
          <DataTable rows={mentoring.data ?? []} loading={mentoring.isLoading} rowKey={(m) => m.id} empty={<EmptyState title="No mentoring requests" />} columns={[
            { key: "w", header: isAlumnus ? "Student" : "Alumnus", render: (m) => isAlumnus ? m.studentName : m.alumnusName },
            { key: "m", header: "Message", render: (m) => m.message },
            { key: "s", header: "Status", render: (m) => <><StatusBadge status={m.status} />{m.contactEmail && <> · <a href={`mailto:${m.contactEmail}`}>{m.contactEmail}</a></>}</> },
            { key: "x", header: "", render: (m) => isAlumnus && m.status === "PENDING" && <div className="row">
              <Button size="sm" variant="primary" onClick={async () => { await post(`/api/v1/alumni/mentoring/${m.id}/decision`, { accept: true }); toast("success", "Accepted — you can now email each other"); refresh(); }}>Accept</Button>
              <Button size="sm" onClick={async () => { await post(`/api/v1/alumni/mentoring/${m.id}/decision`, { accept: false }); refresh(); }}>Decline</Button>
            </div> },
          ]} />
        </Card>
      )}
      {tab === "profile" && me.data && (
        <Card title={<h3>{me.data.fullName} <span className="muted small">· {me.data.graduationYear}</span></h3>} actions={<Button onClick={() => setEditing(true)}>Edit</Button>}>
          <p>{[me.data.jobTitle, me.data.currentOrg, me.data.city].filter(Boolean).join(" · ") || <span className="muted">Tell us what you do now.</span>}</p>
          <ul className="plain-list small">
            <li>Listed in the directory: <strong>{me.data.consentDirectory ? "yes" : "no"}</strong></li>
            <li>Email shown to members: <strong>{me.data.consentContact ? "yes" : "no"}</strong></li>
            <li>Offering mentoring to students: <strong>{me.data.mentorAvailable ? "yes" : "no"}</strong></li>
          </ul>
        </Card>
      )}
      {me.data && <FormDialog title="My alumni profile" open={editing} onClose={() => setEditing(false)} wide editing
        intro={<p className="muted small">You choose what others see. You can change this at any time.</p>}
        fields={[{ name: "jobTitle", label: "Job title" }, { name: "currentOrg", label: "Organisation" }, { name: "city", label: "City" }, { name: "linkedinUrl", label: "LinkedIn URL" },
          { name: "consentDirectory", label: "List me in the alumni directory", type: "checkbox" }, { name: "consentContact", label: "Show my email to members", type: "checkbox" },
          { name: "mentorAvailable", label: "I can mentor current students", type: "checkbox" }]}
        initial={me.data}
        onSubmit={async (v) => { await put("/api/v1/alumni/me", { ...v, consentDirectory: !!v.consentDirectory, consentContact: !!v.consentContact, mentorAvailable: !!v.mentorAvailable }); refresh(); }} />}
      <FormDialog title={`Ask ${asking?.fullName ?? ""} for mentoring`} open={asking !== null} onClose={() => setAsking(null)} submitLabel="Send"
        intro={<p className="muted small">If they accept, you will see each other's email.</p>}
        fields={[{ name: "message", label: "What would you like help with?", type: "textarea", required: true, span: 2 }]} initial={{}}
        onSubmit={async (v) => { await post("/api/v1/alumni/mentoring", { profileId: asking!.id, message: v.message }); toast("success", "Request sent"); refresh(); }} />
      <FormDialog title="New alumni event" open={creating} onClose={() => setCreating(false)} wide
        fields={[{ name: "title", label: "Title", required: true, span: 2 }, { name: "startsAt", label: "When", type: "datetime", required: true }, { name: "venue", label: "Venue" },
          { name: "description", label: "Description", type: "textarea", span: 2 }]} initial={{}}
        onSubmit={async (v) => { await post("/api/v1/alumni/events", { ...v, startsAt: new Date(v.startsAt).toISOString(), venue: v.venue || null, description: v.description || null }); refresh(); }} />
      <FormDialog title="Add alumnus (graduated before this system)" open={adding} onClose={() => setAdding(false)}
        fields={[{ name: "fullName", label: "Name", required: true }, { name: "email", label: "Email", type: "email", required: true },
          { name: "graduationYear", label: "Graduation year", type: "number", required: true, min: 1950, max: 2100 },
          { name: "programId", label: "Programme", type: "select", optionsFrom: { endpoint: "/api/v1/college/programs", label: "name" } }]}
        initial={{}}
        onSubmit={async (v) => { await post("/api/v1/alumni/profiles", { ...v, graduationYear: Number(v.graduationYear), programId: v.programId || null }); refresh(); }} />
    </>
  );
}
