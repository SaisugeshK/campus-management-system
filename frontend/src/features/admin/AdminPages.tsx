import { useState } from "react";
import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/react-query";
import { get, put } from "../../api/client";
import type { Page } from "../../api/types";
import { DataTable, Pagination } from "../../components/DataTable";
import { Button, Card, Dialog, ErrorBox, Field, PageHeader } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDateTime } from "../../lib/format";

interface Setting { key: string; value: string; valueType: string; description: string; updatedAt: string }

export function SettingsPage() {
  const qc = useQueryClient();
  const toast = useToast();
  const list = useQuery({ queryKey: ["settings"], queryFn: () => get<Setting[]>("/api/v1/settings") });
  const [editing, setEditing] = useState<Setting | null>(null);
  const [value, setValue] = useState("");
  const [error, setError] = useState<unknown>(null);
  return (
    <>
      <PageHeader title="Policy settings" description="Institutional rules used by attendance, leave, finance, library and approvals. Changes are audited." />
      <Card bodyless>
        <DataTable rows={list.data} loading={list.isLoading} error={list.error} rowKey={(s) => s.key} caption="Policy settings" columns={[
          { key: "key", header: "Setting", render: (s) => <><code>{s.key}</code><div className="subtle">{s.description}</div></> },
          { key: "value", header: "Value", render: (s) => <strong>{s.value}</strong> },
          { key: "updated", header: "Updated", render: (s) => fmtDateTime(s.updatedAt) },
          { key: "x", header: "", render: (s) => <Button size="sm" onClick={() => { setEditing(s); setValue(s.value); setError(null); }}>Change</Button> },
        ]} />
      </Card>
      <Dialog title={`Change ${editing?.key ?? ""}`} open={!!editing} onClose={() => setEditing(null)} footer={
        <>
          <Button onClick={() => setEditing(null)}>Cancel</Button>
          <Button variant="primary" onClick={async () => {
            try {
              await put(`/api/v1/settings/${editing!.key}`, { value });
              qc.invalidateQueries({ queryKey: ["settings"] });
              toast("success", "Setting updated");
              setEditing(null);
            } catch (e) {
              setError(e);
            }
          }}>Save</Button>
        </>
      }>
        <div className="stack">
          <p className="muted">{editing?.description}</p>
          <Field label={`Value (${editing?.valueType.toLowerCase()})`} htmlFor="setting-value">
            {editing?.valueType === "BOOLEAN"
              ? <select id="setting-value" className="select" value={value} onChange={(e) => setValue(e.target.value)}><option value="true">true</option><option value="false">false</option></select>
              : <input id="setting-value" className="input" value={value} onChange={(e) => setValue(e.target.value)} />}
          </Field>
          <ErrorBox error={error} />
        </div>
      </Dialog>
    </>
  );
}

interface AuditView { id: string; occurredAt: string; actorName: string | null; onBehalfOf: string | null; action: string; entityType: string; entityId: string | null; summary: string | null; details: string | null; ipAddress: string | null; correlationId: string | null }

export function AuditPage() {
  const [page, setPage] = useState(0);
  const [filters, setFilters] = useState({ entityType: "", action: "", entityId: "" });
  const list = useQuery({
    queryKey: ["audit", page, filters],
    queryFn: () => get<Page<AuditView>>("/api/v1/audit", { page, size: 50, ...filters }),
    placeholderData: keepPreviousData,
  });
  return (
    <>
      <PageHeader title="Audit log" description="Immutable history of administrative and business actions." />
      <Card bodyless>
        <div className="toolbar">
          {(["entityType", "action", "entityId"] as const).map((k) => (
            <div className="field" key={k}>
              <label htmlFor={`audit-${k}`}>{k === "entityType" ? "Record type" : k === "action" ? "Action starts with" : "Record id"}</label>
              <input id={`audit-${k}`} className="input" value={filters[k]} onChange={(e) => { setFilters({ ...filters, [k]: e.target.value }); setPage(0); }} />
            </div>
          ))}
        </div>
        <DataTable rows={list.data?.items} loading={list.isLoading} error={list.error} rowKey={(a) => a.id} caption="Audit events" columns={[
          { key: "at", header: "When", render: (a) => <span className="nowrap">{fmtDateTime(a.occurredAt)}</span> },
          { key: "actor", header: "Actor", render: (a) => a.actorName ?? "System" },
          { key: "action", header: "Action", render: (a) => <code>{a.action}</code> },
          { key: "entity", header: "Record", render: (a) => <>{a.entityType}<div className="subtle mono">{a.entityId}</div></> },
          { key: "summary", header: "Summary", render: (a) => <>{a.summary}{a.details && <div className="subtle mono" style={{ wordBreak: "break-all" }}>{a.details}</div>}</> },
        ]} />
        {list.data && <Pagination page={list.data.page} totalPages={list.data.totalPages} totalElements={list.data.totalElements} onPage={setPage} />}
      </Card>
    </>
  );
}

interface CapturedEmail { id: string; to: string; subject: string; body: string; createdAt: string }

/** Demo-only viewer for captured outbound email (invitations, resets, notifications). Never available in production. */
export function MailboxPage() {
  const [to, setTo] = useState("");
  const [open, setOpen] = useState<CapturedEmail | null>(null);
  const list = useQuery({ queryKey: ["mailbox", to], queryFn: () => get<CapturedEmail[]>("/api/v1/dev/mailbox", { to }), refetchInterval: 10_000 });
  return (
    <>
      <PageHeader title="Demo mailbox" description="Emails are captured locally in the demo environment instead of being sent." />
      <Card bodyless>
        <div className="toolbar">
          <div className="field"><label htmlFor="mb-to">Recipient</label><input id="mb-to" className="input" value={to} onChange={(e) => setTo(e.target.value)} placeholder="user@college.example" /></div>
        </div>
        <DataTable rows={list.data} loading={list.isLoading} error={list.error} rowKey={(m) => m.id} onRowClick={setOpen} caption="Captured emails" columns={[
          { key: "at", header: "Received", render: (m) => fmtDateTime(m.createdAt) },
          { key: "to", header: "To" },
          { key: "subject", header: "Subject", render: (m) => <strong>{m.subject}</strong> },
        ]} />
      </Card>
      <Dialog title={open?.subject ?? ""} open={!!open} onClose={() => setOpen(null)} wide>
        <p className="subtle">To {open?.to} · {fmtDateTime(open?.createdAt)}</p>
        <pre style={{ whiteSpace: "pre-wrap", wordBreak: "break-word" }}>{open?.body}</pre>
        <ErrorBox error={null} />
      </Dialog>
    </>
  );
}
