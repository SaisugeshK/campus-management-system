import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router";
import { CheckCircle2, Megaphone } from "lucide-react";
import { get, post, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Attachments } from "../../components/Attachments";
import type { FieldDef } from "../../components/Form";
import { Badge, Button, Card, ConfirmButton, Details, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtDateTime, humanize } from "../../lib/format";

// ================================================================== types

interface Audience { audience: string; roleCode: string | null; departmentId: string | null; batchId: string | null; label: string | null }
interface PostSummary {
  id: string; kind: string; referenceNo: string | null; title: string; status: string; state: string; departmentId: string | null; departmentName: string | null;
  currentVersion: number; publishedVersion: number | null; requiresAck: boolean; isPublic: boolean; publishAt: string | null; expiresAt: string | null;
  publishedAt: string | null; authorId: string; authorName: string; acknowledged: boolean | null;
}
interface PostDetail {
  summary: PostSummary; title: string; body: string; shownVersion: number | null; draft: { versionNo: number; title: string; body: string; changeNote: string | null } | null;
  audiences: Audience[]; versions: { versionNo: number; title: string; changeNote: string | null; authorName: string; createdAt: string; published: boolean }[];
  approvalRequestId: string | null; canEdit: boolean; canSubmit: boolean; canWithdraw: boolean; canAcknowledge: boolean; canSeeAcknowledgments: boolean; version: number;
}
interface AckReport { versionNo: number; audienceSize: number; acknowledged: number; pending: { userId: string; name: string; email: string }[] }
interface Achievement {
  id: string; ownerUserId: string; ownerName: string; ownerKind: string; departmentName: string | null; category: string; title: string; issuer: string | null;
  achievedOn: string; description: string | null; evidenceUrl: string | null; verificationStatus: string; verifiedByName: string | null; verifiedAt: string | null;
  verificationNote: string | null; publicationStatus: string; publishPublic: boolean; publishedAt: string | null; approvalRequestId: string | null;
  evidenceFiles: number; version: number; canEdit: boolean; canVerify: boolean; canPublish: boolean; history: { action: string; note: string | null; actorName: string | null; at: string }[];
}

const AUDIENCE_ROLES = ["FACULTY", "HOD", "STUDENT", "PARENT", "ACCOUNTANT", "HR", "LIBRARIAN", "TRANSPORT_MANAGER", "HOSTEL_WARDEN", "PRINCIPAL"];
const CATEGORIES = ["EXAM_PASSED", "CERTIFICATION", "QUALIFICATION", "FDP", "CONFERENCE", "PUBLICATION", "PATENT", "GRANT", "AWARD", "OTHER"];

function stateBadge(s: PostSummary) {
  const tone = s.state === "LIVE" ? "success" : s.state === "SCHEDULED" ? "info" : s.state === "WITHDRAWN" || s.state === "REJECTED" ? "danger" : s.state === "EXPIRED" ? undefined : "warning";
  return <Badge tone={tone as any}>{humanize(s.state)}</Badge>;
}

function audienceText(a: Audience) {
  if (a.audience === "ALL") return "Everyone";
  if (a.audience === "STAFF") return "All staff";
  if (a.audience === "STUDENTS") return "All students";
  return `${humanize(a.audience)}: ${a.label ?? a.roleCode ?? ""}`;
}

// ================================================================== posts

export function PostsPage() {
  const { can } = useAuth();
  const navigate = useNavigate();
  const manager = can(["content.author", "content.review", "content.publish"]);
  const [tab, setTab] = useState<"feed" | "manage">("feed");
  const [creating, setCreating] = useState(false);
  const feed = useQuery({ queryKey: ["posts", "feed"], queryFn: () => get<PostSummary[]>("/api/v1/posts") });
  const manage = useQuery({ queryKey: ["posts", "manage"], queryFn: () => get<PostSummary[]>("/api/v1/posts/manage"), enabled: manager && tab === "manage" });
  return (
    <>
      <PageHeader title="Circulars & news" description="Official circulars and campus news addressed to you."
        actions={can("content.author") && <Button variant="primary" onClick={() => setCreating(true)}>New circular</Button>} />
      {manager && <Tabs value={tab} onChange={setTab} tabs={[{ id: "feed", label: "For me" }, { id: "manage", label: "Authoring & review" }]} />}
      {tab === "feed" && (feed.isLoading ? <Spinner /> : feed.error ? <ErrorBox error={feed.error} retry={feed.refetch} /> : feed.data!.length === 0
        ? <EmptyState title="Nothing addressed to you right now" /> : (
          <div className="stack">
            {feed.data!.map((p) => (
              <Link key={p.id} to={`/posts/${p.id}`} className="post-card">
                <span className="post-icon" aria-hidden="true"><Megaphone size={18} /></span>
                <span className="post-main">
                  <strong>{p.title}</strong>
                  <span className="muted small">{p.referenceNo} · {humanize(p.kind)} · {fmtDate((p.publishAt ?? p.publishedAt)?.slice(0, 10))}{p.departmentName ? ` · ${p.departmentName}` : ""}</span>
                </span>
                {p.requiresAck && (p.acknowledged ? <Badge tone="success">Acknowledged</Badge> : <Badge tone="warning">Please acknowledge</Badge>)}
              </Link>
            ))}
          </div>
        ))}
      {tab === "manage" && (
        <Card bodyless>
          <DataTable rows={manage.data ?? []} loading={manage.isLoading} error={manage.error} rowKey={(r) => r.id} onRowClick={(r) => navigate(`/posts/${r.id}`)}
            empty={<EmptyState title="No circulars yet" />} columns={[
              { key: "title", header: "Title", render: (r) => <>{r.title}{r.referenceNo && <span className="muted small"> · {r.referenceNo}</span>}</> },
              { key: "kind", header: "Kind", render: (r) => humanize(r.kind) },
              { key: "author", header: "Author", render: (r) => r.authorName },
              { key: "status", header: "Workflow", render: (r) => <><StatusBadge status={r.status} />{r.publishedVersion && r.currentVersion !== r.publishedVersion && <span className="muted small"> v{r.currentVersion}</span>}</> },
              { key: "state", header: "Readers see", render: (r) => r.publishedVersion ? stateBadge(r) : <span className="muted">—</span> },
            ]} />
        </Card>
      )}
      <PostEditor open={creating} onClose={() => setCreating(false)} onSaved={(d) => navigate(`/posts/${d.summary.id}`)} />
    </>
  );
}

function PostEditor({ open, onClose, existing, onSaved }: { open: boolean; onClose: () => void; existing?: PostDetail; onSaved: (d: PostDetail) => void }) {
  const editingPublished = !!existing?.summary.publishedVersion;
  const source = existing?.draft ?? (existing ? { title: existing.title, body: existing.body } : null);
  const first = existing?.audiences[0];
  const fields: FieldDef[] = [
    { name: "kind", label: "Kind", type: "select", required: true, options: ["CIRCULAR", "NEWS"], disabled: !!existing },
    { name: "departmentId", label: "Reviewing department", type: "select", optionsFrom: { endpoint: "/api/v1/departments", label: "name" }, hint: "Leave empty for a college-wide post (if you may author those).", disabled: !!existing },
    { name: "title", label: "Title", required: true, span: 2, maxLength: 300 },
    { name: "body", label: "Text", type: "textarea", required: true, span: 2 },
    { name: "audience", label: "Audience", type: "select", required: true, options: ["ALL", "STAFF", "STUDENTS", "DEPARTMENT", "BATCH", "ROLE"] },
    { name: "audienceDepartmentId", label: "Department", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/departments", label: "name" }, hidden: (v) => v.audience !== "DEPARTMENT" },
    { name: "batchId", label: "Batch", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/college/batches", label: (r: any) => r.label ?? r.name }, hidden: (v) => v.audience !== "BATCH" },
    { name: "roleCode", label: "Role", type: "select", required: true, options: AUDIENCE_ROLES, hidden: (v) => v.audience !== "ROLE" },
    { name: "publishAt", label: "Publish from (optional)", type: "datetime" },
    { name: "expiresAt", label: "Expires (optional)", type: "datetime" },
    { name: "requiresAck", label: "Readers must acknowledge", type: "checkbox" },
    { name: "isPublic", label: "Also publish on the public website", type: "checkbox" },
    ...(editingPublished && existing?.summary.status !== "DRAFT" && existing?.summary.status !== "RETURNED"
      ? [{ name: "changeNote", label: "What changed", required: true, span: 2 as const, hint: "The new version is reviewed again; the published one stays visible until it is approved." }]
      : [{ name: "changeNote", label: "Change note (optional)", span: 2 as const }]),
  ];
  const initial = existing ? {
    kind: existing.summary.kind, departmentId: existing.summary.departmentId ?? "", title: source!.title, body: source!.body,
    audience: first?.audience ?? "ALL", audienceDepartmentId: first?.departmentId ?? "", batchId: first?.batchId ?? "", roleCode: first?.roleCode ?? "",
    publishAt: existing.summary.publishAt?.slice(0, 16) ?? "", expiresAt: existing.summary.expiresAt?.slice(0, 16) ?? "",
    requiresAck: existing.summary.requiresAck, isPublic: existing.summary.isPublic, changeNote: existing.draft?.changeNote ?? "",
  } : { kind: "CIRCULAR", audience: "ALL", requiresAck: false, isPublic: false };
  return (
    <FormDialog title={existing ? (editingPublished ? "Revise published post" : "Edit post") : "New circular or news"} open={open} onClose={onClose} wide editing={!!existing}
      fields={fields} initial={initial} submitLabel={existing ? "Save" : "Create draft"}
      intro={<p className="muted small">The post goes to department review and then to the publisher. Attach files after saving.</p>}
      onSubmit={async (v) => {
        const audience = { audience: v.audience, roleCode: v.roleCode || null, departmentId: v.audienceDepartmentId || null, batchId: v.batchId || null };
        const body = {
          kind: v.kind, title: v.title, body: v.body, departmentId: v.departmentId || null, requiresAck: !!v.requiresAck, isPublic: !!v.isPublic,
          publishAt: v.publishAt ? new Date(v.publishAt).toISOString() : null, expiresAt: v.expiresAt ? new Date(v.expiresAt).toISOString() : null,
          audiences: [audience], changeNote: v.changeNote || null, version: existing?.version,
        };
        const d = existing ? await put<PostDetail>(`/api/v1/posts/${existing.summary.id}`, body) : await post<PostDetail>("/api/v1/posts", body);
        onSaved(d);
      }} />
  );
}

export function PostDetailPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const toast = useToast();
  const [editing, setEditing] = useState(false);
  const q = useQuery({ queryKey: ["post", id], queryFn: () => get<PostDetail>(`/api/v1/posts/${id}`) });
  const acks = useQuery({ queryKey: ["post-acks", id], queryFn: () => get<AckReport>(`/api/v1/posts/${id}/acknowledgments`), enabled: !!q.data?.canSeeAcknowledgments });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const d = q.data!;
  const s = d.summary;
  const refresh = () => { qc.invalidateQueries({ queryKey: ["post", id] }); qc.invalidateQueries({ queryKey: ["posts"] }); qc.invalidateQueries({ queryKey: ["post-acks", id] }); };
  return (
    <>
      <PageHeader title={d.title} crumbs={<Link to="/posts">Circulars & news</Link>}
        description={<>{s.referenceNo ?? "Not yet published"} · {humanize(s.kind)} · by {s.authorName}{s.departmentName ? ` · ${s.departmentName}` : " · college-wide"}</>}
        actions={<>
          {d.canAcknowledge && <Button variant="primary" onClick={async () => { await post(`/api/v1/posts/${id}/acknowledge`, {}); toast("success", "Acknowledged"); refresh(); }}>
            <CheckCircle2 size={16} aria-hidden="true" /> I have read this</Button>}
          {d.canEdit && <Button onClick={() => setEditing(true)}>{s.publishedVersion && s.status !== "DRAFT" && s.status !== "RETURNED" ? "Revise" : "Edit"}</Button>}
          {d.canSubmit && <Button variant="primary" onClick={async () => { await post(`/api/v1/posts/${id}/submit`, {}); toast("success", "Sent for review"); refresh(); }}>Submit for review</Button>}
          {d.canWithdraw && s.publishedVersion && <ConfirmButton variant="danger" label="Withdraw" title="Withdraw this post?" requireReason confirmLabel="Withdraw"
            message="Readers will no longer see it. History and acknowledgments are kept." onConfirm={async (reason) => { await post(`/api/v1/posts/${id}/withdraw`, { reason }); refresh(); }} />}
        </>} />
      {s.requiresAck && s.acknowledged && <p className="alert alert-success">You acknowledged version {d.shownVersion}.</p>}
      <div className="grid-2-1">
        <div className="stack">
          <Card title={<h3>{d.draft ? `Published text (v${d.shownVersion})` : d.shownVersion ? `Version ${d.shownVersion}` : "Draft"}</h3>}>
            <div className="post-body">{d.body}</div>
          </Card>
          {d.draft && (
            <Card title={<h3>Revision in progress (v{d.draft.versionNo}) <StatusBadge status={s.status} /></h3>}>
              {d.draft.changeNote && <p className="muted small">Change: {d.draft.changeNote}</p>}
              <h4>{d.draft.title}</h4>
              <div className="post-body">{d.draft.body}</div>
            </Card>
          )}
          <Card title={<h3>Attachments</h3>}>
            <Attachments entityType="Post" entityId={s.id} canUpload={d.canSubmit} />
          </Card>
        </div>
        <div className="stack">
          <Card title={<h3>Details</h3>}>
            <Details items={[
              ["Workflow", <StatusBadge status={s.status} />],
              ["Readers see", s.publishedVersion ? stateBadge(s) : "Nothing yet"],
              ["Audience", d.audiences.map(audienceText).join(", ") || "—"],
              ["Publish from", s.publishAt ? fmtDateTime(s.publishAt) : "On approval"],
              ["Expires", s.expiresAt ? fmtDateTime(s.expiresAt) : "Never"],
              ["Acknowledgment", s.requiresAck ? "Required" : "Not required"],
              ["Public website", s.isPublic ? "Yes" : "No"],
              ...(d.approvalRequestId ? [["Approval", <Link to={`/requests/${d.approvalRequestId}`}>View request</Link>] as [string, React.ReactNode]] : []),
            ]} />
          </Card>
          {d.canSeeAcknowledgments && acks.data && (
            <Card title={<h3>Acknowledgments (v{acks.data.versionNo})</h3>}>
              <p><strong>{acks.data.acknowledged}</strong> of {acks.data.audienceSize} readers</p>
              {acks.data.pending.length > 0 && <>
                <p className="muted small">Not yet acknowledged{acks.data.pending.length === 200 ? " (first 200)" : ""}:</p>
                <ul className="plain-list small">{acks.data.pending.slice(0, 30).map((p) => <li key={p.userId}>{p.name}</li>)}</ul>
              </>}
            </Card>
          )}
          {d.versions.length > 0 && (
            <Card title={<h3>Versions</h3>}>
              <ul className="plain-list small">
                {d.versions.map((v) => <li key={v.versionNo}>v{v.versionNo} {v.published && <Badge tone="success">Published</Badge>} · {fmtDateTime(v.createdAt)} · {v.authorName}{v.changeNote ? ` — ${v.changeNote}` : ""}</li>)}
              </ul>
            </Card>
          )}
        </div>
      </div>
      {editing && <PostEditor open onClose={() => setEditing(false)} existing={d} onSaved={() => { setEditing(false); toast("success", "Saved"); refresh(); }} />}
    </>
  );
}

// ================================================================== achievements

export function AchievementsPage({ initialTab }: { initialTab?: "mine" | "published" | "review" }) {
  const { can } = useAuth();
  const navigate = useNavigate();
  const [tab, setTab] = useState<"mine" | "published" | "review">(initialTab ?? (can("achievements.submit") ? "mine" : "published"));
  const [creating, setCreating] = useState(false);
  const list = useQuery({
    queryKey: ["achievements", tab],
    queryFn: () => get<Achievement[]>(tab === "mine" ? "/api/v1/achievements/mine" : tab === "review" ? "/api/v1/achievements/review" : "/api/v1/achievements/published"),
  });
  const tabs: { id: "mine" | "published" | "review"; label: string }[] = [];
  if (can("achievements.submit")) tabs.push({ id: "mine", label: "My achievements" });
  tabs.push({ id: "published", label: "Published" });
  if (can("achievements.verify")) tabs.push({ id: "review", label: "To verify" });
  return (
    <>
      <PageHeader title="Achievements" description="Certifications, exams passed, publications, awards and more. Evidence is verified first; publication is a separate approval."
        actions={can("achievements.submit") && <Button variant="primary" onClick={() => setCreating(true)}>Add achievement</Button>} />
      {tabs.length > 1 && <Tabs value={tab} onChange={setTab} tabs={tabs} />}
      <Card bodyless>
        <DataTable rows={list.data ?? []} loading={list.isLoading} error={list.error} rowKey={(r) => r.id} onRowClick={(r) => navigate(`/achievements/${r.id}`)}
          empty={<EmptyState title={tab === "review" ? "Nothing waiting for verification" : "No achievements yet"} />} columns={[
            { key: "title", header: "Achievement", render: (r) => <>{r.title}{r.issuer && <span className="muted small"> · {r.issuer}</span>}</> },
            ...(tab !== "mine" ? [{ key: "owner", header: "Person", render: (r: Achievement) => <>{r.ownerName}{r.departmentName && <span className="muted small"> · {r.departmentName}</span>}</> }] : []),
            { key: "category", header: "Category", render: (r) => humanize(r.category) },
            { key: "date", header: "Date", render: (r) => fmtDate(r.achievedOn) },
            { key: "verification", header: "Evidence", render: (r) => <StatusBadge status={r.verificationStatus} /> },
            { key: "publication", header: "Publication", render: (r) => r.publicationStatus === "NONE" ? <span className="muted">—</span> : <StatusBadge status={r.publicationStatus} /> },
          ]} />
      </Card>
      <AchievementEditor open={creating} onClose={() => setCreating(false)} onSaved={(a) => navigate(`/achievements/${a.id}`)} />
    </>
  );
}

function AchievementEditor({ open, onClose, existing, onSaved }: { open: boolean; onClose: () => void; existing?: Achievement; onSaved: (a: Achievement) => void }) {
  return (
    <FormDialog title={existing ? "Edit achievement" : "Add achievement"} open={open} onClose={onClose} wide editing={!!existing}
      fields={[
        { name: "category", label: "Category", type: "select", required: true, options: CATEGORIES },
        { name: "achievedOn", label: "Date", type: "date", required: true },
        { name: "title", label: "Title", required: true, span: 2, placeholder: "e.g. AWS Certified Solutions Architect" },
        { name: "issuer", label: "Issued by / venue", span: 2 },
        { name: "evidenceUrl", label: "Verification link (optional)", span: 2, placeholder: "https://…", hint: "Or attach the certificate after saving." },
        { name: "description", label: "Description", type: "textarea", span: 2 },
      ]}
      initial={existing ?? { category: "CERTIFICATION" }}
      onSubmit={async (v) => {
        const body = { category: v.category, title: v.title, issuer: v.issuer || null, achievedOn: v.achievedOn, description: v.description || null, evidenceUrl: v.evidenceUrl || null, version: existing?.version };
        onSaved(existing ? await put<Achievement>(`/api/v1/achievements/${existing.id}`, body) : await post<Achievement>("/api/v1/achievements", body));
      }} />
  );
}

export function AchievementReviewPage() {
  return <AchievementsPage initialTab="review" />;
}

export function AchievementDetailPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const toast = useToast();
  const [editing, setEditing] = useState(false);
  const q = useQuery({ queryKey: ["achievement", id], queryFn: () => get<Achievement>(`/api/v1/achievements/${id}`) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const a = q.data!;
  const mine = a.canEdit || a.canPublish || a.history.length > 0;
  const refresh = () => { qc.invalidateQueries({ queryKey: ["achievement", id] }); qc.invalidateQueries({ queryKey: ["achievements"] }); };
  const act = async (path: string, body: unknown, msg: string) => { await post(`/api/v1/achievements/${id}/${path}`, body); toast("success", msg); refresh(); };
  return (
    <>
      <PageHeader title={a.title} crumbs={<Link to="/achievements">Achievements</Link>}
        description={<>{a.ownerName} · {humanize(a.category)} · {fmtDate(a.achievedOn)}</>}
        actions={<>
          {a.canEdit && <Button onClick={() => setEditing(true)}>Edit</Button>}
          {a.canEdit && a.verificationStatus !== "REJECTED" && <Button variant="primary" onClick={() => act("submit", {}, "Sent for verification")}>Submit for verification</Button>}
          {a.canVerify && <>
            <Button variant="primary" onClick={() => act("verification", { action: "VERIFY" }, "Verified")}>Verify</Button>
            <ConfirmButton label="Return" title="Return for correction" requireReason reasonLabel="What is missing" confirmLabel="Return" onConfirm={(note) => act("verification", { action: "RETURN", note }, "Returned")} />
            <ConfirmButton variant="danger" label="Reject" title="Reject this achievement" requireReason reasonLabel="Why" confirmLabel="Reject" onConfirm={(note) => act("verification", { action: "REJECT", note }, "Rejected")} />
          </>}
          {a.canPublish && <>
            <Button onClick={() => act("publication", { publishPublic: false }, "Sent for publication review")}>Publish on campus</Button>
            <Button variant="primary" onClick={() => act("publication", { publishPublic: true }, "Sent for publication review")}>Publish publicly</Button>
          </>}
          {a.publicationStatus === "PUBLISHED" && mine && <ConfirmButton variant="danger" label="Withdraw publication" title="Withdraw publication?" onConfirm={() => act("publication/withdraw", {}, "Withdrawn")} />}
        </>} />
      {a.verificationNote && (a.verificationStatus === "RETURNED" || a.verificationStatus === "REJECTED") && <p className="alert alert-warning">Verifier's note: {a.verificationNote}</p>}
      <div className="grid-2-1">
        <div className="stack">
          <Card title={<h3>Details</h3>}>
            <Details items={[
              ["Category", humanize(a.category)], ["Issued by", a.issuer ?? "—"], ["Date", fmtDate(a.achievedOn)],
              ["Department", a.departmentName ?? "—"], ["Description", a.description ? <span style={{ whiteSpace: "pre-wrap" }}>{a.description}</span> : "—"],
              ...(a.evidenceUrl ? [["Verification link", <a href={a.evidenceUrl} target="_blank" rel="noreferrer noopener">{a.evidenceUrl}</a>] as [string, React.ReactNode]] : []),
            ]} />
          </Card>
          {mine || a.canVerify ? (
            <Card title={<h3>Evidence</h3>}>
              <Attachments entityType="Achievement" entityId={a.id} canUpload={a.canEdit} />
            </Card>
          ) : null}
        </div>
        <div className="stack">
          <Card title={<h3>Status</h3>}>
            <Details items={[
              ["Evidence", <StatusBadge status={a.verificationStatus} />],
              ...(a.verifiedByName ? [["Verified by", `${a.verifiedByName} · ${fmtDateTime(a.verifiedAt)}`] as [string, React.ReactNode]] : []),
              ["Publication", a.publicationStatus === "NONE" ? "Not proposed" : <StatusBadge status={a.publicationStatus} />],
              ...(a.publicationStatus !== "NONE" ? [["Where", a.publishPublic ? "Public website and campus" : "Campus only"] as [string, React.ReactNode]] : []),
              ...(a.approvalRequestId ? [["Approval", <Link to={`/requests/${a.approvalRequestId}`}>View request</Link>] as [string, React.ReactNode]] : []),
            ]} />
          </Card>
          {a.history.length > 0 && (
            <Card title={<h3>History</h3>}>
              <ul className="plain-list small">
                {a.history.map((h, i) => <li key={i}>{fmtDateTime(h.at)} · {humanize(h.action)}{h.actorName ? ` · ${h.actorName}` : ""}{h.note ? ` — ${h.note}` : ""}</li>)}
              </ul>
            </Card>
          )}
        </div>
      </div>
      {editing && <AchievementEditor open onClose={() => setEditing(false)} existing={a} onSaved={() => { setEditing(false); toast("success", "Saved"); refresh(); }} />}
    </>
  );
}
