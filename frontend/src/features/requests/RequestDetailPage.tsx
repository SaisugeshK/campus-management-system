import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useParams } from "react-router";
import { get, post, put } from "../../api/client";
import { Attachments } from "../../components/Attachments";
import { FormDialog } from "../../components/FormDialog";
import { Button, Card, ConfirmButton, Details, ErrorBox, Field, PageHeader, Spinner, StatusBadge } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDateTime, fmtMoney, humanize } from "../../lib/format";
import type { RequestSummary } from "./MyRequestsPage";
import { REQUEST_FORMS, requestTypeLabel } from "./requestForms";

interface StageView {
  id: string; round: number; seq: number; name: string; approverRole: string; approverScope: string;
  quorum: number; approvals: number; status: string; dueAt: string | null; completedAt: string | null; escalatedAt: string | null;
}
interface DecisionView {
  id: string; stageId: string | null; actorName: string | null; onBehalfOfName: string | null; action: string;
  comment: string | null; revision: number; createdAt: string;
}
interface Detail {
  request: RequestSummary; payload: string | null; subjectType: string | null; subjectId: string | null;
  stages: StageView[]; history: DecisionView[]; versions: { revision: number; title: string; note: string | null; createdAt: string }[];
  allowedActions: string[]; actionableStageId: string | null; actingOnBehalfOf: string | null;
}

/** Shared request view for requesters (history, revise/resubmit/cancel) and approvers (decide). */
export function RequestDetailPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const toast = useToast();
  const [comment, setComment] = useState("");
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [revising, setRevising] = useState(false);
  const q = useQuery({ queryKey: ["request", id], queryFn: () => get<Detail>(`/api/v1/requests/${id}`) });
  if (q.isLoading) return <Spinner />;
  if (q.error || !q.data) return <ErrorBox error={q.error} />;
  const d = q.data;
  const r = d.request;
  const details = parsePayload(d.payload);
  const refresh = (data?: Detail) => {
    if (data) qc.setQueryData(["request", id], data);
    qc.invalidateQueries({ queryKey: ["approvals-inbox"] });
    qc.invalidateQueries({ queryKey: ["my-requests"] });
    qc.invalidateQueries({ queryKey: ["dashboard"] });
  };
  const act = async (action: string, path: string, body: unknown, ok: string) => {
    setBusy(action);
    setError(null);
    try {
      refresh(await post<Detail>(`/api/v1/requests/${id}${path}`, body));
      setComment("");
      toast("success", ok);
    } catch (e) {
      setError(e);
    } finally {
      setBusy(null);
    }
  };
  const can = (a: string) => d.allowedActions.includes(a);
  const form = REQUEST_FORMS[r.requestType];
  const editable = can("REVISE");
  const rounds = [...new Set(d.stages.map((s) => s.round))];

  return (
    <>
      <PageHeader title={r.title} crumbs={<Link to={can("APPROVE") ? "/approvals" : "/requests"}>{can("APPROVE") ? "Approvals" : "My requests"}</Link>}
                  description={<>{requestTypeLabel(r.requestType)} · <StatusBadge status={r.status} /> {r.currentStage && <span className="subtle">waiting on {r.currentStage}</span>}</>}
                  actions={
                    <>
                      {editable && form && <Button onClick={() => setRevising(true)}>Revise</Button>}
                      {can("SUBMIT") && <Button variant="primary" loading={busy === "submit"} onClick={() => act("submit", "/submit", undefined, "Submitted")}>{r.status === "RETURNED" ? "Resubmit" : "Submit"}</Button>}
                      {can("CANCEL") && <ConfirmButton label="Cancel request" title="Cancel this request?" requireReason confirmLabel="Cancel request" variant="danger"
                                                       onConfirm={(reason) => act("cancel", "/cancel", { reason }, "Request cancelled")} />}
                      {can("REVOKE") && <ConfirmButton label="Revoke approval" title="Revoke this approval?" requireReason variant="danger" confirmLabel="Revoke"
                                                       message="Revocation reverses or flags the approved effect and notifies the requester."
                                                       onConfirm={(reason) => act("revoke", "/revoke", { reason }, "Approval revoked")} />}
                    </>
                  } />
      <div className="stack-lg">
        <ErrorBox error={error} />
        {can("APPROVE") && (
          <Card title={`Your decision${d.actingOnBehalfOf ? " (as delegate)" : ""}`}>
            <div className="stack">
              <Field label="Comment" htmlFor="decision-comment" hint="Required when rejecting or returning">
                <textarea id="decision-comment" className="textarea" value={comment} maxLength={2000} onChange={(e) => setComment(e.target.value)} />
              </Field>
              <div className="row">
                <Button variant="primary" loading={busy === "APPROVE"} onClick={() => act("APPROVE", "/decisions", { stageId: d.actionableStageId, action: "APPROVE", comment: comment || null, version: r.version }, "Approved")}>Approve</Button>
                <Button loading={busy === "RETURN"} disabled={!comment.trim()} onClick={() => act("RETURN", "/decisions", { stageId: d.actionableStageId, action: "RETURN", comment, version: r.version }, "Returned for changes")}>Return for changes</Button>
                <Button variant="danger" loading={busy === "REJECT"} disabled={!comment.trim()} onClick={() => act("REJECT", "/decisions", { stageId: d.actionableStageId, action: "REJECT", comment, version: r.version }, "Rejected")}>Reject</Button>
              </div>
            </div>
          </Card>
        )}
        <div className="grid-2">
          <Card title="Details">
            <Details items={[
              ["Requested by", r.requesterName],
              ["Department", r.departmentName],
              ["Amount", r.amount != null ? fmtMoney(r.amount, r.currency) : null],
              ["Submitted", fmtDateTime(r.submittedAt)],
              ["Completed", r.completedAt ? fmtDateTime(r.completedAt) : null],
              ...Object.entries(details).map(([k, v]) => [humanize(k.replace(/([A-Z])/g, "_$1")), typeof v === "boolean" ? (v ? "Yes" : "No") : String(v ?? "—")] as [string, string]),
            ]} />
          </Card>
          <Card title="Approval route">
            {rounds.length === 0 && <p className="muted">Not submitted yet.</p>}
            {rounds.map((round) => (
              <div key={round} className="stack" style={{ marginBottom: 12 }}>
                {rounds.length > 1 && <div className="subtle">Round {round}</div>}
                {d.stages.filter((s) => s.round === round).map((s) => (
                  <div key={s.id} className="row-between">
                    <span><strong>{s.seq}.</strong> {s.name} <span className="subtle">({humanize(s.approverRole)}{s.quorum > 1 ? `, ${s.approvals}/${s.quorum}` : ""})</span></span>
                    <StatusBadge status={s.status} />
                  </div>
                ))}
              </div>
            ))}
          </Card>
        </div>
        <div className="grid-2">
          <Card title="History">
            <ul className="timeline">
              {d.history.map((h) => (
                <li key={h.id}>
                  <div><strong>{humanize(h.action)}</strong> · {h.actorName ?? "System"}{h.onBehalfOfName && <> on behalf of {h.onBehalfOfName}</>}</div>
                  {h.comment && <div className="muted">“{h.comment}”</div>}
                  <div className="subtle">{fmtDateTime(h.createdAt)} · revision {h.revision}</div>
                </li>
              ))}
            </ul>
            {can("COMMENT") && (
              <div className="row" style={{ marginTop: 8 }}>
                <input className="input" style={{ flex: 1 }} aria-label="Add a comment" placeholder="Add a comment…" value={comment} onChange={(e) => setComment(e.target.value)} />
                <Button size="sm" disabled={!comment.trim()} loading={busy === "comment"} onClick={() => act("comment", "/comments", { comment }, "Comment added")}>Comment</Button>
              </div>
            )}
          </Card>
          <Card title="Attachments">
            <Attachments entityType="ApprovalRequest" entityId={r.id} canUpload={editable} />
          </Card>
        </div>
      </div>
      {form && (
        <FormDialog title="Revise request" open={revising} onClose={() => setRevising(false)} wide submitLabel="Save revision"
                    fields={[{ name: "title", label: "Title", required: true, span: 2 },
                      ...(form.amountLabel ? [{ name: "amount", label: form.amountLabel, type: "money" as const }] : []),
                      ...form.fields, { name: "note", label: "What changed?", type: "textarea", span: 2 }]}
                    initial={{ title: r.title, amount: r.amount, ...details }}
                    onSubmit={async (v) => {
                      const { title, amount, note, ...rest } = v;
                      refresh(await put<Detail>(`/api/v1/requests/${id}`, { title, amount: amount ?? null, payload: JSON.stringify(rest), note, version: r.version }));
                      toast("success", "Revision saved — resubmit when ready");
                    }} />
      )}
    </>
  );
}

function parsePayload(payload: string | null): Record<string, unknown> {
  if (!payload) return {};
  try {
    return JSON.parse(payload);
  } catch {
    return { details: payload };
  }
}
