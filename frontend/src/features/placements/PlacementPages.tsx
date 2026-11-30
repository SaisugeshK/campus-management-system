import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router";
import { Briefcase, MapPin } from "lucide-react";
import { get, post, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import type { FieldDef } from "../../components/Form";
import { Badge, Button, Card, ConfirmButton, Details, EmptyState, ErrorBox, PageHeader, Spinner, Stat, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtDateTime, fmtMoney, fmtNumber, humanize } from "../../lib/format";

interface Eligibility { eligible: boolean; reasons: string[]; cgpa: number | null; backlogs: number }
interface Drive {
  id: string; companyId: string; companyName: string; kind: string; title: string; roleTitle: string; description: string | null; location: string | null;
  packageAmount: number | null; currency: string; minCgpa: number | null; maxBacklogs: number | null; graduatingYear: number | null; applicationDeadline: string;
  driveDate: string | null; status: string; programIds: string[]; programNames: string[]; applicants: number; selected: number; version: number;
  myApplicationStatus: string | null; myApplicationId: string | null; myEligibility: Eligibility | null;
}
interface Offer { id: string; kind: string; packageAmount: number | null; currency: string; joiningDate: string | null; endDate: string | null; status: string; respondedAt: string | null }
interface Application { id: string; driveId: string; driveTitle: string; companyName: string; kind: string; studentId: string; rollNo: string; studentName: string; program: string; status: string; cgpaAtApply: number | null; backlogsAtApply: number; roundNote: string | null; appliedAt: string; offer: Offer | null }
interface Company { id: string; name: string; sector: string | null; website: string | null; contactName: string | null; contactEmail: string | null; contactPhone: string | null; notes: string | null; drives: number; offers: number }
interface Stats { students: number; placed: number; internships: number; highestPackage: number | null; averagePackage: number | null; byProgram: { program: string; students: number; placed: number }[] }

function pkg(d: { kind: string; packageAmount: number | null; currency: string }) {
  if (!d.packageAmount) return "—";
  return `${fmtMoney(d.packageAmount, d.currency)}${d.kind === "INTERNSHIP" ? " / month" : " / year"}`;
}

const DRIVE_FIELDS: FieldDef[] = [
  { name: "companyId", label: "Company", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/placements/companies", label: "name" } },
  { name: "kind", label: "Kind", type: "select", required: true, options: ["PLACEMENT", "INTERNSHIP"] },
  { name: "title", label: "Drive title", required: true, span: 2 },
  { name: "roleTitle", label: "Role", required: true },
  { name: "location", label: "Location" },
  { name: "packageAmount", label: "CTC per year / stipend per month", type: "money" },
  { name: "programIds", label: "Eligible programmes (none = all)", type: "multiselect", optionsFrom: { endpoint: "/api/v1/college/programs", label: "name" } },
  { name: "minCgpa", label: "Minimum CGPA", type: "number", min: 0, max: 10, step: 0.1 },
  { name: "maxBacklogs", label: "Maximum open backlogs", type: "number", min: 0, max: 20 },
  { name: "graduatingYear", label: "Graduating year (optional)", type: "number", min: 2000, max: 2100 },
  { name: "applicationDeadline", label: "Applications close", type: "datetime", required: true },
  { name: "driveDate", label: "Drive date", type: "date" },
  { name: "description", label: "Description", type: "textarea", span: 2 },
];

function driveBody(v: Record<string, any>, version?: number) {
  const n = (x: any) => (x === "" || x == null ? null : Number(x));
  return { ...v, packageAmount: n(v.packageAmount), minCgpa: n(v.minCgpa), maxBacklogs: n(v.maxBacklogs), graduatingYear: n(v.graduatingYear),
    applicationDeadline: new Date(v.applicationDeadline).toISOString(), driveDate: v.driveDate || null, programIds: v.programIds ?? [], version };
}

export function PlacementsPage() {
  const { can } = useAuth();
  const officer = can("placements.manage");
  const navigate = useNavigate();
  const qc = useQueryClient();
  const [tab, setTab] = useState<"drives" | "applications" | "companies" | "stats">("drives");
  const [creating, setCreating] = useState(false);
  const [company, setCompany] = useState<Company | "new" | null>(null);
  const drives = useQuery({ queryKey: ["drives"], queryFn: () => get<Drive[]>("/api/v1/placements/drives"), enabled: tab === "drives" });
  const apps = useQuery({ queryKey: ["my-applications"], queryFn: () => get<Application[]>("/api/v1/placements/applications/mine"), enabled: tab === "applications" });
  const companies = useQuery({ queryKey: ["companies"], queryFn: () => get<Company[]>("/api/v1/placements/companies"), enabled: tab === "companies" });
  const stats = useQuery({ queryKey: ["placement-stats"], queryFn: () => get<Stats>("/api/v1/placements/stats"), enabled: tab === "stats" });
  const tabs: { id: typeof tab; label: string }[] = [{ id: "drives", label: officer ? "Drives" : "Open drives" }];
  if (!officer) tabs.push({ id: "applications", label: "My applications" });
  if (officer) tabs.push({ id: "companies", label: "Companies" }, { id: "stats", label: "Statistics" });
  return (
    <>
      <PageHeader title="Placements & internships" description={officer ? "Companies, drives, applications and offers." : "Drives you can apply to, and your applications and offers."}
        actions={officer && <>
          <Button onClick={() => setCompany("new")}>Add company</Button>
          <Button variant="primary" onClick={() => setCreating(true)}>New drive</Button>
        </>} />
      <Tabs value={tab} onChange={setTab} tabs={tabs} />
      {tab === "drives" && (drives.isLoading ? <Spinner /> : drives.error ? <ErrorBox error={drives.error} /> : drives.data!.length === 0 ? <EmptyState title="No drives right now" /> : (
        <div className="stack">
          {drives.data!.map((d) => (
            <Link key={d.id} to={`/placements/drives/${d.id}`} className="post-card">
              <span className="post-icon" aria-hidden="true"><Briefcase size={18} /></span>
              <span className="post-main">
                <strong>{d.companyName} — {d.roleTitle}</strong>
                <span className="muted small">{humanize(d.kind)} · {pkg(d)}{d.location && <> · <MapPin size={12} aria-hidden="true" /> {d.location}</>} · apply by {fmtDateTime(d.applicationDeadline)}</span>
              </span>
              {officer ? <><StatusBadge status={d.status} /><span className="muted small">{d.applicants} applied</span></>
                : d.myApplicationStatus ? <StatusBadge status={d.myApplicationStatus} />
                : d.myEligibility && (d.myEligibility.eligible ? <Badge tone="success">Eligible</Badge> : <Badge tone="warning">Not eligible</Badge>)}
            </Link>
          ))}
        </div>
      ))}
      {tab === "applications" && <MyApplications apps={apps.data} loading={apps.isLoading} error={apps.error} refresh={() => qc.invalidateQueries({ queryKey: ["my-applications"] })} />}
      {tab === "companies" && (
        <Card bodyless>
          <DataTable rows={companies.data ?? []} loading={companies.isLoading} error={companies.error} rowKey={(r) => r.id} onRowClick={setCompany} empty={<EmptyState title="No companies yet" />} columns={[
            { key: "name", header: "Company", render: (r) => <>{r.name}{r.sector && <span className="muted small"> · {r.sector}</span>}</> },
            { key: "contact", header: "Contact", render: (r) => r.contactName ? <>{r.contactName}{r.contactEmail && <span className="muted small"> · {r.contactEmail}</span>}</> : "—" },
            { key: "drives", header: "Drives", render: (r) => r.drives },
            { key: "offers", header: "Accepted offers", render: (r) => r.offers },
          ]} />
        </Card>
      )}
      {tab === "stats" && (stats.isLoading ? <Spinner /> : stats.data && (
        <div className="stack">
          <div className="grid-4">
            <Stat label="Students" value={stats.data.students} />
            <Stat label="Placed" value={stats.data.placed} hint={stats.data.students ? `${fmtNumber((stats.data.placed * 100) / stats.data.students, 0)}%` : undefined} />
            <Stat label="Highest package" value={stats.data.highestPackage ? fmtMoney(stats.data.highestPackage) : "—"} />
            <Stat label="Average package" value={stats.data.averagePackage ? fmtMoney(stats.data.averagePackage) : "—"} />
          </div>
          <Card bodyless>
            <DataTable rows={stats.data.byProgram} rowKey={(r) => r.program} columns={[
              { key: "p", header: "Programme", render: (r) => r.program }, { key: "s", header: "Students", render: (r) => r.students },
              { key: "pl", header: "Placed", render: (r) => r.placed },
            ]} />
          </Card>
        </div>
      ))}
      <FormDialog title="New drive" open={creating} onClose={() => setCreating(false)} wide fields={DRIVE_FIELDS} initial={{ kind: "PLACEMENT" }} submitLabel="Create draft"
        onSubmit={async (v) => { const d = await post<Drive>("/api/v1/placements/drives", driveBody(v)); navigate(`/placements/drives/${d.id}`); }} />
      <FormDialog title={company === "new" ? "Add company" : "Edit company"} open={company !== null} onClose={() => setCompany(null)} wide editing={company !== "new"}
        fields={[
          { name: "name", label: "Name", required: true }, { name: "sector", label: "Sector" }, { name: "website", label: "Website", span: 2 },
          { name: "contactName", label: "Contact person" }, { name: "contactEmail", label: "Contact email", type: "email" }, { name: "contactPhone", label: "Contact phone" },
          { name: "notes", label: "Notes", type: "textarea", span: 2 },
        ]}
        initial={company && company !== "new" ? company : {}}
        onSubmit={async (v) => {
          if (company === "new") await post("/api/v1/placements/companies", v); else await put(`/api/v1/placements/companies/${(company as Company).id}`, v);
          qc.invalidateQueries({ queryKey: ["companies"] });
        }} />
    </>
  );
}

function MyApplications({ apps, loading, error, refresh }: { apps?: Application[]; loading: boolean; error: unknown; refresh: () => void }) {
  const toast = useToast();
  return (
    <Card bodyless>
      <DataTable rows={apps ?? []} loading={loading} error={error} rowKey={(r) => r.id} empty={<EmptyState title="You have not applied yet" />} columns={[
        { key: "drive", header: "Drive", render: (r) => <Link to={`/placements/drives/${r.driveId}`}>{r.companyName} — {r.driveTitle}</Link> },
        { key: "kind", header: "Kind", render: (r) => humanize(r.kind) },
        { key: "applied", header: "Applied", render: (r) => fmtDate(r.appliedAt.slice(0, 10)) },
        { key: "status", header: "Status", render: (r) => <><StatusBadge status={r.status} />{r.roundNote && <span className="muted small"> {r.roundNote}</span>}</> },
        { key: "offer", header: "Offer", render: (r) => !r.offer ? "—" : r.offer.status === "OFFERED" ? <div className="row">
          <span>{pkg(r.offer)}{r.offer.joiningDate && <span className="muted small"> · joins {fmtDate(r.offer.joiningDate)}</span>}</span>
          <ConfirmButton size="sm" variant="primary" label="Accept" title="Accept this offer?" message={r.kind === "PLACEMENT" ? "Accepting a full-time offer withdraws your other open placement applications." : undefined}
            onConfirm={async () => { await post(`/api/v1/placements/offers/${r.offer!.id}/respond`, { accept: true }); toast("success", "Offer accepted"); refresh(); }} />
          <ConfirmButton size="sm" label="Decline" title="Decline this offer?" onConfirm={async () => { await post(`/api/v1/placements/offers/${r.offer!.id}/respond`, { accept: false }); refresh(); }} />
        </div> : <StatusBadge status={r.offer.status} /> },
        { key: "x", header: "", render: (r) => ["APPLIED", "SHORTLISTED"].includes(r.status) && <ConfirmButton size="sm" label="Withdraw" title="Withdraw this application?"
          onConfirm={async () => { await post(`/api/v1/placements/applications/${r.id}/withdraw`, {}); refresh(); }} /> },
      ]} />
    </Card>
  );
}

export function DrivePage() {
  const { id } = useParams();
  const { can } = useAuth();
  const officer = can("placements.manage");
  const qc = useQueryClient();
  const toast = useToast();
  const [editing, setEditing] = useState(false);
  const [offering, setOffering] = useState<Application | null>(null);
  const q = useQuery({ queryKey: ["drive", id], queryFn: () => get<Drive>(`/api/v1/placements/drives/${id}`) });
  const apps = useQuery({ queryKey: ["drive-apps", id], queryFn: () => get<Application[]>(`/api/v1/placements/drives/${id}/applications`), enabled: officer });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const d = q.data!;
  const refresh = () => { qc.invalidateQueries({ queryKey: ["drive", id] }); qc.invalidateQueries({ queryKey: ["drive-apps", id] }); qc.invalidateQueries({ queryKey: ["drives"] }); };
  const status = async (s: string) => { await post(`/api/v1/placements/drives/${id}/status`, { status: s }); refresh(); };
  const appStatus = async (a: Application, s: string, note?: string) => { await post(`/api/v1/placements/applications/${a.id}/status`, { status: s, note: note || null }); refresh(); };
  return (
    <>
      <PageHeader title={`${d.companyName} — ${d.roleTitle}`} crumbs={<Link to="/placements">Placements</Link>} description={<>{d.title} · {humanize(d.kind)} · <StatusBadge status={d.status} /></>}
        actions={officer ? <>
          {["DRAFT", "OPEN"].includes(d.status) && <Button onClick={() => setEditing(true)}>Edit</Button>}
          {d.status === "DRAFT" && <Button variant="primary" onClick={() => status("OPEN")}>Open for applications</Button>}
          {d.status === "OPEN" && <Button onClick={() => status("CLOSED")}>Close applications</Button>}
          {d.status === "CLOSED" && <Button onClick={() => status("COMPLETED")}>Mark completed</Button>}
          {!["COMPLETED", "CANCELLED"].includes(d.status) && <ConfirmButton variant="danger" label="Cancel drive" title="Cancel this drive?" message="Applicants are told." onConfirm={() => status("CANCELLED")} />}
        </> : d.status === "OPEN" && !d.myApplicationStatus && d.myEligibility?.eligible && (
          <Button variant="primary" onClick={async () => { await post(`/api/v1/placements/drives/${id}/apply`, {}); toast("success", "Applied"); refresh(); }}>Apply</Button>
        )} />
      {!officer && d.myEligibility && !d.myEligibility.eligible && !d.myApplicationStatus && <div className="alert alert-warning"><strong>You are not eligible:</strong> {d.myEligibility.reasons.join("; ")}</div>}
      {d.myApplicationStatus && <p className="alert alert-info">Your application: <StatusBadge status={d.myApplicationStatus} /> — see <Link to="/placements">My applications</Link> for offers.</p>}
      <div className="grid-2-1">
        <div className="stack">
          <Card title={<h3>About the role</h3>}><p style={{ whiteSpace: "pre-wrap" }}>{d.description ?? "—"}</p></Card>
          {officer && (
            <Card title={<h3>Applicants <span className="muted small">{d.applicants} · {d.selected} selected</span></h3>} bodyless>
              <DataTable rows={apps.data ?? []} loading={apps.isLoading} rowKey={(r) => r.id} empty={<div className="card-body muted">No applications yet.</div>} columns={[
                { key: "s", header: "Student", render: (r) => <>{r.studentName}<span className="muted small"> · {r.rollNo} · {r.program}</span></> },
                { key: "c", header: "CGPA / backlogs", render: (r) => `${r.cgpaAtApply !== null ? fmtNumber(r.cgpaAtApply, 2) : "—"} / ${r.backlogsAtApply}` },
                { key: "st", header: "Status", render: (r) => <><StatusBadge status={r.status} />{r.offer && <> · offer <StatusBadge status={r.offer.status} /></>}</> },
                { key: "x", header: "", render: (r) => <div className="row">
                  {r.status === "APPLIED" && <Button size="sm" onClick={() => appStatus(r, "SHORTLISTED")}>Shortlist</Button>}
                  {["APPLIED", "SHORTLISTED"].includes(r.status) && <>
                    <Button size="sm" variant="primary" onClick={() => appStatus(r, "SELECTED")}>Select</Button>
                    <ConfirmButton size="sm" label="Reject" title={`Reject ${r.studentName}?`} requireReason reasonLabel="Note to the student" onConfirm={(n) => appStatus(r, "REJECTED", n)} />
                  </>}
                  {r.status === "SELECTED" && !r.offer && <Button size="sm" variant="primary" onClick={() => setOffering(r)}>Make offer</Button>}
                </div> },
              ]} />
            </Card>
          )}
        </div>
        <Card title={<h3>Details</h3>}>
          <Details items={[
            ["Package", pkg(d)], ["Location", d.location ?? "—"], ["Apply by", fmtDateTime(d.applicationDeadline)], ["Drive date", fmtDate(d.driveDate)],
            ["Programmes", d.programNames.length ? d.programNames.join(", ") : "All"], ["Minimum CGPA", d.minCgpa ?? "None"],
            ["Maximum backlogs", d.maxBacklogs ?? "No limit"], ["Graduating year", d.graduatingYear ?? "Any"],
            ...(d.myEligibility ? [["Your CGPA", d.myEligibility.cgpa !== null ? fmtNumber(d.myEligibility.cgpa, 2) : "No results yet"] as [string, React.ReactNode]] : []),
          ]} />
        </Card>
      </div>
      {editing && <FormDialog title="Edit drive" open onClose={() => setEditing(false)} wide editing fields={DRIVE_FIELDS}
        initial={{ ...d, applicationDeadline: d.applicationDeadline.slice(0, 16) }}
        onSubmit={async (v) => { await put(`/api/v1/placements/drives/${id}`, driveBody(v, d.version)); refresh(); }} />}
      <FormDialog title={`Offer for ${offering?.studentName ?? ""}`} open={offering !== null} onClose={() => setOffering(null)} submitLabel="Make offer"
        fields={[
          { name: "packageAmount", label: d.kind === "INTERNSHIP" ? "Stipend per month" : "CTC per year", type: "money" },
          { name: "joiningDate", label: d.kind === "INTERNSHIP" ? "Start date" : "Joining date", type: "date" },
          ...(d.kind === "INTERNSHIP" ? [{ name: "endDate", label: "End date", type: "date" as const }] : []),
        ]}
        initial={{ packageAmount: d.packageAmount ?? "" }}
        onSubmit={async (v) => { await post(`/api/v1/placements/applications/${offering!.id}/offer`, { packageAmount: v.packageAmount === "" ? null : Number(v.packageAmount), joiningDate: v.joiningDate || null, endDate: v.endDate || null }); refresh(); }} />
    </>
  );
}
