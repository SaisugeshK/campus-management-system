import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router";
import { BookOpen, ClipboardList, Users } from "lucide-react";
import { del, get, post, put } from "../../api/client";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Attachments } from "../../components/Attachments";
import { Badge, Button, Card, ConfirmButton, Details, Dialog, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtDateTime, fmtNumber, humanize } from "../../lib/format";

// ================================================================== types

interface CourseCard { offeringId: string; subjectCode: string; subjectName: string; sectionName: string; teacherName: string; materials: number; openAssignments: number; myRole: string }
interface Material { id: string; offeringId: string; title: string; description: string | null; kind: string; url: string | null; unitNo: number | null; published: boolean; visibleFrom: string | null; createdAt: string }
interface AssignmentView { id: string; offeringId: string; title: string; instructions: string | null; dueAt: string; lateUntil: string | null; maxMarks: number; status: string; submissions: number; graded: number; mySubmissionStatus: string | null; myMarks: number | null }
interface CourseDetail { offeringId: string; label: string; teacherName: string; canManage: boolean; materials: Material[]; assignments: AssignmentView[]; lessonPlanPercent: number }
interface SubmissionView { id: string; studentId: string; rollNo: string; studentName: string; textAnswer: string | null; submittedAt: string; late: boolean; status: string; marks: number | null; feedback: string | null; gradedAt: string | null }
interface AssignmentDetail { assignment: AssignmentView; canManage: boolean; canSubmit: boolean; acceptsUntil: string | null; mySubmission: SubmissionView | null; roster: { studentId: string; rollNo: string; studentName: string; submission: SubmissionView | null }[] }
interface LessonItem { id: string; offeringId: string; unitNo: number; topic: string; plannedDate: string | null; hours: number; outcomeCodes: string | null; status: string; completedOn: string | null; notes: string | null }
interface LessonPlan { offeringId: string; offeringLabel: string; planned: number; done: number; percentDone: number; items: LessonItem[]; canEdit: boolean }

// ================================================================== courses

export function CoursesPage() {
  const q = useQuery({ queryKey: ["courses"], queryFn: () => get<CourseCard[]>("/api/v1/courses") });
  return (
    <>
      <PageHeader title="My courses" description="Your classes this semester: materials, assignments and the lesson plan." />
      {q.isLoading ? <Spinner /> : <ErrorBox error={q.error} />}
      {q.data && (q.data.length === 0 ? <EmptyState title="No courses this semester" /> : (
        <div className="course-grid">
          {q.data.map((c) => (
            <Link key={c.offeringId} to={`/courses/${c.offeringId}`} className="course-card">
              <span className="course-code">{c.subjectCode}</span>
              <strong>{c.subjectName}</strong>
              <span className="muted small">{c.sectionName}{c.myRole === "STUDENT" ? ` · ${c.teacherName}` : ""}</span>
              <span className="course-meta">
                <span><BookOpen size={14} aria-hidden="true" /> {c.materials} materials</span>
                <span><ClipboardList size={14} aria-hidden="true" /> {c.openAssignments} open</span>
              </span>
            </Link>
          ))}
        </div>
      ))}
    </>
  );
}

export function CoursePage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const toast = useToast();
  const navigate = useNavigate();
  const [tab, setTab] = useState<"materials" | "assignments" | "plan">("materials");
  const [material, setMaterial] = useState<Material | "new" | null>(null);
  const [assigning, setAssigning] = useState(false);
  const q = useQuery({ queryKey: ["course", id], queryFn: () => get<CourseDetail>(`/api/v1/courses/${id}`) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const d = q.data!;
  const refresh = () => qc.invalidateQueries({ queryKey: ["course", id] });
  return (
    <>
      <PageHeader title={d.label.split(" — ")[0]} crumbs={<Link to="/courses">My courses</Link>}
        description={<>{d.label.split(" — ")[1]} · {d.teacherName} · lesson plan {fmtNumber(d.lessonPlanPercent, 0)}% covered</>}
        actions={d.canManage && <>
          <Button onClick={() => setMaterial("new")}>Add material</Button>
          <Button variant="primary" onClick={() => setAssigning(true)}>New assignment</Button>
        </>} />
      <Tabs value={tab} onChange={setTab} tabs={[{ id: "materials", label: `Materials (${d.materials.length})` }, { id: "assignments", label: `Assignments (${d.assignments.length})` }, { id: "plan", label: "Lesson plan" }]} />
      {tab === "materials" && (d.materials.length === 0 ? <EmptyState title="No materials yet" /> : (
        <div className="stack">
          {d.materials.map((m) => (
            <Card key={m.id} title={<h3>{m.title} <Badge>{humanize(m.kind)}</Badge>{m.unitNo && <span className="muted small"> Unit {m.unitNo}</span>}{d.canManage && !m.published && <> <Badge tone="warning">Draft</Badge></>}</h3>}
              actions={d.canManage && <>
                <Button size="sm" onClick={() => setMaterial(m)}>Edit</Button>
                <ConfirmButton size="sm" variant="danger" label="Delete" title="Delete material?" onConfirm={async () => { await del(`/api/v1/materials/${m.id}`); refresh(); }} />
              </>}>
              <div className="stack">
                {m.description && <p style={{ whiteSpace: "pre-wrap" }}>{m.description}</p>}
                {m.url && <p><a href={m.url} target="_blank" rel="noreferrer noopener">{m.url}</a></p>}
                <Attachments entityType="LearningMaterial" entityId={m.id} canUpload={d.canManage} />
              </div>
            </Card>
          ))}
        </div>
      ))}
      {tab === "assignments" && (
        <Card bodyless>
          <DataTable rows={d.assignments} rowKey={(r) => r.id} onRowClick={(r) => navigate(`/assignments/${r.id}`)} empty={<EmptyState title="No assignments" />} columns={[
            { key: "title", header: "Assignment" },
            { key: "dueAt", header: "Due", render: (r) => fmtDateTime(r.dueAt) },
            { key: "max", header: "Marks", render: (r) => d.canManage ? `out of ${r.maxMarks}` : r.myMarks !== null ? `${r.myMarks} / ${r.maxMarks}` : `out of ${r.maxMarks}` },
            ...(d.canManage
              ? [{ key: "subs", header: "Submitted", render: (r: AssignmentView) => `${r.submissions} (${r.graded} graded)` }]
              : [{ key: "mine", header: "My work", render: (r: AssignmentView) => r.mySubmissionStatus ? <StatusBadge status={r.mySubmissionStatus} /> : <Badge tone="warning">Not submitted</Badge> }]),
            { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
          ]} />
        </Card>
      )}
      {tab === "plan" && <LessonPlanView offeringId={d.offeringId} />}

      <FormDialog title={material === "new" ? "Add material" : "Edit material"} open={material !== null} onClose={() => setMaterial(null)} wide editing={material !== "new"}
        fields={[
          { name: "title", label: "Title", required: true, span: 2 },
          { name: "kind", label: "Type", type: "select", required: true, options: ["NOTE", "SLIDES", "READING", "LINK", "VIDEO"] },
          { name: "unitNo", label: "Unit", type: "number", min: 1, max: 20 },
          { name: "url", label: "Link (for links and videos)", span: 2, placeholder: "https://…" },
          { name: "description", label: "Description", type: "textarea", span: 2 },
          { name: "published", label: "Visible to students", type: "checkbox" },
          { name: "visibleFrom", label: "Visible from (optional)", type: "datetime" },
        ]}
        initial={material && material !== "new" ? { ...material, visibleFrom: material.visibleFrom?.slice(0, 16) } : { kind: "NOTE", published: true }}
        intro={<p className="muted small">Attach files after saving.</p>}
        onSubmit={async (v) => {
          const body = { ...v, offeringId: d.offeringId, unitNo: v.unitNo ? Number(v.unitNo) : null, visibleFrom: v.visibleFrom ? new Date(v.visibleFrom).toISOString() : null };
          if (material === "new") await post("/api/v1/materials", body); else await put(`/api/v1/materials/${(material as Material).id}`, body);
          toast("success", "Saved");
          refresh();
        }} />
      <FormDialog title="New assignment" open={assigning} onClose={() => setAssigning(false)} wide submitLabel="Create draft"
        fields={[
          { name: "title", label: "Title", required: true, span: 2 },
          { name: "dueAt", label: "Due", type: "datetime", required: true },
          { name: "lateUntil", label: "Accept late work until", type: "datetime" },
          { name: "maxMarks", label: "Maximum marks", type: "number", required: true, min: 1, max: 1000 },
          { name: "instructions", label: "Instructions", type: "textarea", span: 2 },
        ]}
        initial={{ maxMarks: 10 }}
        onSubmit={async (v) => {
          const a = await post<AssignmentView>("/api/v1/assignments", { ...v, offeringId: d.offeringId, dueAt: new Date(v.dueAt).toISOString(),
            lateUntil: v.lateUntil ? new Date(v.lateUntil).toISOString() : null });
          navigate(`/assignments/${a.id}`);
        }} />
    </>
  );
}

function LessonPlanView({ offeringId }: { offeringId: string }) {
  const qc = useQueryClient();
  const [editing, setEditing] = useState<LessonItem | "new" | null>(null);
  const q = useQuery({ queryKey: ["lesson-plan", offeringId], queryFn: () => get<LessonPlan>("/api/v1/lesson-plans", { offeringId }) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} />;
  const p = q.data!;
  const refresh = () => { qc.invalidateQueries({ queryKey: ["lesson-plan", offeringId] }); qc.invalidateQueries({ queryKey: ["course"] }); };
  return (
    <Card title={<h3>Lesson plan <span className="muted small">{p.done} of {p.planned} topics done ({fmtNumber(p.percentDone, 0)}%)</span></h3>}
      actions={p.canEdit && <Button size="sm" onClick={() => setEditing("new")}>Add topic</Button>} bodyless>
      <div className="card-body"><div className="progress" role="progressbar" aria-valuenow={p.percentDone} aria-valuemin={0} aria-valuemax={100}><span style={{ width: `${p.percentDone}%` }} /></div></div>
      <DataTable rows={p.items} rowKey={(r) => r.id} empty={<div className="card-body muted">No topics planned.</div>} columns={[
        { key: "unit", header: "Unit", render: (r) => r.unitNo },
        { key: "topic", header: "Topic", render: (r) => <>{r.topic}{r.outcomeCodes && <span className="muted small"> · {r.outcomeCodes}</span>}</> },
        { key: "date", header: "Planned", render: (r) => fmtDate(r.plannedDate) },
        { key: "hours", header: "Hours", render: (r) => fmtNumber(r.hours, 1) },
        { key: "status", header: "Status", render: (r) => <><StatusBadge status={r.status === "DONE" ? "COMPLETED" : r.status} />{r.completedOn && <span className="muted small"> {fmtDate(r.completedOn)}</span>}</> },
        { key: "x", header: "", render: (r) => p.canEdit && <div className="row">
          {r.status !== "DONE" && <Button size="sm" onClick={async () => { await post(`/api/v1/lesson-plans/${r.id}/status`, { status: "DONE" }); refresh(); }}>Mark done</Button>}
          <Button size="sm" onClick={() => setEditing(r)}>Edit</Button>
        </div> },
      ]} />
      <FormDialog title={editing === "new" ? "Add topic" : "Edit topic"} open={editing !== null} onClose={() => setEditing(null)} editing={editing !== "new"}
        fields={[
          { name: "topic", label: "Topic", required: true, span: 2 },
          { name: "unitNo", label: "Unit", type: "number", min: 1, max: 20 },
          { name: "plannedDate", label: "Planned date", type: "date" },
          { name: "hours", label: "Hours", type: "number", min: 0.5, max: 20, step: 0.5 },
          { name: "outcomeCodes", label: "Outcomes covered", placeholder: "CO1, CO2" },
          { name: "notes", label: "Notes", type: "textarea", span: 2 },
        ]}
        initial={editing && editing !== "new" ? editing : { unitNo: 1, hours: 1 }}
        onSubmit={async (v) => {
          const body = { ...v, offeringId, unitNo: Number(v.unitNo || 1), hours: v.hours ? Number(v.hours) : 1 };
          if (editing === "new") await post("/api/v1/lesson-plans", body); else await put(`/api/v1/lesson-plans/${(editing as LessonItem).id}`, body);
          refresh();
        }} />
    </Card>
  );
}

// ================================================================== assignment

export function AssignmentPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const toast = useToast();
  const [answer, setAnswer] = useState<string | null>(null);
  const [grading, setGrading] = useState<SubmissionView | null>(null);
  const [viewing, setViewing] = useState<SubmissionView | null>(null);
  const q = useQuery({ queryKey: ["assignment", id], queryFn: () => get<AssignmentDetail>(`/api/v1/assignments/${id}`) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const d = q.data!;
  const a = d.assignment;
  const refresh = () => qc.invalidateQueries({ queryKey: ["assignment", id] });
  const text = answer ?? d.mySubmission?.textAnswer ?? "";
  return (
    <>
      <PageHeader title={a.title} crumbs={<Link to={`/courses/${a.offeringId}`}>Course</Link>}
        description={<>Due {fmtDateTime(a.dueAt)}{a.lateUntil && ` · late work until ${fmtDateTime(a.lateUntil)}`} · {a.maxMarks} marks · <StatusBadge status={a.status} /></>}
        actions={d.canManage && <>
          {a.status === "DRAFT" && <Button variant="primary" onClick={async () => { await post(`/api/v1/assignments/${id}/publish`); toast("success", "Published to students"); refresh(); }}>Publish</Button>}
          {a.status === "PUBLISHED" && <ConfirmButton label="Close submissions" title="Close this assignment?" onConfirm={async () => { await post(`/api/v1/assignments/${id}/close`); refresh(); }} />}
        </>} />
      <div className="grid-2">
        <Card title="Instructions">
          <p style={{ whiteSpace: "pre-wrap" }}>{a.instructions ?? "No instructions."}</p>
          <Attachments entityType="Assignment" entityId={a.id} canUpload={d.canManage} />
        </Card>
        {!d.canManage && (
          <Card title="Your submission">
            {d.mySubmission && (
              <Details items={[
                ["Status", <StatusBadge status={d.mySubmission.status} />],
                ["Submitted", fmtDateTime(d.mySubmission.submittedAt) + (d.mySubmission.late ? " (late)" : "")],
                ...(d.mySubmission.marks !== null && d.mySubmission.status !== "SUBMITTED" ? [["Marks", `${d.mySubmission.marks} / ${a.maxMarks}`] as [string, string]] : []),
                ...(d.mySubmission.feedback ? [["Feedback", d.mySubmission.feedback] as [string, string]] : []),
              ]} />
            )}
            {d.canSubmit ? (
              <div className="stack">
                <label className="field">Answer
                  <textarea className="textarea" rows={6} value={text} onChange={(e) => setAnswer(e.target.value)} />
                </label>
                <Button variant="primary" onClick={async () => {
                  await post(`/api/v1/assignments/${id}/submission`, { textAnswer: text });
                  toast("success", d.mySubmission ? "Submission updated" : "Submitted");
                  setAnswer(null);
                  refresh();
                }}>{d.mySubmission ? "Update submission" : "Submit"}</Button>
              </div>
            ) : !d.mySubmission && <p className="muted">Submissions are closed.</p>}
            {d.mySubmission && <Attachments entityType="AssignmentSubmission" entityId={d.mySubmission.id} canUpload={d.canSubmit} />}
          </Card>
        )}
      </div>
      {d.canManage && (
        <Card title={<h3><Users size={16} aria-hidden="true" /> Submissions ({d.roster.filter((r) => r.submission).length} of {d.roster.length})</h3>} bodyless>
          <DataTable rows={d.roster} rowKey={(r) => r.studentId} columns={[
            { key: "rollNo", header: "Roll no" }, { key: "studentName", header: "Student" },
            { key: "sub", header: "Submitted", render: (r) => r.submission ? <>{fmtDateTime(r.submission.submittedAt)}{r.submission.late && <> <Badge tone="warning">Late</Badge></>}</> : <span className="muted">—</span> },
            { key: "status", header: "Status", render: (r) => r.submission ? <StatusBadge status={r.submission.status} /> : <Badge>Missing</Badge> },
            { key: "marks", header: "Marks", render: (r) => r.submission?.marks !== null && r.submission?.marks !== undefined ? `${r.submission.marks} / ${a.maxMarks}` : "—" },
            { key: "x", header: "", render: (r) => r.submission && <div className="row">
              <Button size="sm" onClick={() => setViewing(r.submission)}>View</Button>
              <Button size="sm" variant="primary" onClick={() => setGrading(r.submission)}>Grade</Button>
            </div> },
          ]} />
        </Card>
      )}
      <Dialog title={viewing ? `${viewing.studentName} (${viewing.rollNo})` : ""} open={!!viewing} onClose={() => setViewing(null)} wide>
        {viewing && <div className="stack">
          <p style={{ whiteSpace: "pre-wrap" }}>{viewing.textAnswer ?? <span className="muted">No text answer.</span>}</p>
          <Attachments entityType="AssignmentSubmission" entityId={viewing.id} />
        </div>}
      </Dialog>
      <FormDialog title={`Grade ${grading?.studentName ?? ""}`} open={!!grading} onClose={() => setGrading(null)}
        fields={[
          { name: "marks", label: `Marks (out of ${a.maxMarks})`, type: "number", required: true, min: 0, max: Number(a.maxMarks), step: 0.5 },
          { name: "status", label: "Outcome", type: "select", required: true, options: [{ value: "GRADED", label: "Graded" }, { value: "RETURNED", label: "Return for improvement" }] },
          { name: "feedback", label: "Feedback", type: "textarea", span: 2 },
        ]}
        initial={{ marks: grading?.marks ?? "", feedback: grading?.feedback ?? "", status: "GRADED" }}
        onSubmit={async (v) => { await post(`/api/v1/submissions/${grading!.id}/grade`, { ...v, marks: Number(v.marks) }); toast("success", "Saved"); refresh(); }} />
    </>
  );
}
