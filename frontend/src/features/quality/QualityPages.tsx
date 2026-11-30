import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router";
import { ClipboardList, Lock } from "lucide-react";
import { get, post, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Attachments } from "../../components/Attachments";
import { Badge, Button, Card, Dialog, EmptyState, ErrorBox, Field, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDateTime, fmtNumber, humanize } from "../../lib/format";

interface Question { id: string; seq: number; text: string; qtype: string; options: string[]; required: boolean }
interface Target { offeringId: string | null; label: string; teacherName: string | null; answered: boolean }
interface Survey {
  id: string; title: string; description: string | null; kind: string; audience: string; termId: string | null; termName: string | null; departmentId: string | null;
  departmentName: string | null; anonymous: boolean; minResponses: number; opensAt: string; closesAt: string; status: string; acceptingAnswers: boolean;
  responses: number; questions: Question[]; myTargets: Target[]; canEdit: boolean; canSeeResults: boolean; version: number;
}
interface QuestionResult { questionId: string; text: string; qtype: string; averageRating: number | null; counts: Record<string, number>; comments: string[] }
interface GroupResult { offeringId: string | null; label: string | null; teacherName: string | null; responses: number; suppressed: boolean; questions: QuestionResult[] }
interface Results { surveyId: string; title: string; responses: number; minResponses: number; fullAccess: boolean; groups: GroupResult[] }
interface Evidence { id: string; framework: string; criterion: string; title: string; description: string | null; academicYear: string | null; departmentId: string | null; departmentName: string | null; status: string; createdByName: string; updatedAt: string; files: number; version: number }

const DEFAULT_QUESTIONS = "RATING: The teacher explains concepts clearly\nRATING: Classes start and end on time\nCHOICE: The pace of the course is | Too slow | About right | Too fast\nTEXT: What would help you learn better?";

/** One question per line: "RATING: text", "TEXT: text" or "CHOICE: text | option | option". */
function parseQuestions(raw: string) {
  return raw.split("\n").map((l) => l.trim()).filter(Boolean).map((line) => {
    const m = /^(RATING|TEXT|CHOICE)\s*:\s*(.+)$/i.exec(line);
    const qtype = (m?.[1] ?? "RATING").toUpperCase();
    const rest = m?.[2] ?? line;
    if (qtype === "CHOICE") {
      const [text, ...options] = rest.split("|").map((s) => s.trim());
      return { text, qtype, options: options.join("|"), required: true };
    }
    return { text: rest, qtype, options: null, required: qtype !== "TEXT" };
  });
}

function questionsText(qs: Question[]) {
  return qs.map((q) => `${q.qtype}: ${q.text}${q.qtype === "CHOICE" ? ` | ${q.options.join(" | ")}` : ""}`).join("\n");
}

function surveyState(s: Survey) {
  if (s.status === "OPEN" && !s.acceptingAnswers) return new Date(s.opensAt) > new Date() ? "SCHEDULED" : "CLOSED";
  return s.status;
}

export function SurveysPage() {
  const { can } = useAuth();
  const navigate = useNavigate();
  const [creating, setCreating] = useState(false);
  const q = useQuery({ queryKey: ["surveys"], queryFn: () => get<Survey[]>("/api/v1/surveys") });
  return (
    <>
      <PageHeader title="Feedback & surveys" description="Course feedback and surveys. Answers are anonymous unless a survey says otherwise."
        actions={can("surveys.manage") && <Button variant="primary" onClick={() => setCreating(true)}>New survey</Button>} />
      {q.isLoading ? <Spinner /> : q.error ? <ErrorBox error={q.error} retry={q.refetch} /> : q.data!.length === 0 ? <EmptyState title="No surveys for you right now" /> : (
        <div className="stack">
          {q.data!.map((s) => {
            const pending = s.myTargets.filter((t) => !t.answered).length;
            return (
              <Link key={s.id} to={`/surveys/${s.id}`} className="post-card">
                <span className="post-icon" aria-hidden="true"><ClipboardList size={18} /></span>
                <span className="post-main">
                  <strong>{s.title}</strong>
                  <span className="muted small">{humanize(s.kind)}{s.termName ? ` · ${s.termName}` : ""} · closes {fmtDateTime(s.closesAt)}{s.canEdit || s.canSeeResults ? ` · ${s.responses} responses` : ""}</span>
                </span>
                {s.acceptingAnswers && pending > 0 && <Badge tone="warning">{pending} to answer</Badge>}
                {s.myTargets.length > 0 && pending === 0 && <Badge tone="success">Answered</Badge>}
                <StatusBadge status={surveyState(s)} />
              </Link>
            );
          })}
        </div>
      )}
      <SurveyEditor open={creating} onClose={() => setCreating(false)} onSaved={(s) => navigate(`/surveys/${s.id}`)} />
    </>
  );
}

function SurveyEditor({ open, onClose, existing, onSaved }: { open: boolean; onClose: () => void; existing?: Survey; onSaved: (s: Survey) => void }) {
  const now = new Date();
  const local = (d: Date) => new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
  return (
    <FormDialog title={existing ? "Edit survey" : "New survey"} open={open} onClose={onClose} wide editing={!!existing} submitLabel={existing ? "Save" : "Create draft"}
      fields={[
        { name: "title", label: "Title", required: true, span: 2 },
        { name: "kind", label: "Kind", type: "select", required: true, options: ["COURSE_FEEDBACK", "GENERAL"] },
        { name: "audience", label: "Audience", type: "select", required: true, options: ["STUDENTS", "STAFF", "ALL"] },
        { name: "termId", label: "Semester", type: "select", optionsFrom: { endpoint: "/api/v1/college/terms", label: "name" }, hidden: (v) => v.kind !== "COURSE_FEEDBACK" },
        { name: "departmentId", label: "Department (optional)", type: "select", optionsFrom: { endpoint: "/api/v1/departments", label: "name" } },
        { name: "opensAt", label: "Opens", type: "datetime", required: true },
        { name: "closesAt", label: "Closes", type: "datetime", required: true },
        { name: "minResponses", label: "Hide a class's results below this many answers", type: "number", min: 1, max: 100 },
        { name: "anonymous", label: "Anonymous", type: "checkbox" },
        { name: "description", label: "Description", type: "textarea", span: 2 },
        { name: "questions", label: "Questions", type: "textarea", required: true, span: 2, hint: "One per line: RATING: text · TEXT: text · CHOICE: text | option | option" },
      ]}
      initial={existing ? { ...existing, opensAt: local(new Date(existing.opensAt)), closesAt: local(new Date(existing.closesAt)), questions: questionsText(existing.questions) }
        : { kind: "COURSE_FEEDBACK", audience: "STUDENTS", anonymous: true, minResponses: 5, opensAt: local(now), closesAt: local(new Date(now.getTime() + 7 * 86400000)), questions: DEFAULT_QUESTIONS }}
      onSubmit={async (v) => {
        const body = { ...v, termId: v.kind === "COURSE_FEEDBACK" ? v.termId || null : null, departmentId: v.departmentId || null, anonymous: !!v.anonymous,
          minResponses: Number(v.minResponses || 5), opensAt: new Date(v.opensAt).toISOString(), closesAt: new Date(v.closesAt).toISOString(),
          questions: parseQuestions(v.questions), version: existing?.version };
        onSaved(existing ? await put<Survey>(`/api/v1/surveys/${existing.id}`, body) : await post<Survey>("/api/v1/surveys", body));
      }} />
  );
}

function AnswerDialog({ survey, target, onClose, onDone }: { survey: Survey; target: Target | null; onClose: () => void; onDone: (s: Survey) => void }) {
  const [answers, setAnswers] = useState<Record<string, { rating?: number; choice?: string; text?: string }>>({});
  const [err, setErr] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  if (!target) return null;
  const set = (q: string, v: { rating?: number; choice?: string; text?: string }) => setAnswers({ ...answers, [q]: { ...answers[q], ...v } });
  const submit = async () => {
    setBusy(true);
    setErr(null);
    try {
      const s = await post<Survey>(`/api/v1/surveys/${survey.id}/responses`, { offeringId: target.offeringId,
        answers: Object.entries(answers).map(([questionId, a]) => ({ questionId, ...a })) });
      setAnswers({});
      onDone(s);
    } catch (e) {
      setErr(e);
    } finally {
      setBusy(false);
    }
  };
  return (
    <Dialog title={target.offeringId ? `Feedback: ${target.label}` : survey.title} open onClose={onClose} wide
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" loading={busy} onClick={submit}>Submit</Button></>}>
      <div className="stack">
        {survey.anonymous && <p className="muted small"><Lock size={12} aria-hidden="true" /> Anonymous: your answers are stored without your name. You can answer once.</p>}
        {target.teacherName && <p className="small">Teacher: {target.teacherName}</p>}
        {survey.questions.map((q) => (
          <Field key={q.id} label={`${q.seq}. ${q.text}${q.required ? "" : " (optional)"}`} htmlFor={`q-${q.id}`}>
            {q.qtype === "RATING" && <div className="rating" role="radiogroup" id={`q-${q.id}`} aria-label={q.text}>
              {[1, 2, 3, 4, 5].map((n) => <label key={n} className={answers[q.id]?.rating === n ? "on" : ""}>
                <input type="radio" name={q.id} value={n} checked={answers[q.id]?.rating === n} onChange={() => set(q.id, { rating: n })} /> {n}
              </label>)}
              <span className="muted small">1 = strongly disagree · 5 = strongly agree</span>
            </div>}
            {q.qtype === "CHOICE" && <select id={`q-${q.id}`} className="select" value={answers[q.id]?.choice ?? ""} onChange={(e) => set(q.id, { choice: e.target.value })}>
              <option value="">Choose…</option>{q.options.map((o) => <option key={o}>{o}</option>)}
            </select>}
            {q.qtype === "TEXT" && <textarea id={`q-${q.id}`} className="input" rows={3} value={answers[q.id]?.text ?? ""} onChange={(e) => set(q.id, { text: e.target.value })} />}
          </Field>
        ))}
        <ErrorBox error={err} />
      </div>
    </Dialog>
  );
}

export function SurveyPage() {
  const { id } = useParams();
  const { can } = useAuth();
  const qc = useQueryClient();
  const toast = useToast();
  const [answering, setAnswering] = useState<Target | null>(null);
  const [editing, setEditing] = useState(false);
  const [tab, setTab] = useState<"about" | "results">("about");
  const q = useQuery({ queryKey: ["survey", id], queryFn: () => get<Survey>(`/api/v1/surveys/${id}`) });
  const results = useQuery({ queryKey: ["survey-results", id], queryFn: () => get<Results>(`/api/v1/surveys/${id}/results`), enabled: tab === "results", retry: false });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const s = q.data!;
  const setStatus = async (status: string) => { qc.setQueryData(["survey", id], await post<Survey>(`/api/v1/surveys/${id}/status`, { status })); qc.invalidateQueries({ queryKey: ["surveys"] }); };
  return (
    <>
      <PageHeader title={s.title} crumbs={<Link to="/surveys">Feedback & surveys</Link>}
        description={<>{humanize(s.kind)}{s.termName ? ` · ${s.termName}` : ""} · {fmtDateTime(s.opensAt)} – {fmtDateTime(s.closesAt)} · <StatusBadge status={surveyState(s)} /></>}
        actions={<>
          {s.canEdit && <Button onClick={() => setEditing(true)}>Edit</Button>}
          {s.canEdit && <Button variant="primary" onClick={() => setStatus("OPEN")}>Open survey</Button>}
          {s.status === "OPEN" && can("surveys.manage") && <Button onClick={() => setStatus("CLOSED")}>Close now</Button>}
        </>} />
      {s.canSeeResults && <Tabs value={tab} onChange={setTab} tabs={[{ id: "about", label: "Survey" }, { id: "results", label: `Results (${s.responses})` }]} />}
      {tab === "about" && (
        <div className="grid-2-1">
          <div className="stack">
            {s.description && <p>{s.description}</p>}
            {s.myTargets.length > 0 && (
              <Card title={<h3>{s.kind === "COURSE_FEEDBACK" ? "Your classes" : "Your answer"}</h3>} bodyless>
                <DataTable rows={s.myTargets} rowKey={(t) => t.offeringId ?? "general"} columns={[
                  { key: "l", header: s.kind === "COURSE_FEEDBACK" ? "Class" : "Survey", render: (t) => <>{t.label}{t.teacherName && <span className="muted small"> · {t.teacherName}</span>}</> },
                  { key: "s", header: "", render: (t) => t.answered ? <Badge tone="success">Answered</Badge>
                    : s.acceptingAnswers ? <Button size="sm" variant="primary" onClick={() => setAnswering(t)}>Give feedback</Button> : <span className="muted">Closed</span> },
                ]} />
              </Card>
            )}
            <Card title={<h3>Questions</h3>}>
              <ol className="small">{s.questions.map((qq) => <li key={qq.id}>{qq.text} <span className="muted">({humanize(qq.qtype)}{qq.qtype === "CHOICE" ? `: ${qq.options.join(", ")}` : ""})</span></li>)}</ol>
            </Card>
          </div>
          <Card title={<h3>Privacy</h3>}>
            <p className="small">{s.anonymous ? "Answers are stored without names. Who has answered is kept separately, only to stop double answers." : "Answers are stored with your name."}</p>
            <p className="small">Teachers see averages for their own classes only after the survey closes, and only when at least {s.minResponses} students answered. Written comments are read only by quality staff.</p>
          </Card>
        </div>
      )}
      {tab === "results" && (results.isLoading ? <Spinner /> : results.error ? <ErrorBox error={results.error} /> : results.data && (
        <div className="stack">
          {!results.data.fullAccess && <p className="muted small">Showing your own classes. Written comments are not shown to teachers.</p>}
          {results.data.groups.length === 0 && <EmptyState title="No answers yet" />}
          {results.data.groups.map((g) => (
            <Card key={g.offeringId ?? "all"} title={<h3>{g.label ?? "All answers"}{g.teacherName && <span className="muted small"> · {g.teacherName}</span>} <span className="muted small">· {g.responses} responses</span></h3>}>
              {g.suppressed ? <p className="muted">Fewer than {results.data!.minResponses} answers — hidden to protect anonymity.</p> : (
                <div className="stack">
                  {g.questions.map((qr) => (
                    <div key={qr.questionId}>
                      <strong>{qr.text}</strong>
                      {qr.qtype === "RATING" && <p>Average <strong>{qr.averageRating !== null ? fmtNumber(qr.averageRating, 2) : "—"}</strong> / 5 <span className="muted small">({Object.entries(qr.counts).map(([k, v]) => `${k}★ ${v}`).join(" · ")})</span></p>}
                      {qr.qtype === "CHOICE" && <p className="small">{Object.entries(qr.counts).map(([k, v]) => `${k}: ${v}`).join(" · ")}</p>}
                      {qr.qtype === "TEXT" && (results.data!.fullAccess
                        ? (qr.comments.length ? <ul className="small">{qr.comments.map((c, i) => <li key={i}>{c}</li>)}</ul> : <p className="muted small">No comments.</p>)
                        : <p className="muted small">Comments are read by quality staff.</p>)}
                    </div>
                  ))}
                </div>
              )}
            </Card>
          ))}
        </div>
      ))}
      <AnswerDialog survey={s} target={answering} onClose={() => setAnswering(null)} onDone={(x) => { setAnswering(null); qc.setQueryData(["survey", id], x); toast("success", "Thank you for your feedback"); }} />
      {editing && <SurveyEditor open onClose={() => setEditing(false)} existing={s} onSaved={(x) => qc.setQueryData(["survey", id], x)} />}
    </>
  );
}

export function AccreditationPage() {
  const qc = useQueryClient();
  const [framework, setFramework] = useState<"" | "NAAC" | "NBA" | "NIRF" | "ISO" | "OTHER">("");
  const [editing, setEditing] = useState<Evidence | "new" | null>(null);
  const [files, setFiles] = useState<Evidence | null>(null);
  const q = useQuery({ queryKey: ["accreditation", framework], queryFn: () => get<Evidence[]>("/api/v1/accreditation", framework ? { framework } : {}) });
  return (
    <>
      <PageHeader title="Accreditation evidence" description="Criterion-wise evidence for NAAC, NBA, NIRF and other frameworks."
        actions={<Button variant="primary" onClick={() => setEditing("new")}>Add evidence</Button>} />
      <Tabs value={framework} onChange={setFramework} tabs={[{ id: "", label: "All" }, { id: "NAAC", label: "NAAC" }, { id: "NBA", label: "NBA" }, { id: "NIRF", label: "NIRF" }, { id: "ISO", label: "ISO" }, { id: "OTHER", label: "Other" }]} />
      <Card bodyless>
        <DataTable rows={q.data ?? []} loading={q.isLoading} error={q.error} rowKey={(r) => r.id} onRowClick={setEditing} empty={<EmptyState title="No evidence recorded" />} columns={[
          { key: "c", header: "Criterion", render: (r) => <><Badge>{r.framework}</Badge> {r.criterion}</> },
          { key: "t", header: "Title", render: (r) => <>{r.title}{r.departmentName && <span className="muted small"> · {r.departmentName}</span>}</> },
          { key: "y", header: "Year", render: (r) => r.academicYear ?? "—" },
          { key: "s", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
          { key: "f", header: "Documents", render: (r) => <Button size="sm" onClick={(e) => { e.stopPropagation(); setFiles(r); }}>{r.files} file{r.files === 1 ? "" : "s"}</Button> },
        ]} />
      </Card>
      <FormDialog title={editing === "new" ? "Add evidence" : "Edit evidence"} open={editing !== null} onClose={() => setEditing(null)} wide editing={editing !== "new"}
        fields={[
          { name: "framework", label: "Framework", type: "select", required: true, options: ["NAAC", "NBA", "NIRF", "ISO", "OTHER"] },
          { name: "criterion", label: "Criterion", required: true, placeholder: "e.g. 2.6.3" },
          { name: "title", label: "Title", required: true, span: 2 },
          { name: "academicYear", label: "Academic year", placeholder: "2025-26" },
          { name: "departmentId", label: "Department", type: "select", optionsFrom: { endpoint: "/api/v1/departments", label: "name" } },
          { name: "status", label: "Status", type: "select", required: true, options: ["DRAFT", "READY", "SUBMITTED"] },
          { name: "description", label: "Description", type: "textarea", span: 2 },
        ]}
        initial={editing && editing !== "new" ? editing : { framework: framework || "NAAC", status: "DRAFT" }}
        onSubmit={async (v) => {
          const body = { ...v, departmentId: v.departmentId || null, version: editing !== "new" ? (editing as Evidence).version : undefined };
          if (editing === "new") await post("/api/v1/accreditation", body); else await put(`/api/v1/accreditation/${(editing as Evidence).id}`, body);
          qc.invalidateQueries({ queryKey: ["accreditation"] });
        }} />
      <Dialog title={files ? `${files.framework} ${files.criterion}: documents` : ""} open={files !== null} onClose={() => { setFiles(null); qc.invalidateQueries({ queryKey: ["accreditation"] }); }} wide>
        {files && <Attachments entityType="AccreditationEvidence" entityId={files.id} canUpload />}
      </Dialog>
    </>
  );
}
