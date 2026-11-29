import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router";
import { del, get, post, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Badge, Button, Card, ConfirmButton, Details, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtDateTime, fmtNumber, humanize } from "../../lib/format";

interface VersionSummary {
  id: string; programId: string; programCode: string; versionNo: number; title: string; status: string; effectiveFromYear: number | null;
  totalCredits: number; subjects: number; batches: number; approvedAt: string | null; version: number;
}
interface CurriculumSubject {
  id: string; subjectId: string; subjectCode: string; subjectName: string; termNo: number; category: string; credits: number;
  electiveGroup: string | null; prerequisiteIds: string[]; prerequisiteCodes: string[]; outcomes: { code: string; description: string }[];
}
interface VersionDetail {
  summary: VersionSummary; minCredits: number | null; notes: string | null; basedOnId: string | null; approvalRequestId: string | null;
  subjects: CurriculumSubject[]; batches: { batchId: string; batchName: string; fromDate: string; toDate: string | null; reason: string | null }[];
  allowedActions: string[];
}

export function CurriculaPage() {
  const navigate = useNavigate();
  const { can } = useAuth();
  const [creating, setCreating] = useState(false);
  const q = useQuery({ queryKey: ["curricula"], queryFn: () => get<VersionSummary[]>("/api/v1/curricula") });
  return (
    <>
      <PageHeader title="Curricula" description="Versioned program curricula. A proposal is reviewed by the HOD and approved by the principal; approved versions never change, and each batch keeps the version it was mapped to."
        actions={can("curriculum.propose") && <Button variant="primary" onClick={() => setCreating(true)}>New curriculum version</Button>} />
      <Card bodyless>
        <DataTable rows={q.data} loading={q.isLoading} error={q.error} rowKey={(r) => r.id} onRowClick={(r) => navigate(`/curricula/${r.id}`)}
          empty={<EmptyState title="No curricula yet" />}
          columns={[
            { key: "program", header: "Program", render: (r) => <strong>{r.programCode}</strong> },
            { key: "version", header: "Version", render: (r) => `v${r.versionNo}` },
            { key: "title", header: "Title" },
            { key: "credits", header: "Credits", render: (r) => fmtNumber(r.totalCredits, 1) },
            { key: "subjects", header: "Subjects" },
            { key: "batches", header: "Batches following", render: (r) => r.batches || "—" },
            { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
          ]} />
      </Card>
      <FormDialog title="New curriculum version" open={creating} onClose={() => setCreating(false)} submitLabel="Create draft"
        fields={[
          { name: "programId", label: "Program", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/college/programs", label: (r: any) => `${r.code} — ${r.name}` } },
          { name: "title", label: "Title", required: true, span: 2 },
          { name: "effectiveFromYear", label: "For batches from year", type: "number", min: 2000, max: 2100 },
          { name: "minCredits", label: "Credits required to graduate", type: "number", min: 0, max: 400 },
          { name: "basedOnId", label: "Copy subjects from", type: "select", options: (q.data ?? []).map((v) => ({ value: v.id, label: `${v.programCode} v${v.versionNo} — ${v.title}` })) },
          { name: "notes", label: "Notes", type: "textarea", span: 2 },
        ]}
        onSubmit={async (v) => {
          const d = await post<VersionDetail>("/api/v1/curricula", { ...v, basedOnId: v.basedOnId || undefined });
          navigate(`/curricula/${d.summary.id}`);
        }} />
    </>
  );
}

export function CurriculumDetailPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const toast = useToast();
  const navigate = useNavigate();
  const [editing, setEditing] = useState<CurriculumSubject | "new" | null>(null);
  const [mapping, setMapping] = useState(false);
  const q = useQuery({ queryKey: ["curriculum", id], queryFn: () => get<VersionDetail>(`/api/v1/curricula/${id}`) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const d = q.data!;
  const s = d.summary;
  const can = (a: string) => d.allowedActions.includes(a);
  const refresh = () => { qc.invalidateQueries({ queryKey: ["curriculum", id] }); qc.invalidateQueries({ queryKey: ["curricula"] }); };
  const terms = [...new Set(d.subjects.map((x) => x.termNo))].sort((a, b) => a - b);
  const subjectField = (cs: CurriculumSubject | "new") => {
    const term = cs === "new" ? undefined : cs.termNo;
    return d.subjects.filter((x) => term === undefined || x.termNo < term).map((x) => ({ value: x.subjectId, label: `${x.subjectCode} (sem ${x.termNo})` }));
  };
  return (
    <>
      <PageHeader title={`${s.programCode} v${s.versionNo}: ${s.title}`} crumbs={<Link to="/curricula">Curricula</Link>}
        description={<><StatusBadge status={s.status} /> · {fmtNumber(s.totalCredits, 1)} credits{d.minCredits ? ` (graduation needs ${d.minCredits})` : ""} · {s.subjects} subjects</>}
        actions={<>
          {d.approvalRequestId && <Link className="btn" to={`/requests/${d.approvalRequestId}`}>Review history</Link>}
          {can("EDIT") && <Button onClick={() => setEditing("new")}>Add subject</Button>}
          {can("SUBMIT") && <ConfirmButton label={s.status === "RETURNED" ? "Resubmit for review" : "Submit for review"} variant="primary" title="Submit for academic review"
            message="The HOD reviews it, then the principal approves. It cannot be edited while under review."
            onConfirm={async () => { await post(`/api/v1/curricula/${id}/submit`); toast("success", "Submitted for review"); refresh(); }} />}
          {can("MAP_BATCH") && <Button variant="primary" onClick={() => setMapping(true)}>Map to batch</Button>}
          {can("NEW_VERSION") && <Button onClick={async () => {
            const v = await post<VersionDetail>("/api/v1/curricula", { programId: s.programId, title: `${s.title} (revision)`, basedOnId: s.id });
            navigate(`/curricula/${v.summary.id}`);
          }}>Start new version</Button>}
          {can("RETIRE") && <ConfirmButton label="Retire" variant="danger" title="Retire this version" message="Only possible when no batch follows it."
            onConfirm={async () => { await post(`/api/v1/curricula/${id}/retire`); refresh(); }} />}
        </>} />
      {s.status === "RETURNED" && <div className="alert alert-warning">Returned for changes; see the review history, edit, then resubmit.</div>}
      {s.status === "APPROVED" && <div className="alert alert-info">Approved {fmtDateTime(s.approvedAt)}. This version is fixed; start a new version to make changes.</div>}
      {d.subjects.length === 0 ? <EmptyState title="No subjects yet" action={can("EDIT") && <Button onClick={() => setEditing("new")}>Add the first subject</Button>} /> : terms.map((t) => {
        const list = d.subjects.filter((x) => x.termNo === t);
        const credits = list.filter((x) => x.category !== "ELECTIVE").reduce((a, b) => a + Number(b.credits), 0);
        return (
          <Card key={t} title={<h3>Semester {t} <span className="muted small">{fmtNumber(credits, 1)} core credits</span></h3>} bodyless>
            <DataTable rows={list} rowKey={(r) => r.id} columns={[
              { key: "code", header: "Subject", render: (r) => <><strong>{r.subjectCode}</strong> {r.subjectName}</> },
              { key: "category", header: "Type", render: (r) => <>{humanize(r.category)}{r.electiveGroup && <> <Badge tone="info">{r.electiveGroup}</Badge></>}</> },
              { key: "credits", header: "Credits", render: (r) => fmtNumber(r.credits, 1) },
              { key: "pre", header: "Prerequisites", render: (r) => r.prerequisiteCodes.join(", ") || "—" },
              { key: "co", header: "Outcomes", render: (r) => r.outcomes.map((o) => o.code).join(", ") || "—" },
              { key: "x", header: "", render: (r) => can("EDIT") && <div className="row">
                <Button size="sm" onClick={() => setEditing(r)}>Edit</Button>
                <ConfirmButton size="sm" label="Remove" variant="danger" title={`Remove ${r.subjectCode}?`}
                  onConfirm={async () => { await del(`/api/v1/curricula/${id}/subjects/${r.id}`); refresh(); }} />
              </div> },
            ]} />
          </Card>
        );
      })}
      <div className="grid-2">
        <Card title="Details">
          <Details items={[["Program", s.programCode], ["For batches from", s.effectiveFromYear ?? "—"], ["Notes", d.notes ?? "—"]]} />
        </Card>
        <Card title="Batches following this version" bodyless>
          <DataTable rows={d.batches} rowKey={(r) => r.batchId + r.fromDate} empty={<div className="card-body muted">No batch mapped.</div>} columns={[
            { key: "batchName", header: "Batch" }, { key: "fromDate", header: "From", render: (r) => fmtDate(r.fromDate) },
            { key: "toDate", header: "Until", render: (r) => r.toDate ? fmtDate(r.toDate) : "current" }, { key: "reason", header: "Reason", render: (r) => r.reason ?? "" },
          ]} />
        </Card>
      </div>
      <FormDialog title={editing === "new" ? "Add subject" : "Edit subject"} open={editing !== null} onClose={() => setEditing(null)} wide editing={editing !== "new"}
        fields={[
          { name: "subjectId", label: "Subject", type: "select", required: true, span: 2, optionsFrom: { endpoint: "/api/v1/subjects", label: (r: any) => `${r.code} ${r.name}` } },
          { name: "termNo", label: "Semester", type: "number", required: true, min: 1, max: 12 },
          { name: "category", label: "Category", type: "select", required: true, options: ["CORE", "ELECTIVE", "LAB", "PROJECT"] },
          { name: "credits", label: "Credits", type: "number", required: true, min: 0, max: 40, step: 0.5 },
          { name: "electiveGroup", label: "Elective group", hint: "Students choose one subject per group", hidden: (v) => v.category !== "ELECTIVE" },
          { name: "prerequisiteIds", label: "Prerequisites (earlier semesters)", type: "multiselect", span: 2, options: editing ? subjectField(editing) : [] },
          { name: "outcomes", label: "Course outcomes", type: "textarea", span: 2, hint: "One per line, e.g. CO1: Write structured programs" },
        ]}
        initial={editing && editing !== "new" ? { ...editing, outcomes: editing.outcomes.map((o) => `${o.code}: ${o.description}`).join("\n") } : { category: "CORE", credits: 4, termNo: 1 }}
        onSubmit={async (v) => {
          const outcomes = String(v.outcomes ?? "").split("\n").map((l: string) => l.trim()).filter(Boolean).map((l: string, i: number) => {
            const m = l.match(/^(CO\d+)\s*[:.-]\s*(.+)$/i);
            return m ? { code: m[1].toUpperCase(), description: m[2] } : { code: `CO${i + 1}`, description: l };
          });
          const body = { subjectId: v.subjectId, termNo: Number(v.termNo), category: v.category, credits: Number(v.credits), electiveGroup: v.electiveGroup, prerequisiteIds: v.prerequisiteIds ?? [], outcomes };
          if (editing === "new") await post(`/api/v1/curricula/${id}/subjects`, body);
          else await put(`/api/v1/curricula/${id}/subjects/${(editing as CurriculumSubject).id}`, body);
          toast("success", "Saved");
          refresh();
        }} />
      <FormDialog title="Map a batch to this curriculum" open={mapping} onClose={() => setMapping(false)}
        intro={<p>The batch follows this version from today. Its earlier mapping is kept in history.</p>}
        fields={[
          { name: "batchId", label: "Batch", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/college/batches", query: { programId: s.programId }, label: (r: any) => r.name } },
          { name: "reason", label: "Reason", hint: "Required if the batch already has registrations", span: 2 },
        ]}
        onSubmit={async (v) => { await post(`/api/v1/curricula/${id}/batches`, v); toast("success", "Batch mapped"); refresh(); }} />
    </>
  );
}
