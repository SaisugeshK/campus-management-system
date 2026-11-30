import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router";
import { del, get, post, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Attachments } from "../../components/Attachments";
import type { FieldDef } from "../../components/Form";
import { Badge, Button, Card, ConfirmButton, Details, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtMoney, humanize } from "../../lib/format";

interface Collaborator { id: string; userId: string | null; name: string; affiliation: string | null; role: string }
interface Project {
  id: string; title: string; abstractText: string | null; piUserId: string; piName: string; departmentId: string | null; departmentName: string | null;
  fundingAgency: string | null; grantAmount: number | null; currency: string | null; startDate: string | null; endDate: string | null; status: string;
  ethicsRequired: boolean; ethicsStatus: string; ethicsRequestId: string | null; version: number; collaborators: Collaborator[]; publications: number; canEdit: boolean;
}
interface Publication { id: string; projectId: string | null; projectTitle: string | null; ownerName: string; departmentName: string | null; pubType: string; title: string; authors: string; venue: string | null; pubYear: number; doi: string | null; url: string | null; indexedIn: string | null; canEdit: boolean }
interface SummaryRow { departmentName: string; activeProjects: number; grantTotal: number; journal: number; conference: number; other: number }

const PROJECT_FIELDS: FieldDef[] = [
  { name: "title", label: "Title", required: true, span: 2 },
  { name: "abstractText", label: "Abstract", type: "textarea", span: 2 },
  { name: "fundingAgency", label: "Funding agency" },
  { name: "grantAmount", label: "Grant amount", type: "money" },
  { name: "startDate", label: "Start date", type: "date" },
  { name: "endDate", label: "End date", type: "date" },
  { name: "ethicsRequired", label: "Needs ethics clearance (human participants, personal data…)", type: "checkbox", span: 2 },
];

function ethicsBadge(p: Project) {
  if (!p.ethicsRequired) return <span className="muted">Not needed</span>;
  return <StatusBadge status={p.ethicsStatus === "NOT_SUBMITTED" ? "DRAFT" : p.ethicsStatus} />;
}

function projectBody(v: Record<string, any>, version?: number) {
  return { ...v, grantAmount: v.grantAmount === "" || v.grantAmount == null ? null : Number(v.grantAmount), startDate: v.startDate || null,
    endDate: v.endDate || null, ethicsRequired: !!v.ethicsRequired, version };
}

export function ResearchPage() {
  const { can } = useAuth();
  const navigate = useNavigate();
  const qc = useQueryClient();
  const [tab, setTab] = useState<"projects" | "mine" | "publications" | "summary">("projects");
  const [creating, setCreating] = useState(false);
  const [adding, setAdding] = useState(false);
  const projects = useQuery({ queryKey: ["research", tab], queryFn: () => get<Project[]>("/api/v1/research/projects", { mine: tab === "mine" }), enabled: tab === "projects" || tab === "mine" });
  const pubs = useQuery({ queryKey: ["publications"], queryFn: () => get<Publication[]>("/api/v1/research/publications"), enabled: tab === "publications" });
  const summary = useQuery({ queryKey: ["research-summary"], queryFn: () => get<SummaryRow[]>("/api/v1/research/summary"), enabled: tab === "summary" });
  const tabs: { id: typeof tab; label: string }[] = [{ id: "projects", label: "All projects" }, { id: "mine", label: "My projects" }, { id: "publications", label: "Publications" }];
  if (can("research.manage")) tabs.push({ id: "summary", label: "Department summary" });
  return (
    <>
      <PageHeader title="Research" description="Projects, grants, collaborators and publications."
        actions={can("research.submit") && <>
          <Button onClick={() => setAdding(true)}>Add publication</Button>
          <Button variant="primary" onClick={() => setCreating(true)}>New project</Button>
        </>} />
      <Tabs value={tab} onChange={setTab} tabs={tabs} />
      {(tab === "projects" || tab === "mine") && (
        <Card bodyless>
          <DataTable rows={projects.data ?? []} loading={projects.isLoading} error={projects.error} rowKey={(r) => r.id} onRowClick={(r) => navigate(`/research/${r.id}`)}
            empty={<EmptyState title="No projects" />} columns={[
              { key: "title", header: "Project", render: (r) => <>{r.title}<span className="muted small"> · {r.piName}</span></> },
              { key: "dept", header: "Department", render: (r) => r.departmentName ?? "—" },
              { key: "grant", header: "Grant", render: (r) => r.grantAmount ? <>{fmtMoney(r.grantAmount, r.currency)}{r.fundingAgency && <span className="muted small"> · {r.fundingAgency}</span>}</> : "—" },
              { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
              { key: "ethics", header: "Ethics", render: ethicsBadge },
            ]} />
        </Card>
      )}
      {tab === "publications" && (
        <Card bodyless>
          <DataTable rows={pubs.data ?? []} loading={pubs.isLoading} error={pubs.error} rowKey={(r) => r.id} empty={<EmptyState title="No publications recorded" />} columns={[
            { key: "title", header: "Publication", render: (r) => <>{r.url ? <a href={r.url} target="_blank" rel="noreferrer noopener">{r.title}</a> : r.title}<br /><span className="muted small">{r.authors}</span></> },
            { key: "type", header: "Type", render: (r) => humanize(r.pubType) },
            { key: "venue", header: "Venue", render: (r) => <>{r.venue ?? "—"}{r.indexedIn && <> <Badge>{r.indexedIn}</Badge></>}</> },
            { key: "year", header: "Year", render: (r) => r.pubYear },
            { key: "doi", header: "DOI", render: (r) => r.doi ?? "—" },
            { key: "x", header: "", render: (r) => r.canEdit && <ConfirmButton size="sm" label="Remove" title="Remove this publication?"
              onConfirm={async () => { await del(`/api/v1/research/publications/${r.id}`); qc.invalidateQueries({ queryKey: ["publications"] }); }} /> },
          ]} />
        </Card>
      )}
      {tab === "summary" && (
        <Card bodyless>
          <DataTable rows={summary.data ?? []} loading={summary.isLoading} error={summary.error} rowKey={(r) => r.departmentName} columns={[
            { key: "d", header: "Department", render: (r) => r.departmentName },
            { key: "a", header: "Active projects", render: (r) => r.activeProjects },
            { key: "g", header: "Grants (active + completed)", render: (r) => fmtMoney(r.grantTotal) },
            { key: "j", header: "Journal papers", render: (r) => r.journal },
            { key: "c", header: "Conference papers", render: (r) => r.conference },
            { key: "o", header: "Other", render: (r) => r.other },
          ]} />
        </Card>
      )}
      <FormDialog title="New research project" open={creating} onClose={() => setCreating(false)} wide fields={PROJECT_FIELDS} initial={{ ethicsRequired: false }}
        onSubmit={async (v) => { const p = await post<Project>("/api/v1/research/projects", projectBody(v)); navigate(`/research/${p.id}`); }} />
      <PublicationDialog open={adding} onClose={() => setAdding(false)} onSaved={() => { setTab("publications"); qc.invalidateQueries({ queryKey: ["publications"] }); }} />
    </>
  );
}

function PublicationDialog({ open, onClose, projectId, onSaved }: { open: boolean; onClose: () => void; projectId?: string; onSaved: () => void }) {
  return (
    <FormDialog title="Add publication" open={open} onClose={onClose} wide
      fields={[
        { name: "pubType", label: "Type", type: "select", required: true, options: ["JOURNAL", "CONFERENCE", "BOOK", "BOOK_CHAPTER", "PATENT"] },
        { name: "pubYear", label: "Year", type: "number", required: true, min: 1950, max: 2100 },
        { name: "title", label: "Title", required: true, span: 2 },
        { name: "authors", label: "Authors", required: true, span: 2 },
        { name: "venue", label: "Journal / conference / publisher", span: 2 },
        { name: "doi", label: "DOI" },
        { name: "indexedIn", label: "Indexed in", placeholder: "Scopus, Web of Science…" },
        { name: "url", label: "Link", span: 2, placeholder: "https://…" },
      ]}
      initial={{ pubType: "JOURNAL", pubYear: new Date().getFullYear() }}
      onSubmit={async (v) => { await post("/api/v1/research/publications", { ...v, projectId: projectId ?? null, pubYear: Number(v.pubYear) }); onSaved(); }} />
  );
}

export function ResearchProjectPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const toast = useToast();
  const [editing, setEditing] = useState(false);
  const [adding, setAdding] = useState(false);
  const [pub, setPub] = useState(false);
  const q = useQuery({ queryKey: ["research-project", id], queryFn: () => get<Project>(`/api/v1/research/projects/${id}`) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const p = q.data!;
  const set = (x: Project) => qc.setQueryData(["research-project", id], x);
  const canSubmitEthics = p.canEdit && p.ethicsRequired && ["NOT_SUBMITTED", "RETURNED", "REJECTED"].includes(p.ethicsStatus);
  return (
    <>
      <PageHeader title={p.title} crumbs={<Link to="/research">Research</Link>} description={<>Principal investigator {p.piName}{p.departmentName ? ` · ${p.departmentName}` : ""}</>}
        actions={p.canEdit && <>
          <Button onClick={() => setEditing(true)}>Edit</Button>
          {canSubmitEthics && <Button onClick={async () => { set(await post<Project>(`/api/v1/research/projects/${id}/ethics`, {})); toast("success", "Sent for ethics review"); }}>Submit for ethics review</Button>}
          {p.status === "PROPOSED" && <Button variant="primary" onClick={async () => set(await post<Project>(`/api/v1/research/projects/${id}/status`, { status: "ACTIVE" }))}>Start project</Button>}
          {p.status === "ACTIVE" && <Button onClick={async () => set(await post<Project>(`/api/v1/research/projects/${id}/status`, { status: "COMPLETED" }))}>Mark completed</Button>}
        </>} />
      {p.ethicsRequired && p.ethicsStatus !== "APPROVED" && <p className="alert alert-info">This project needs ethics clearance before it can start. Attach the protocol below, then submit it for review (research committee, then principal).</p>}
      <div className="grid-2-1">
        <div className="stack">
          <Card title={<h3>Abstract</h3>}><p style={{ whiteSpace: "pre-wrap" }}>{p.abstractText ?? "—"}</p></Card>
          <Card title={<h3>Team</h3>} actions={p.canEdit && <Button size="sm" onClick={() => setAdding(true)}>Add collaborator</Button>}>
            <ul className="plain-list">
              <li><strong>{p.piName}</strong> <Badge tone="primary">Principal investigator</Badge></li>
              {p.collaborators.map((c) => <li key={c.id}>{c.name}{c.affiliation && <span className="muted small"> · {c.affiliation}</span>} <Badge>{humanize(c.role)}</Badge>
                {p.canEdit && <> <ConfirmButton size="sm" label="Remove" title={`Remove ${c.name}?`} onConfirm={async () => set(await del<Project>(`/api/v1/research/projects/${id}/collaborators/${c.id}`))} /></>}</li>)}
            </ul>
          </Card>
          <Card title={<h3>Protocol and documents</h3>}><Attachments entityType="ResearchProject" entityId={p.id} canUpload={p.canEdit} /></Card>
        </div>
        <Card title={<h3>Details</h3>} actions={<Button size="sm" onClick={() => setPub(true)}>Add publication</Button>}>
          <Details items={[
            ["Status", <StatusBadge status={p.status} />], ["Ethics", ethicsBadge(p)],
            ...(p.ethicsRequestId ? [["Ethics review", <Link to={`/requests/${p.ethicsRequestId}`}>View request</Link>] as [string, React.ReactNode]] : []),
            ["Funding", p.fundingAgency ?? "—"], ["Grant", p.grantAmount ? fmtMoney(p.grantAmount, p.currency) : "—"],
            ["Period", `${fmtDate(p.startDate)} – ${p.endDate ? fmtDate(p.endDate) : "open"}`], ["Publications", p.publications],
          ]} />
        </Card>
      </div>
      {editing && <FormDialog title="Edit project" open onClose={() => setEditing(false)} wide editing fields={PROJECT_FIELDS} initial={p}
        onSubmit={async (v) => set(await put<Project>(`/api/v1/research/projects/${id}`, projectBody(v, p.version)))} />}
      <FormDialog title="Add collaborator" open={adding} onClose={() => setAdding(false)}
        fields={[
          { name: "userId", label: "Colleague", type: "user" },
          { name: "externalName", label: "Or external collaborator", hidden: (v) => !!v.userId },
          { name: "affiliation", label: "Affiliation", hidden: (v) => !!v.userId },
          { name: "role", label: "Role", type: "select", required: true, options: ["CO_INVESTIGATOR", "RESEARCH_SCHOLAR", "STUDENT", "EXTERNAL"] },
        ]}
        initial={{ role: "CO_INVESTIGATOR" }}
        onSubmit={async (v) => set(await post<Project>(`/api/v1/research/projects/${id}/collaborators`, { ...v, userId: v.userId || null }))} />
      <PublicationDialog open={pub} onClose={() => setPub(false)} projectId={p.id} onSaved={() => qc.invalidateQueries({ queryKey: ["research-project", id] })} />
    </>
  );
}
