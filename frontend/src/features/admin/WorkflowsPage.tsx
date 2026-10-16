import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { get, post, put } from "../../api/client";
import { Badge, Button, Card, ConfirmButton, Dialog, ErrorBox, Field, PageHeader, Spinner } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { useOptions } from "../../components/Form";
import { fmtMoney, humanize } from "../../lib/format";

interface Stage { seq: number; name: string; approverRole: string; approverScope: string; namedUserId?: string | null; quorum: number; dueHours: number; escalateToRole: string | null; minAmount: number | null }
interface Template {
  id: string; requestType: string; name: string; departmentId: string | null; minAmount: number | null; maxAmount: number | null;
  templateVersion: number; active: boolean; requiredAttachments: number; description: string | null; stages: Stage[];
}

const SCOPES = ["DEPARTMENT", "COLLEGE", "ADVISER", "NAMED_USER"];

export function WorkflowsPage() {
  const qc = useQueryClient();
  const toast = useToast();
  const [showInactive, setShowInactive] = useState(false);
  const [editing, setEditing] = useState<Partial<Template> | null>(null);
  const [error, setError] = useState<unknown>(null);
  const list = useQuery({ queryKey: ["templates", showInactive], queryFn: () => get<Template[]>("/api/v1/approvals/templates", { includeInactive: showInactive }) });
  const roles = useOptions({ endpoint: "/api/v1/roles", value: "code", label: "name" });
  const depts = useOptions({ endpoint: "/api/v1/departments", label: "name" });

  const save = async () => {
    setError(null);
    try {
      const body = { ...editing, stages: editing!.stages ?? [] };
      if (editing!.id) await put(`/api/v1/approvals/templates/${editing!.id}`, body);
      else await post("/api/v1/approvals/templates", body);
      toast("success", editing!.id ? "New template version created" : "Template created");
      qc.invalidateQueries({ queryKey: ["templates"] });
      setEditing(null);
    } catch (e) {
      setError(e);
    }
  };
  const setStage = (i: number, patch: Partial<Stage>) => {
    const stages = [...(editing!.stages ?? [])];
    stages[i] = { ...stages[i], ...patch };
    setEditing({ ...editing!, stages });
  };

  return (
    <>
      <PageHeader title="Approval templates" description="Routes for each request type. Editing creates a new version; requests already submitted keep their original route."
                  actions={<>
                    <label className="checkbox"><input type="checkbox" checked={showInactive} onChange={(e) => setShowInactive(e.target.checked)} /> Show old versions</label>
                    <Button variant="primary" onClick={() => setEditing({ requestType: "", name: "", requiredAttachments: 0, stages: [{ seq: 1, name: "HOD approval", approverRole: "HOD", approverScope: "DEPARTMENT", quorum: 1, dueHours: 48, escalateToRole: "PRINCIPAL", minAmount: null }] })}>New template</Button>
                  </>} />
      {list.isLoading && <Spinner />}
      <ErrorBox error={list.error} />
      <div className="grid-2">
        {list.data?.map((t) => (
          <Card key={t.id} title={<div className="row"><h3>{t.name}</h3><Badge>{t.requestType}</Badge><Badge tone={t.active ? "success" : undefined}>v{t.templateVersion}{t.active ? "" : " (inactive)"}</Badge></div>}
                actions={t.active && <>
                  <Button size="sm" onClick={() => setEditing(structuredClone(t))}>Edit</Button>
                  <ConfirmButton size="sm" label="Deactivate" title="Deactivate template?" variant="danger" message="New requests of this type will have no route until another template is active."
                                 onConfirm={async () => { await post(`/api/v1/approvals/templates/${t.id}/deactivate`); qc.invalidateQueries({ queryKey: ["templates"] }); }} />
                </>}>
            {t.description && <p className="muted" style={{ marginBottom: 8 }}>{t.description}</p>}
            <ol style={{ margin: 0, paddingLeft: 20 }}>
              {t.stages.map((s, i) => (
                <li key={i}>
                  <strong>Step {s.seq}:</strong> {s.name} — {humanize(s.approverRole)} ({humanize(s.approverScope)})
                  {s.minAmount != null && <span className="subtle"> · only if amount ≥ {fmtMoney(s.minAmount)}</span>}
                  <span className="subtle"> · due {s.dueHours}h{s.escalateToRole ? `, escalates to ${humanize(s.escalateToRole)}` : ""}</span>
                </li>
              ))}
            </ol>
            {t.requiredAttachments > 0 && <p className="subtle" style={{ marginTop: 8 }}>Requires {t.requiredAttachments} attachment(s)</p>}
          </Card>
        ))}
      </div>
      <Dialog title={editing?.id ? "Edit template (creates new version)" : "New template"} open={!!editing} onClose={() => setEditing(null)} wide
              footer={<><Button onClick={() => setEditing(null)}>Cancel</Button><Button variant="primary" onClick={save}>Save</Button></>}>
        {editing && (
          <div className="stack">
            <div className="form-grid">
              <Field label="Request type code *" htmlFor="t-type" hint="Upper-case, e.g. FIELD_TRIP">
                <input id="t-type" className="input" value={editing.requestType ?? ""} disabled={!!editing.id} onChange={(e) => setEditing({ ...editing, requestType: e.target.value.toUpperCase() })} />
              </Field>
              <Field label="Name *" htmlFor="t-name"><input id="t-name" className="input" value={editing.name ?? ""} onChange={(e) => setEditing({ ...editing, name: e.target.value })} /></Field>
              <Field label="Department (blank = all)" htmlFor="t-dept">
                <select id="t-dept" className="select" value={editing.departmentId ?? ""} onChange={(e) => setEditing({ ...editing, departmentId: e.target.value || null })}>
                  <option value="">All departments</option>
                  {depts.map((d) => <option key={d.value} value={d.value}>{d.label}</option>)}
                </select>
              </Field>
              <Field label="Required attachments" htmlFor="t-att"><input id="t-att" className="input" type="number" min={0} max={10} value={editing.requiredAttachments ?? 0} onChange={(e) => setEditing({ ...editing, requiredAttachments: Number(e.target.value) })} /></Field>
              <Field label="Applies from amount" htmlFor="t-min"><input id="t-min" className="input" type="number" value={editing.minAmount ?? ""} onChange={(e) => setEditing({ ...editing, minAmount: e.target.value === "" ? null : Number(e.target.value) })} /></Field>
              <Field label="Applies up to amount" htmlFor="t-max"><input id="t-max" className="input" type="number" value={editing.maxAmount ?? ""} onChange={(e) => setEditing({ ...editing, maxAmount: e.target.value === "" ? null : Number(e.target.value) })} /></Field>
              <Field label="Description" htmlFor="t-desc" className="span-2"><input id="t-desc" className="input" value={editing.description ?? ""} onChange={(e) => setEditing({ ...editing, description: e.target.value })} /></Field>
            </div>
            <h3>Stages</h3>
            <p className="subtle">Stages with the same step number run in parallel. A stage with a minimum amount only applies when the request amount reaches it.</p>
            {(editing.stages ?? []).map((s, i) => (
              <div key={i} className="card card-body">
                <div className="form-grid">
                  <Field label="Step" htmlFor={`s-seq-${i}`}><input id={`s-seq-${i}`} className="input" type="number" min={1} value={s.seq} onChange={(e) => setStage(i, { seq: Number(e.target.value) })} /></Field>
                  <Field label="Stage name" htmlFor={`s-name-${i}`}><input id={`s-name-${i}`} className="input" value={s.name} onChange={(e) => setStage(i, { name: e.target.value })} /></Field>
                  <Field label="Approver role" htmlFor={`s-role-${i}`}>
                    <select id={`s-role-${i}`} className="select" value={s.approverRole} onChange={(e) => setStage(i, { approverRole: e.target.value })}>
                      {roles.map((r) => <option key={r.value} value={r.value}>{r.label}</option>)}
                    </select>
                  </Field>
                  <Field label="Scope" htmlFor={`s-scope-${i}`}>
                    <select id={`s-scope-${i}`} className="select" value={s.approverScope} onChange={(e) => setStage(i, { approverScope: e.target.value })}>
                      {SCOPES.map((x) => <option key={x} value={x}>{humanize(x)}</option>)}
                    </select>
                  </Field>
                  <Field label="Quorum" htmlFor={`s-q-${i}`}><input id={`s-q-${i}`} className="input" type="number" min={1} value={s.quorum} onChange={(e) => setStage(i, { quorum: Number(e.target.value) })} /></Field>
                  <Field label="Due within (hours)" htmlFor={`s-due-${i}`}><input id={`s-due-${i}`} className="input" type="number" min={1} value={s.dueHours} onChange={(e) => setStage(i, { dueHours: Number(e.target.value) })} /></Field>
                  <Field label="Escalate to" htmlFor={`s-esc-${i}`}>
                    <select id={`s-esc-${i}`} className="select" value={s.escalateToRole ?? ""} onChange={(e) => setStage(i, { escalateToRole: e.target.value || null })}>
                      <option value="">Principal (default)</option>
                      {roles.map((r) => <option key={r.value} value={r.value}>{r.label}</option>)}
                    </select>
                  </Field>
                  <Field label="Only when amount ≥" htmlFor={`s-min-${i}`}><input id={`s-min-${i}`} className="input" type="number" value={s.minAmount ?? ""} onChange={(e) => setStage(i, { minAmount: e.target.value === "" ? null : Number(e.target.value) })} /></Field>
                </div>
                <div style={{ marginTop: 8 }}><Button size="sm" variant="ghost" onClick={() => setEditing({ ...editing, stages: editing.stages!.filter((_, j) => j !== i) })}>Remove stage</Button></div>
              </div>
            ))}
            <div><Button size="sm" onClick={() => setEditing({ ...editing, stages: [...(editing.stages ?? []), { seq: (editing.stages?.length ?? 0) + 1, name: "Principal approval", approverRole: "PRINCIPAL", approverScope: "COLLEGE", quorum: 1, dueHours: 48, escalateToRole: null, minAmount: null }] })}>Add stage</Button></div>
            <ErrorBox error={error} />
          </div>
        )}
      </Dialog>
    </>
  );
}
