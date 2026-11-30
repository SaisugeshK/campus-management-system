import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router";
import { Lock } from "lucide-react";
import { get, post, put } from "../../api/client";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Badge, Button, Card, Details, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtDateTime, fmtNumber, humanize, todayIso } from "../../lib/format";

interface MenteeRow { studentId: string; rollNo: string; name: string; section: string | null; adviserName: string | null; lastMeeting: string | null; openFollowUps: number; nextFollowUp: string | null; cgpa: number | null; backlogs: number }
interface Meeting { id: string; metOn: string; mode: string; summary: string; actions: string | null; adviserNotes: string | null; followUpOn: string | null; followUpStatus: string; followUpNote: string | null; mentorName: string; version: number }
interface Note { id: string; category: string; note: string; authorName: string; createdAt: string }
interface MenteeDetail { studentId: string; rollNo: string; name: string; program: string; section: string | null; adviserName: string | null; cgpa: number | null; earnedCredits: number; backlogs: number; meetings: Meeting[]; counselling: Note[]; canRecord: boolean; canSeeConfidential: boolean; canWriteConfidential: boolean }
interface MyMentoring { adviserName: string | null; adviserEmail: string | null; meetings: Meeting[] }

export function MenteesPage() {
  const navigate = useNavigate();
  const q = useQuery({ queryKey: ["mentees"], queryFn: () => get<MenteeRow[]>("/api/v1/mentoring/mentees") });
  return (
    <>
      <PageHeader title="Mentoring" description="Your advisees: meetings, agreed actions and follow-ups." />
      <Card bodyless>
        <DataTable rows={q.data ?? []} loading={q.isLoading} error={q.error} rowKey={(r) => r.studentId} onRowClick={(r) => navigate(`/mentoring/students/${r.studentId}`)}
          empty={<EmptyState title="No advisees assigned to you" />} columns={[
            { key: "roll", header: "Roll no", render: (r) => r.rollNo },
            { key: "name", header: "Student", render: (r) => <>{r.name}{r.section && <span className="muted small"> · {r.section}</span>}</> },
            { key: "last", header: "Last meeting", render: (r) => r.lastMeeting ? fmtDate(r.lastMeeting) : <Badge tone="warning">None yet</Badge> },
            { key: "follow", header: "Follow-ups", render: (r) => r.openFollowUps > 0 ? <Badge tone={r.nextFollowUp && r.nextFollowUp < todayIso() ? "danger" : "info"}>{r.openFollowUps} open · {fmtDate(r.nextFollowUp)}</Badge> : <span className="muted">—</span> },
            { key: "cgpa", header: "CGPA", render: (r) => r.cgpa !== null ? fmtNumber(r.cgpa, 2) : <span className="muted">—</span> },
            { key: "backlogs", header: "Backlogs", render: (r) => r.backlogs > 0 ? <Badge tone="danger">{r.backlogs}</Badge> : "0" },
          ]} />
      </Card>
    </>
  );
}

function MeetingCard({ m, canEdit, onFollowUp }: { m: Meeting; canEdit: boolean; onFollowUp?: (m: Meeting) => void }) {
  return (
    <Card title={<h3>{fmtDate(m.metOn)} <span className="muted small">· {humanize(m.mode)} · {m.mentorName}</span></h3>}
      actions={canEdit && m.followUpStatus === "OPEN" && onFollowUp && <Button size="sm" onClick={() => onFollowUp(m)}>Close follow-up</Button>}>
      <div className="stack">
        <p style={{ whiteSpace: "pre-wrap" }}>{m.summary}</p>
        {m.actions && <p><strong>Agreed actions:</strong> {m.actions}</p>}
        {m.adviserNotes && <p className="muted small"><Lock size={12} aria-hidden="true" /> Adviser notes (not shown to the student): {m.adviserNotes}</p>}
        {m.followUpStatus !== "NONE" && <p className="small">Follow-up {fmtDate(m.followUpOn)}: <StatusBadge status={m.followUpStatus === "DONE" ? "COMPLETED" : "OPEN"} />{m.followUpNote ? ` — ${m.followUpNote}` : ""}</p>}
      </div>
    </Card>
  );
}

export function MenteePage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const toast = useToast();
  const [recording, setRecording] = useState(false);
  const [noting, setNoting] = useState(false);
  const [closing, setClosing] = useState<Meeting | null>(null);
  const q = useQuery({ queryKey: ["mentee", id], queryFn: () => get<MenteeDetail>(`/api/v1/mentoring/students/${id}`) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const d = q.data!;
  const done = (x: MenteeDetail) => qc.setQueryData(["mentee", id], x);
  return (
    <>
      <PageHeader title={d.name} crumbs={<Link to="/mentoring">Mentoring</Link>} description={<>{d.rollNo} · {d.program}{d.section ? ` · ${d.section}` : ""}</>}
        actions={<>
          {d.canWriteConfidential && <Button onClick={() => setNoting(true)}><Lock size={14} aria-hidden="true" /> Confidential note</Button>}
          {d.canRecord && <Button variant="primary" onClick={() => setRecording(true)}>Record meeting</Button>}
        </>} />
      <div className="grid-2-1">
        <div className="stack">
          {d.meetings.length === 0 ? <EmptyState title="No meetings recorded yet" /> : d.meetings.map((m) => <MeetingCard key={m.id} m={m} canEdit={d.canRecord} onFollowUp={setClosing} />)}
        </div>
        <div className="stack">
          <Card title={<h3>Academic standing</h3>}>
            <Details items={[["Adviser", d.adviserName ?? "—"], ["CGPA", d.cgpa !== null ? fmtNumber(d.cgpa, 2) : "No semester results yet"],
              ["Credits earned", fmtNumber(d.earnedCredits, 1)], ["Open backlogs", d.backlogs]]} />
          </Card>
          <Card title={<h3><Lock size={14} aria-hidden="true" /> Confidential counselling</h3>}>
            {d.counselling.length === 0
              ? <p className="muted small">{d.canSeeConfidential ? "No notes." : "You see only notes you wrote. Counsellors see all notes; every view is logged."}</p>
              : <ul className="plain-list small">{d.counselling.map((n) => <li key={n.id}><strong>{humanize(n.category)}</strong> · {fmtDateTime(n.createdAt)} · {n.authorName}<br />{n.note}</li>)}</ul>}
          </Card>
        </div>
      </div>
      <FormDialog title="Record meeting" open={recording} onClose={() => setRecording(false)} wide
        fields={[
          { name: "metOn", label: "Date", type: "date", required: true },
          { name: "mode", label: "Mode", type: "select", required: true, options: ["IN_PERSON", "ONLINE", "PHONE"] },
          { name: "summary", label: "Summary (shared with the student)", type: "textarea", required: true, span: 2 },
          { name: "actions", label: "Agreed actions (shared)", type: "textarea", span: 2 },
          { name: "adviserNotes", label: "Adviser notes (not shared)", type: "textarea", span: 2 },
          { name: "followUpOn", label: "Follow up on", type: "date" },
        ]}
        initial={{ metOn: todayIso(), mode: "IN_PERSON" }}
        onSubmit={async (v) => { done(await post<MenteeDetail>(`/api/v1/mentoring/students/${id}/meetings`, { ...v, followUpOn: v.followUpOn || null })); toast("success", "Meeting recorded"); }} />
      <FormDialog title="Confidential counselling note" open={noting} onClose={() => setNoting(false)} wide submitLabel="Save note"
        intro={<p className="muted small">Only you and counsellors can read this. Each view is recorded in the audit log.</p>}
        fields={[
          { name: "category", label: "Category", type: "select", required: true, options: ["ACADEMIC", "PERSONAL", "WELLBEING", "CAREER", "GENERAL"] },
          { name: "note", label: "Note", type: "textarea", required: true, span: 2 },
        ]}
        initial={{ category: "GENERAL" }}
        onSubmit={async (v) => { done(await post<MenteeDetail>(`/api/v1/mentoring/students/${id}/counselling`, v)); }} />
      <FormDialog title="Close follow-up" open={closing !== null} onClose={() => setClosing(null)} submitLabel="Mark done"
        fields={[{ name: "note", label: "Outcome", type: "textarea", span: 2 }]} initial={{}}
        onSubmit={async (v) => { done(await put<MenteeDetail>(`/api/v1/mentoring/meetings/${closing!.id}/follow-up`, { status: "DONE", note: v.note || null, version: closing!.version })); }} />
    </>
  );
}

export function MyMentoringPage() {
  const q = useQuery({ queryKey: ["my-mentoring"], queryFn: () => get<MyMentoring>("/api/v1/mentoring/me") });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const d = q.data!;
  return (
    <>
      <PageHeader title="My adviser" description={d.adviserName ? <>{d.adviserName}{d.adviserEmail && <> · <a href={`mailto:${d.adviserEmail}`}>{d.adviserEmail}</a></>}</> : "No adviser assigned yet."}
        actions={<Link className="btn" to="/appointments/book">Book a meeting</Link>} />
      {d.meetings.length === 0 ? <EmptyState title="No meetings yet" /> : <div className="stack">{d.meetings.map((m) => <MeetingCard key={m.id} m={m} canEdit={false} />)}</div>}
    </>
  );
}
