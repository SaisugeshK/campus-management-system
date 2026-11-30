import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Download, FileUp } from "lucide-react";
import { get, post } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import type { FieldDef } from "../../components/Form";
import { Badge, Button, Card, ConfirmButton, Details, EmptyState, ErrorBox, Field, PageHeader, Spinner, StatusBadge } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtDateTime } from "../../lib/format";

interface RowError { row: number; field: string | null; message: string }
interface ImportJob {
  id: string; kind: string; fileName: string | null; status: string; totalRows: number; validRows: number; errorRows: number; columns: string[];
  preview: string[][]; errors: RowError[]; result: Record<string, unknown> | null; sendInvitations: boolean; createdAt: string; createdByName: string; committedAt: string | null;
}
interface BatchPlan { batchId: string; batchName: string; fromTermNo: number; toTermNo: number; graduation: boolean; students: number; skipped: number; skippedReasons: string[] }
interface RolloverPreview {
  fromYearId: string; fromYearName: string; fromYearIsCurrent: boolean; newYearName: string; newYearStart: string; newYearEnd: string; newYearExists: boolean;
  terms: { name: string; termType: string; startDate: string; endDate: string }[]; batches: BatchPlan[]; warnings: string[]; alreadyRolledOver: boolean;
  previousResult: Record<string, unknown> | null;
}
interface ReportInfo { code: string; title: string; description: string; filters: string[] }
interface ExportJob { id: string; report: string; params: Record<string, string>; status: string; rowCount: number | null; fileId: string | null; error: string | null; createdAt: string; finishedAt: string | null }

// ================================================================== imports

export function ImportsPage() {
  const { can } = useAuth();
  const qc = useQueryClient();
  const toast = useToast();
  const kinds = [...(can("students.manage") && can("admissions.enroll") ? ["STUDENTS"] : []), ...(can("staff.manage") ? ["STAFF"] : [])];
  const [kind, setKind] = useState(kinds[0] ?? "STUDENTS");
  const [invite, setInvite] = useState(false);
  const [file, setFile] = useState<File | null>(null);
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<unknown>(null);
  const [current, setCurrent] = useState<ImportJob | null>(null);
  const jobs = useQuery({ queryKey: ["imports"], queryFn: () => get<ImportJob[]>("/api/v1/imports") });
  const upload = async () => {
    if (!file) return;
    setBusy(true);
    setErr(null);
    try {
      if (file.size > 2_000_000) throw new Error("The file is larger than 2 MB; split it into smaller files");
      const csv = await file.text();
      const job = await post<ImportJob>("/api/v1/imports", { kind, fileName: file.name, csv, sendInvitations: invite });
      setCurrent(job);
      qc.invalidateQueries({ queryKey: ["imports"] });
    } catch (e) {
      setErr(e);
    } finally {
      setBusy(false);
    }
  };
  const act = async (action: "commit" | "discard") => {
    const job = await post<ImportJob>(`/api/v1/imports/${current!.id}/${action}`, {});
    setCurrent(job);
    qc.invalidateQueries({ queryKey: ["imports"] });
    if (action === "commit") toast("success", `${String(job.result?.created ?? 0)} records created`);
  };
  return (
    <>
      <PageHeader title="Imports" description="Bring in students or staff from a CSV file. Every row is checked first; nothing is saved until you commit a file with no errors." />
      <div className="grid-2-1">
        <Card title={<h3><FileUp size={16} aria-hidden="true" /> Upload a file</h3>}>
          <div className="stack">
            <Field label="What are you importing?" htmlFor="imp-kind">
              <select id="imp-kind" className="select" value={kind} onChange={(e) => setKind(e.target.value)}>
                {kinds.map((k) => <option key={k} value={k}>{k === "STUDENTS" ? "Students" : "Staff"}</option>)}
              </select>
            </Field>
            <p className="small"><a href={`/api/v1/imports/templates/${kind}`} download><Download size={14} aria-hidden="true" /> Download the {kind === "STUDENTS" ? "student" : "staff"} template</a> — keep the header row; dates as YYYY-MM-DD; up to 2,000 rows.</p>
            <Field label="CSV file" htmlFor="imp-file">
              <input id="imp-file" type="file" accept=".csv,text/csv" onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
            </Field>
            <label className="checkbox"><input type="checkbox" checked={invite} onChange={(e) => setInvite(e.target.checked)} /> Send account invitations by email when committed</label>
            <ErrorBox error={err} />
            <div><Button variant="primary" loading={busy} disabled={!file} onClick={upload}>Check file</Button></div>
          </div>
        </Card>
        <Card title={<h3>Recent imports</h3>} bodyless>
          <DataTable rows={jobs.data ?? []} loading={jobs.isLoading} error={jobs.error} rowKey={(r) => r.id} onRowClick={setCurrent} empty={<div className="card-body muted">None yet.</div>} columns={[
            { key: "f", header: "File", render: (r) => <>{r.fileName ?? "—"}<br /><span className="muted small">{r.kind === "STUDENTS" ? "Students" : "Staff"} · {fmtDateTime(r.createdAt)}</span></> },
            { key: "s", header: "Status", render: (r) => <><StatusBadge status={r.status} />{r.errorRows > 0 && r.status === "VALIDATED" && <> <Badge tone="danger">{r.errorRows} errors</Badge></>}</> },
          ]} />
        </Card>
      </div>
      {current && (
        <Card title={<h3>{current.fileName ?? "Import"} <StatusBadge status={current.status} /> <span className="muted small">{current.totalRows} rows · {current.validRows} valid · {current.errorRows} with errors</span></h3>}
          actions={current.status === "VALIDATED" && <>
            <ConfirmButton label="Discard" title="Discard this import?" message="The uploaded data is deleted." onConfirm={() => act("discard")} />
            <ConfirmButton variant="primary" label={`Commit ${current.validRows} rows`} title="Create these records?" disabled={current.errorRows > 0}
              message={current.sendInvitations ? "Accounts are created and invitation emails are sent." : "Accounts are created without sending invitations."} onConfirm={() => act("commit")} />
          </>}>
          <div className="stack">
            {current.result && <p className="alert alert-success">Created {String(current.result.created)} records ({String(current.result.first)} … {String(current.result.last)}).</p>}
            {current.errors.length > 0 && (
              <div>
                <p className="alert alert-danger">Fix these rows in your file and upload it again. Nothing has been saved.</p>
                <ul className="small">{current.errors.slice(0, 100).map((e, i) => <li key={i}>Row {e.row}{e.field ? `, ${e.field}` : ""}: {e.message}</li>)}</ul>
              </div>
            )}
            {current.preview.length > 0 && (
              <div className="table-scroll">
                <table className="table">
                  <thead><tr><th>Row</th>{current.columns.map((c) => <th key={c}>{c}</th>)}</tr></thead>
                  <tbody>{current.preview.map((r, i) => {
                    const bad = current.errors.some((e) => e.row === i + 2);
                    return <tr key={i} className={bad ? "row-error" : undefined}><td>{i + 2}</td>{current.columns.map((_, c) => <td key={c}>{r[c] ?? ""}</td>)}</tr>;
                  })}</tbody>
                </table>
                {current.totalRows > current.preview.length && <p className="muted small">Showing the first {current.preview.length} rows.</p>}
              </div>
            )}
          </div>
        </Card>
      )}
    </>
  );
}

// ================================================================== rollover

export function RolloverPage() {
  const toast = useToast();
  const [yearId, setYearId] = useState("");
  const [done, setDone] = useState<Record<string, unknown> | null>(null);
  const years = useQuery({ queryKey: ["academic-years"], queryFn: () => get<{ id: string; name: string; current: boolean }[]>("/api/v1/college/academic-years") });
  const preview = useQuery({ queryKey: ["rollover", yearId], queryFn: () => get<RolloverPreview>("/api/v1/rollover/preview", { fromYearId: yearId }), enabled: !!yearId });
  const p = preview.data;
  return (
    <>
      <PageHeader title="Academic year rollover" description="Create the next academic year and its semesters, and move every batch to its next semester (or graduate it). Preview first; it runs only once per year and keeps all history." />
      <Card>
        <Field label="Roll over from" htmlFor="ro-year">
          <select id="ro-year" className="select" value={yearId} onChange={(e) => { setYearId(e.target.value); setDone(null); }}>
            <option value="">Choose an academic year…</option>
            {(years.data ?? []).map((y) => <option key={y.id} value={y.id}>{y.name}{y.current ? " (current)" : ""}</option>)}
          </select>
        </Field>
      </Card>
      {preview.isLoading && <Spinner />}
      <ErrorBox error={preview.error} />
      {p && (
        <div className="stack">
          {p.alreadyRolledOver && <p className="alert alert-info">{p.fromYearName} was already rolled over to {String(p.previousResult?.newYear)} on {fmtDateTime(String(p.previousResult?.ranAt))}. Running it again changes nothing.</p>}
          {p.warnings.map((w) => <p key={w} className="alert alert-warning">{w}</p>)}
          <div className="grid-2">
            <Card title={<h3>New academic year</h3>}>
              <Details items={[["Name", <>{p.newYearName}{p.newYearExists && <> <Badge>already exists</Badge></>}</>], ["Dates", `${fmtDate(p.newYearStart)} – ${fmtDate(p.newYearEnd)}`],
                ["Becomes current", p.fromYearIsCurrent ? "Yes — the old year's semesters are closed and the first new one becomes active" : "No (the source year is not current)"]]} />
              <ul className="plain-list small">{p.terms.map((t) => <li key={t.name}>{t.name} · {fmtDate(t.startDate)} – {fmtDate(t.endDate)}</li>)}</ul>
            </Card>
            <Card title={<h3>Batches</h3>} bodyless>
              <DataTable rows={p.batches} rowKey={(b) => b.batchId} empty={<div className="card-body muted">No active batches.</div>} columns={[
                { key: "b", header: "Batch", render: (b) => b.batchName },
                { key: "a", header: "Change", render: (b) => b.graduation ? <Badge tone="success">Graduates</Badge> : `Semester ${b.fromTermNo} → ${b.toTermNo}` },
                { key: "s", header: "Students", render: (b) => <>{b.students}{b.skipped > 0 && <span className="muted small" title={b.skippedReasons.join("\n")}> · {b.skipped} not moving</span>}</> },
              ]} />
            </Card>
          </div>
          {!p.alreadyRolledOver && <div>
            <ConfirmButton variant="primary" label={`Roll over to ${p.newYearName}`} title="Run the rollover?" requireReason reasonLabel={`Type ${p.newYearName} to confirm`}
              message="Batches move to their next semester or graduate, and the old year's semesters are closed. This runs once and cannot be undone automatically."
              onConfirm={async (typed) => {
                if (typed.trim() !== p.newYearName) throw new Error(`Type ${p.newYearName} exactly to confirm`);
                const r = await post<Record<string, unknown>>("/api/v1/rollover", { fromYearId: p.fromYearId, batchIds: null });
                setDone(r);
                toast("success", "Rollover complete");
                preview.refetch();
              }} />
          </div>}
          {done && <p className="alert alert-success">Created {String(done.termsCreated)} semester(s); {(done.batches as unknown[]).length} batch(es) updated.</p>}
        </div>
      )}
    </>
  );
}

// ================================================================== exports

const FILTER_FIELDS: Record<string, FieldDef> = {
  departmentId: { name: "departmentId", label: "Department", type: "select", optionsFrom: { endpoint: "/api/v1/departments", label: "name" } },
  programId: { name: "programId", label: "Programme", type: "select", optionsFrom: { endpoint: "/api/v1/college/programs", label: "name" } },
  batchId: { name: "batchId", label: "Batch", type: "select", optionsFrom: { endpoint: "/api/v1/college/batches", label: (r: { label?: string; name: string }) => r.label ?? r.name } },
  status: { name: "status", label: "Student status", type: "select", options: ["ACTIVE", "SUSPENDED", "TRANSFERRED", "WITHDRAWN", "GRADUATED"] },
  termId: { name: "termId", label: "Semester", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/college/terms", label: "name" } },
  threshold: { name: "threshold", label: "Below attendance %", type: "number", min: 1, max: 100 },
  examId: { name: "examId", label: "Exam", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/exams", label: "name" } },
  overdueOnly: { name: "overdueOnly", label: "Overdue only", type: "checkbox" },
  from: { name: "from", label: "From", type: "date", required: true },
  to: { name: "to", label: "To (at most 31 days)", type: "date", required: true },
  action: { name: "action", label: "Action starts with", placeholder: "e.g. student." },
};

export function ExportsPage() {
  const qc = useQueryClient();
  const toast = useToast();
  const [report, setReport] = useState<ReportInfo | null>(null);
  const reports = useQuery({ queryKey: ["export-reports"], queryFn: () => get<ReportInfo[]>("/api/v1/exports/reports") });
  const jobs = useQuery({
    queryKey: ["exports"], queryFn: () => get<ExportJob[]>("/api/v1/exports"),
    refetchInterval: (q) => (q.state.data ?? []).some((j) => j.status === "QUEUED" || j.status === "RUNNING") ? 3000 : false,
  });
  return (
    <>
      <PageHeader title="Reports & exports" description="Download CSV reports. Exports run in the background; you get only the data your role may see." />
      {reports.isLoading ? <Spinner /> : (reports.data ?? []).length === 0 ? <EmptyState title="No reports are available to your role" /> : (
        <div className="course-grid">
          {reports.data!.map((r) => (
            <button key={r.code} type="button" className="course-card" onClick={() => setReport(r)}>
              <strong>{r.title}</strong>
              <span className="muted small">{r.description}</span>
            </button>
          ))}
        </div>
      )}
      <Card title={<h3>Your exports</h3>} bodyless>
        <DataTable rows={jobs.data ?? []} loading={jobs.isLoading} error={jobs.error} rowKey={(r) => r.id} empty={<div className="card-body muted">No exports yet.</div>} columns={[
          { key: "r", header: "Report", render: (j) => <>{reports.data?.find((r) => r.code === j.report)?.title ?? j.report}<br /><span className="muted small">{Object.entries(j.params).map(([k, v]) => `${k}: ${v}`).join(" · ")}</span></> },
          { key: "t", header: "Requested", render: (j) => fmtDateTime(j.createdAt) },
          { key: "s", header: "Status", render: (j) => <><StatusBadge status={j.status} />{j.error && <span className="muted small"> {j.error}</span>}</> },
          { key: "n", header: "Rows", render: (j) => j.rowCount ?? "—" },
          { key: "d", header: "", render: (j) => j.fileId && <a className="btn btn-sm" href={`/api/v1/files/${j.fileId}/content`} download><Download size={14} aria-hidden="true" /> CSV</a> },
        ]} />
      </Card>
      <FormDialog title={report?.title ?? ""} open={report !== null} onClose={() => setReport(null)} submitLabel="Start export"
        intro={<p className="muted small">{report?.description}</p>}
        fields={(report?.filters ?? []).map((f) => FILTER_FIELDS[f]).filter(Boolean)}
        initial={report?.code === "ATTENDANCE_SHORTAGE" ? { threshold: 75 } : report?.code === "FEE_DUES" ? { overdueOnly: true } : {}}
        onSubmit={async (v) => {
          const params: Record<string, string> = {};
          for (const [k, val] of Object.entries(v)) if (val !== "" && val != null) params[k] = String(val);
          await post("/api/v1/exports", { report: report!.code, params });
          toast("success", "Export started");
          qc.invalidateQueries({ queryKey: ["exports"] });
        }} />
    </>
  );
}
