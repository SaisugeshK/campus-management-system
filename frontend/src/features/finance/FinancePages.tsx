import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router";
import { FlaskConical, ShieldCheck } from "lucide-react";
import { del, get, post, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Badge, Button, Card, ConfirmButton, Details, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtDateTime, fmtMoney, humanize, todayIso } from "../../lib/format";

// ================================================================== types

interface Obligation { id: string; feeHead: string; description: string; amount: number; paid: number; concession: number; outstanding: number; currency: string; dueDate: string; overdue: boolean; status: string }
interface Payment { id: string; studentId: string; studentName: string; amount: number; currency: string; method: string; provider: string; providerRef: string | null; status: string; failureReason: string | null; referenceNote: string | null; receiptNo: string | null; receiptId: string | null; sandbox: boolean; reconciled: boolean; createdAt: string; completedAt: string | null; refunded: number }
interface Ledger { id: string; entryType: string; amount: number; currency: string; description: string; createdAt: string }
interface Refund { id: string; paymentId: string; amount: number; reason: string; status: string; approvalRequestId: string | null; createdAt: string; processedAt: string | null }
interface Account { studentId: string; studentName: string; rollNo: string; currency: string; totalCharged: number; totalPaid: number; totalConcession: number; balance: number; overdue: number; obligations: Obligation[]; payments: Payment[]; refunds: Refund[]; ledger: Ledger[]; canPay: boolean; canManage: boolean }
interface PlanItem { id: string; feeHeadId: string; feeHead: string; installmentNo: number; amount: number; dueDate: string }
interface Plan { id: string; name: string; academicYearId: string; academicYear: string; programId: string | null; programCode: string | null; batchId: string | null; batchName: string | null; currency: string; status: string; total: number; students: number; obligations: number; items: PlanItem[] }
interface Due { studentId: string; rollNo: string; studentName: string; batch: string; outstanding: number; overdue: number; oldestDue: string }
interface ReconRow { providerRef: string | null; paymentId: string | null; studentName: string | null; method: string; paymentAmount: number | null; gatewayAmount: number | null; ledgerAmount: number | null; status: string; reconciled: boolean }
interface Recon { date: string; matched: number; mismatched: number; collected: number; rows: ReconRow[] }
interface Receipt { id: string; receiptNo: string; paymentId: string; studentName: string; rollNo: string; program: string; amount: number; currency: string; method: string; providerRef: string | null; issuedAt: string; lines: { description: string; amount: number }[]; collegeName: string; sandbox: boolean }
interface Scheme { id: string; name: string; description: string | null; academicYearId: string; academicYear: string; awardType: string; awardValue: number; opensOn: string; closesOn: string; seats: number | null; awarded: number; applications: number; status: string; open: boolean; myApplicationStatus: string | null }
interface Application { id: string; schemeId: string; schemeName: string; studentId: string; studentName: string; rollNo: string; statement: string; status: string; recommendedAmount: number | null; awardedAmount: number | null; approvalRequestId: string | null; createdAt: string; decidedAt: string | null; maxAward: number }

const newKey = () => (crypto.randomUUID ? crypto.randomUUID() : String(Date.now()) + Math.random());

// ================================================================== student account

export function AccountView({ url }: { url: string }) {
  const qc = useQueryClient();
  const toast = useToast();
  const navigate = useNavigate();
  const [tab, setTab] = useState<"dues" | "payments" | "ledger">("dues");
  const [selected, setSelected] = useState<string[]>([]);
  const [dialog, setDialog] = useState<null | "charge" | "offline" | { refund: Payment } | { waive: Obligation } | { cancel: Obligation }>(null);
  const q = useQuery({ queryKey: ["account", url], queryFn: () => get<Account>(url) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const a = q.data!;
  const refresh = () => { setSelected([]); qc.invalidateQueries({ queryKey: ["account"] }); };
  const open = a.obligations.filter((o) => o.status === "OPEN" || o.status === "PARTIAL");
  const selectedTotal = open.filter((o) => selected.includes(o.id)).reduce((s, o) => s + Number(o.outstanding), 0);
  const pay = async () => {
    try {
      const r = await post<{ checkoutPath: string }>("/api/v1/payments/initiate", { studentId: a.studentId, obligationIds: selected, idempotencyKey: newKey() });
      navigate(r.checkoutPath);
    } catch (e) { toast("error", (e as Error).message); }
  };
  return (
    <div className="stack-lg">
      <div className="money-tiles">
        <div className="money-tile"><span>Outstanding</span><strong>{fmtMoney(a.balance, a.currency)}</strong></div>
        <div className={`money-tile ${Number(a.overdue) > 0 ? "alert" : ""}`}><span>Overdue</span><strong>{fmtMoney(a.overdue, a.currency)}</strong></div>
        <div className="money-tile"><span>Paid</span><strong>{fmtMoney(a.totalPaid, a.currency)}</strong></div>
        <div className="money-tile"><span>Scholarships &amp; waivers</span><strong>{fmtMoney(a.totalConcession, a.currency)}</strong></div>
      </div>
      <Tabs value={tab} onChange={setTab} tabs={[{ id: "dues", label: "Fees" }, { id: "payments", label: `Payments (${a.payments.length})` }, { id: "ledger", label: "Statement" }]} />
      {tab === "dues" && (
        <Card bodyless title={<h3>Fees</h3>} actions={<>
          {a.canManage && <Button size="sm" onClick={() => setDialog("charge")}>Add charge</Button>}
          {a.canManage && open.length > 0 && <Button size="sm" onClick={() => setDialog("offline")}>Record offline payment</Button>}
          {a.canPay && <Button size="sm" variant="primary" disabled={selected.length === 0} onClick={pay}>Pay {selected.length > 0 ? fmtMoney(selectedTotal, a.currency) : "selected"}</Button>}
        </>}>
          <DataTable rows={a.obligations} rowKey={(o) => o.id} empty={<EmptyState title="No fees" />} columns={[
            ...(a.canPay || a.canManage ? [{ key: "sel", header: "", render: (o: Obligation) => (o.status === "OPEN" || o.status === "PARTIAL") && (
              <input type="checkbox" aria-label={`Select ${o.description}`} checked={selected.includes(o.id)}
                onChange={(e) => setSelected(e.target.checked ? [...selected, o.id] : selected.filter((x) => x !== o.id))} />) }] : []),
            { key: "description", header: "Fee", render: (o) => <>{o.description}<div className="muted small">{o.feeHead}</div></> },
            { key: "due", header: "Due", render: (o) => <>{fmtDate(o.dueDate)}{o.overdue && <> <Badge tone="danger">Overdue</Badge></>}</> },
            { key: "amount", header: "Amount", render: (o) => fmtMoney(o.amount, o.currency) },
            { key: "paid", header: "Paid / waived", render: (o) => fmtMoney(Number(o.paid) + Number(o.concession), o.currency) },
            { key: "outstanding", header: "Outstanding", render: (o) => <strong>{fmtMoney(o.outstanding, o.currency)}</strong> },
            { key: "status", header: "Status", render: (o) => <StatusBadge status={o.status} /> },
            ...(a.canManage ? [{ key: "x", header: "", render: (o: Obligation) => (o.status === "OPEN" || o.status === "PARTIAL") && <div className="row">
              <Button size="sm" onClick={() => setDialog({ waive: o })}>Waive</Button>
              {Number(o.paid) === 0 && Number(o.concession) === 0 && <Button size="sm" onClick={() => setDialog({ cancel: o })}>Cancel</Button>}
            </div> }] : []),
          ]} />
        </Card>
      )}
      {tab === "payments" && (
        <Card bodyless>
          <DataTable rows={a.payments} rowKey={(p) => p.id} empty={<EmptyState title="No payments yet" />} columns={[
            { key: "date", header: "Date", render: (p) => fmtDateTime(p.completedAt ?? p.createdAt) },
            { key: "amount", header: "Amount", render: (p) => <>{fmtMoney(p.amount, p.currency)}{Number(p.refunded) > 0 && <div className="muted small">refunded {fmtMoney(p.refunded, p.currency)}</div>}</> },
            { key: "method", header: "Method", render: (p) => <>{humanize(p.method)}{p.sandbox && <> <Badge tone="warning">Sandbox</Badge></>}</> },
            { key: "ref", header: "Reference", render: (p) => p.providerRef ?? p.referenceNote ?? "—" },
            { key: "status", header: "Status", render: (p) => <><StatusBadge status={p.status} />{p.failureReason && <div className="muted small">{p.failureReason}</div>}</> },
            { key: "receipt", header: "Receipt", render: (p) => p.receiptId ? <Link to={`/receipts/${p.receiptId}`}>{p.receiptNo}</Link> : "—" },
            ...(a.canManage ? [{ key: "x", header: "", render: (p: Payment) => p.status === "SUCCEEDED" && <Button size="sm" onClick={() => setDialog({ refund: p })}>Refund</Button> }] : []),
          ]} />
          {a.refunds.length > 0 && (
            <div className="card-body">
              <h4>Refunds</h4>
              <DataTable rows={a.refunds} rowKey={(r) => r.id} columns={[
                { key: "createdAt", header: "Requested", render: (r) => fmtDateTime(r.createdAt) }, { key: "amount", header: "Amount", render: (r) => fmtMoney(r.amount, a.currency) },
                { key: "reason", header: "Reason" }, { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
              ]} />
            </div>
          )}
        </Card>
      )}
      {tab === "ledger" && (
        <Card bodyless>
          <DataTable rows={a.ledger} rowKey={(l) => l.id} empty={<EmptyState title="No entries" />} columns={[
            { key: "createdAt", header: "Date", render: (l) => fmtDateTime(l.createdAt) }, { key: "entryType", header: "Entry", render: (l) => humanize(l.entryType) },
            { key: "description", header: "Description" },
            { key: "amount", header: "Amount", render: (l) => <span className={Number(l.amount) < 0 ? "credit" : ""}>{fmtMoney(l.amount, l.currency)}</span> },
          ]} />
          <p className="card-body muted small">The statement is append-only: corrections appear as new entries, never as edits.</p>
        </Card>
      )}
      <FormDialog title="Add a charge" open={dialog === "charge"} onClose={() => setDialog(null)}
        fields={[
          { name: "feeHeadId", label: "Fee head", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/fees/heads", label: "name" } },
          { name: "amount", label: "Amount", type: "money", required: true, min: 0.01 }, { name: "dueDate", label: "Due", type: "date", required: true },
          { name: "description", label: "Description", required: true, span: 2 },
        ]}
        initial={{ dueDate: todayIso() }}
        onSubmit={async (v) => { await post("/api/v1/fees/obligations", { ...v, studentId: a.studentId, amount: Number(v.amount) }); refresh(); }} />
      <FormDialog title="Record offline payment" open={dialog === "offline"} onClose={() => setDialog(null)}
        intro={<p>Applies to the selected fees (or all open fees if none are selected), earliest due first. A receipt is issued.</p>}
        fields={[
          { name: "amount", label: "Amount received", type: "money", required: true, min: 0.01 },
          { name: "method", label: "Method", type: "select", required: true, options: ["CASH", "CHEQUE", "BANK_TRANSFER"] },
          { name: "reference", label: "Cheque / transfer reference", span: 2 },
        ]}
        initial={{ method: "CASH", amount: selectedTotal || open.reduce((s, o) => s + Number(o.outstanding), 0) }}
        onSubmit={async (v) => {
          await post("/api/v1/payments/offline", { studentId: a.studentId, obligationIds: selected.length ? selected : open.map((o) => o.id), amount: Number(v.amount),
            method: v.method, reference: v.reference, idempotencyKey: newKey() });
          toast("success", "Payment recorded");
          refresh();
        }} />
      {dialog && typeof dialog === "object" && "refund" in dialog && (
        <FormDialog title="Request refund" open onClose={() => setDialog(null)} intro={<p>Needs approval from accounts review and the principal.</p>}
          fields={[{ name: "amount", label: "Amount", type: "money", required: true, min: 0.01 }, { name: "reason", label: "Reason", type: "textarea", required: true, span: 2 }]}
          initial={{ amount: Number(dialog.refund.amount) - Number(dialog.refund.refunded) }}
          onSubmit={async (v) => { await post("/api/v1/refunds", { paymentId: dialog.refund.id, amount: Number(v.amount), reason: v.reason }); toast("success", "Refund sent for approval"); refresh(); }} />
      )}
      {dialog && typeof dialog === "object" && "waive" in dialog && (
        <FormDialog title={`Waive ${dialog.waive.description}`} open onClose={() => setDialog(null)} intro={<p>Waives {fmtMoney(dialog.waive.outstanding, dialog.waive.currency)} still outstanding.</p>}
          fields={[{ name: "reason", label: "Reason", type: "textarea", required: true, span: 2 }]}
          onSubmit={async (v) => { await post(`/api/v1/fees/obligations/${dialog.waive.id}/waive`, v); refresh(); }} />
      )}
      {dialog && typeof dialog === "object" && "cancel" in dialog && (
        <FormDialog title={`Cancel ${dialog.cancel.description}`} open onClose={() => setDialog(null)} intro={<p>For charges raised in error. A reversal entry is added to the statement.</p>}
          fields={[{ name: "reason", label: "Reason", type: "textarea", required: true, span: 2 }]}
          onSubmit={async (v) => { await post(`/api/v1/fees/obligations/${dialog.cancel.id}/cancel`, v); refresh(); }} />
      )}
    </div>
  );
}

export function MyFeesPage() {
  return (
    <>
      <PageHeader title="My fees" description="Select fees and pay online, or pay at the accounts office. Receipts appear under Payments." />
      <AccountView url="/api/v1/fees/me" />
    </>
  );
}

export function StudentFeesPage() {
  const { id } = useParams();
  return (
    <>
      <PageHeader title="Student fees" crumbs={<Link to="/fees">Fees</Link>} />
      <AccountView url={`/api/v1/fees/students/${id}`} />
    </>
  );
}

// ================================================================== sandbox gateway and receipt

export function SandboxCheckoutPage() {
  const { ref } = useParams();
  const navigate = useNavigate();
  const [result, setResult] = useState<Payment | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const q = useQuery({ queryKey: ["sandbox", ref], queryFn: () => get<{ providerRef: string; amount: number; currency: string; payerName: string; status: string }>(`/api/v1/payments/sandbox/${ref}`) });
  const complete = async (outcome: "SUCCESS" | "FAILURE") => {
    setBusy(true);
    setError(null);
    try { setResult(await post<Payment>(`/api/v1/payments/sandbox/${ref}/complete`, { outcome })); } catch (e) { setError(e); } finally { setBusy(false); }
  };
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} />;
  const c = q.data!;
  const status = result?.status ?? c.status;
  return (
    <div className="sandbox-wrap">
      <div className="sandbox-card">
        <div className="sandbox-banner"><FlaskConical size={16} aria-hidden="true" /> Payment sandbox — no real money moves</div>
        <h1>{fmtMoney(c.amount, c.currency)}</h1>
        <p className="muted">Fees for {c.payerName} · reference {c.providerRef}</p>
        {status === "INITIATED" ? (
          <div className="stack">
            <p className="small">This stands in for the bank or card page of a real payment gateway. Choose what the gateway reports; the college records the payment only after the gateway's signed confirmation is verified.</p>
            <Button variant="primary" loading={busy} onClick={() => complete("SUCCESS")}>Simulate successful payment</Button>
            <Button loading={busy} onClick={() => complete("FAILURE")}>Simulate declined payment</Button>
            <ErrorBox error={error} />
          </div>
        ) : (
          <div className="stack">
            <p><StatusBadge status={status} /> {status === "SUCCEEDED" ? "Payment received." : status === "FAILED" ? "The payment was declined; nothing was charged." : "This payment attempt is no longer open."}</p>
            {result?.receiptId && <Link className="btn btn-primary" to={`/receipts/${result.receiptId}`}>View receipt {result.receiptNo}</Link>}
            <Button onClick={() => navigate(-1)}>Back to fees</Button>
          </div>
        )}
        <p className="muted small sandbox-foot"><ShieldCheck size={14} aria-hidden="true" /> Sandbox payments are refused in production.</p>
      </div>
    </div>
  );
}

export function ReceiptPage() {
  const { id } = useParams();
  const q = useQuery({ queryKey: ["receipt", id], queryFn: () => get<Receipt>(`/api/v1/receipts/${id}`) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} />;
  const r = q.data!;
  return (
    <>
      <PageHeader title={`Receipt ${r.receiptNo}`} />
      <section className="receipt" aria-label={`Receipt ${r.receiptNo}`}>
        <header><strong>{r.collegeName}</strong><span>Fee receipt {r.sandbox && <Badge tone="warning">Sandbox — not a real payment</Badge>}</span></header>
        <Details items={[["Receipt no", r.receiptNo], ["Date", fmtDateTime(r.issuedAt)], ["Student", `${r.studentName} (${r.rollNo})`], ["Program", r.program],
          ["Paid by", humanize(r.method) + (r.providerRef ? ` · ${r.providerRef}` : "")]]} />
        <table className="receipt-lines">
          <tbody>
            {r.lines.map((l, i) => <tr key={i}><td>{l.description}</td><td>{fmtMoney(l.amount, r.currency)}</td></tr>)}
            <tr className="total"><td>Total received</td><td>{fmtMoney(r.amount, r.currency)}</td></tr>
          </tbody>
        </table>
        <p className="muted small">Computer-generated receipt. Verify with the accounts office using the receipt number.</p>
      </section>
    </>
  );
}

// ================================================================== fees office

export function FeesAdminPage() {
  const navigate = useNavigate();
  const qc = useQueryClient();
  const [tab, setTab] = useState<"dues" | "plans" | "heads">("dues");
  const [overdueOnly, setOverdueOnly] = useState(false);
  const [q, setQ] = useState("");
  const [creating, setCreating] = useState(false);
  const [head, setHead] = useState<any | null>(null);
  const dues = useQuery({ queryKey: ["dues", overdueOnly, q], queryFn: () => get<Due[]>("/api/v1/fees/dues", { overdueOnly, q }), enabled: tab === "dues" });
  const plans = useQuery({ queryKey: ["fee-plans"], queryFn: () => get<Plan[]>("/api/v1/fees/plans"), enabled: tab === "plans" });
  const heads = useQuery({ queryKey: ["fee-heads"], queryFn: () => get<any[]>("/api/v1/fees/heads"), enabled: tab === "heads" });
  return (
    <>
      <PageHeader title="Fees" description="Dues by student, fee plans and fee heads."
        actions={<>
          {tab === "plans" && <Button variant="primary" onClick={() => setCreating(true)}>New fee plan</Button>}
          {tab === "heads" && <Button variant="primary" onClick={() => setHead("new")}>New fee head</Button>}
        </>} />
      <Tabs value={tab} onChange={setTab} tabs={[{ id: "dues", label: "Dues" }, { id: "plans", label: "Fee plans" }, { id: "heads", label: "Fee heads" }]} />
      {tab === "dues" && (
        <Card bodyless title={<div className="row">
          <input className="input" type="search" placeholder="Search name or roll no" aria-label="Search dues" value={q} onChange={(e) => setQ(e.target.value)} />
          <label className="row small"><input type="checkbox" checked={overdueOnly} onChange={(e) => setOverdueOnly(e.target.checked)} /> Overdue only</label>
        </div>}>
          <DataTable rows={dues.data} loading={dues.isLoading} error={dues.error} rowKey={(r) => r.studentId} onRowClick={(r) => navigate(`/fees/students/${r.studentId}`)}
            empty={<EmptyState title="No outstanding dues" />} columns={[
              { key: "rollNo", header: "Roll no" }, { key: "studentName", header: "Student" }, { key: "batch", header: "Batch" },
              { key: "outstanding", header: "Outstanding", render: (r) => fmtMoney(r.outstanding) },
              { key: "overdue", header: "Overdue", render: (r) => Number(r.overdue) > 0 ? <Badge tone="danger">{fmtMoney(r.overdue)}</Badge> : "—" },
              { key: "oldestDue", header: "Oldest due", render: (r) => fmtDate(r.oldestDue) },
            ]} />
        </Card>
      )}
      {tab === "plans" && (
        <Card bodyless>
          <DataTable rows={plans.data} loading={plans.isLoading} error={plans.error} rowKey={(r) => r.id} onRowClick={(r) => navigate(`/fees/plans/${r.id}`)}
            empty={<EmptyState title="No fee plans" />} columns={[
              { key: "name", header: "Plan" }, { key: "academicYear", header: "Year" }, { key: "scope", header: "Applies to", render: (r) => r.batchName ?? r.programCode ?? "—" },
              { key: "total", header: "Total per student", render: (r) => fmtMoney(r.total, r.currency) }, { key: "students", header: "Students billed" },
              { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
            ]} />
        </Card>
      )}
      {tab === "heads" && (
        <Card bodyless>
          <DataTable rows={heads.data} loading={heads.isLoading} error={heads.error} rowKey={(r) => r.id} onRowClick={setHead} columns={[
            { key: "code", header: "Code" }, { key: "name", header: "Name" }, { key: "refundable", header: "Refundable", render: (r: any) => (r.refundable ? "Yes" : "No") },
            { key: "active", header: "Status", render: (r: any) => <StatusBadge status={r.active ? "ACTIVE" : "CLOSED"} /> },
          ]} />
        </Card>
      )}
      <FormDialog title="New fee plan" open={creating} onClose={() => setCreating(false)}
        fields={[
          { name: "name", label: "Name", required: true, span: 2 },
          { name: "academicYearId", label: "Academic year", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/college/academic-years", label: "name" } },
          { name: "batchId", label: "Batch", type: "select", optionsFrom: { endpoint: "/api/v1/college/batches", label: (r: any) => r.label ?? r.name }, hint: "Or choose a program below" },
          { name: "programId", label: "Program (all batches)", type: "select", optionsFrom: { endpoint: "/api/v1/college/programs", label: "code" } },
        ]}
        onSubmit={async (v) => { const p = await post<Plan>("/api/v1/fees/plans", { ...v, batchId: v.batchId || null, programId: v.programId || null }); navigate(`/fees/plans/${p.id}`); }} />
      <FormDialog title={head === "new" ? "New fee head" : "Edit fee head"} open={!!head} onClose={() => setHead(null)} editing={head !== "new"}
        fields={[
          { name: "code", label: "Code", required: true, disabled: head !== "new", hint: "Capitals, e.g. HOSTEL" }, { name: "name", label: "Name", required: true },
          { name: "refundable", label: "Refundable", type: "checkbox" }, { name: "active", label: "Active", type: "checkbox" },
        ]}
        initial={head && head !== "new" ? head : { active: true }}
        onSubmit={async (v) => {
          if (head === "new") await post("/api/v1/fees/heads", v); else await put(`/api/v1/fees/heads/${head.id}`, v);
          qc.invalidateQueries({ queryKey: ["fee-heads"] });
        }} />
    </>
  );
}

export function FeePlanPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const toast = useToast();
  const [adding, setAdding] = useState(false);
  const q = useQuery({ queryKey: ["fee-plan", id], queryFn: () => get<Plan>(`/api/v1/fees/plans/${id}`) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} />;
  const p = q.data!;
  const refresh = () => qc.invalidateQueries({ queryKey: ["fee-plan", id] });
  const draft = p.status === "DRAFT";
  return (
    <>
      <PageHeader title={p.name} crumbs={<Link to="/fees">Fees</Link>}
        description={<>{p.academicYear} · {p.batchName ?? p.programCode} · {fmtMoney(p.total, p.currency)} per student · <StatusBadge status={p.status} /></>}
        actions={<>
          {draft && <Button onClick={() => setAdding(true)}>Add fee item</Button>}
          {draft && <ConfirmButton label="Activate" variant="primary" title="Activate plan?" message="Items can no longer change after activation." onConfirm={async () => { await post(`/api/v1/fees/plans/${id}/activate`); refresh(); }} />}
          {p.status === "ACTIVE" && <ConfirmButton label="Generate dues" variant="primary" title="Bill students?" message="Creates the fees for every active student in scope. Students already billed are skipped, so this is safe to run again."
            onConfirm={async () => {
              const r = await post<{ students: number; created: number; alreadyExisting: number }>(`/api/v1/fees/plans/${id}/generate`);
              toast("success", `${r.created} fee(s) created for ${r.students} student(s); ${r.alreadyExisting} already existed`);
              refresh();
            }} />}
        </>} />
      <Card bodyless>
        <DataTable rows={p.items} rowKey={(r) => r.id} empty={<EmptyState title="No items yet" />} columns={[
          { key: "feeHead", header: "Fee head" }, { key: "installmentNo", header: "Installment" },
          { key: "amount", header: "Amount", render: (r) => fmtMoney(r.amount, p.currency) }, { key: "dueDate", header: "Due", render: (r) => fmtDate(r.dueDate) },
          { key: "x", header: "", render: (r) => draft && <ConfirmButton size="sm" variant="danger" label="Remove" title="Remove item?" onConfirm={async () => { await del(`/api/v1/fees/plans/${id}/items/${r.id}`); refresh(); }} /> },
        ]} />
      </Card>
      <FormDialog title="Add fee item" open={adding} onClose={() => setAdding(false)}
        fields={[
          { name: "feeHeadId", label: "Fee head", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/fees/heads", label: "name" } },
          { name: "installmentNo", label: "Installment", type: "number", required: true, min: 1, max: 12 },
          { name: "amount", label: "Amount", type: "money", required: true, min: 0.01 }, { name: "dueDate", label: "Due date", type: "date", required: true },
        ]}
        initial={{ installmentNo: 1 }}
        onSubmit={async (v) => { await post(`/api/v1/fees/plans/${id}/items`, { ...v, installmentNo: Number(v.installmentNo), amount: Number(v.amount) }); refresh(); }} />
    </>
  );
}

// ================================================================== payments and reconciliation

export function PaymentsPage() {
  const { can } = useAuth();
  const qc = useQueryClient();
  const toast = useToast();
  const [tab, setTab] = useState<"list" | "recon">("list");
  const [date, setDate] = useState(todayIso());
  const [status, setStatus] = useState("");
  const list = useQuery({ queryKey: ["payments", status], queryFn: () => get<Payment[]>("/api/v1/payments", { status }), enabled: tab === "list" });
  const recon = useQuery({ queryKey: ["recon", date], queryFn: () => get<Recon>("/api/v1/payments/reconciliation", { date }), enabled: tab === "recon" });
  return (
    <>
      <PageHeader title="Payments" description="All payment attempts, and daily reconciliation against the gateway and the ledger." />
      <Tabs value={tab} onChange={setTab} tabs={[{ id: "list", label: "Payments" }, ...(can("finance.reconcile") ? [{ id: "recon" as const, label: "Reconciliation" }] : [])]} />
      {tab === "list" ? (
        <Card bodyless title={<select className="input" aria-label="Status" value={status} onChange={(e) => setStatus(e.target.value)}>
          <option value="">All statuses</option>{["SUCCEEDED", "INITIATED", "FAILED", "EXPIRED"].map((s) => <option key={s} value={s}>{humanize(s)}</option>)}
        </select>}>
          <DataTable rows={list.data} loading={list.isLoading} error={list.error} rowKey={(r) => r.id} empty={<EmptyState title="No payments in the last 30 days" />} columns={[
            { key: "date", header: "Date", render: (p) => fmtDateTime(p.completedAt ?? p.createdAt) },
            { key: "studentName", header: "Student", render: (p) => <Link to={`/fees/students/${p.studentId}`}>{p.studentName}</Link> },
            { key: "amount", header: "Amount", render: (p) => fmtMoney(p.amount, p.currency) },
            { key: "method", header: "Method", render: (p) => <>{humanize(p.method)}{p.sandbox && <> <Badge tone="warning">Sandbox</Badge></>}</> },
            { key: "status", header: "Status", render: (p) => <StatusBadge status={p.status} /> },
            { key: "receipt", header: "Receipt", render: (p) => p.receiptId ? <Link to={`/receipts/${p.receiptId}`}>{p.receiptNo}</Link> : "—" },
            { key: "reconciled", header: "Reconciled", render: (p) => (p.reconciled ? "Yes" : "—") },
          ]} />
        </Card>
      ) : (
        <Card bodyless title={<input type="date" className="input" aria-label="Date" value={date} onChange={(e) => setDate(e.target.value)} />}
          actions={recon.data && recon.data.matched > 0 && <ConfirmButton label="Mark matched as reconciled" variant="primary" title="Reconcile?"
            onConfirm={async () => { await post("/api/v1/payments/reconciliation", { date }); toast("success", "Reconciled"); qc.invalidateQueries({ queryKey: ["recon"] }); }} />}>
          {recon.data && <div className="card-body row wrap">
            <Badge tone="success">{recon.data.matched} matched</Badge>
            <Badge tone={recon.data.mismatched > 0 ? "danger" : undefined}>{recon.data.mismatched} exception(s)</Badge>
            <span className="muted small">Collected {fmtMoney(recon.data.collected)}</span>
          </div>}
          <DataTable rows={recon.data?.rows} loading={recon.isLoading} error={recon.error} rowKey={(r) => r.providerRef ?? r.paymentId ?? Math.random().toString()}
            empty={<EmptyState title="No payments that day" />} columns={[
              { key: "ref", header: "Reference", render: (r) => r.providerRef ?? "Offline" }, { key: "studentName", header: "Student", render: (r) => r.studentName ?? "—" },
              { key: "method", header: "Method", render: (r) => humanize(r.method) }, { key: "paymentAmount", header: "Recorded", render: (r) => fmtMoney(r.paymentAmount) },
              { key: "gatewayAmount", header: "Gateway", render: (r) => r.method === "ONLINE" ? fmtMoney(r.gatewayAmount) : "n/a" },
              { key: "ledgerAmount", header: "Ledger", render: (r) => fmtMoney(r.ledgerAmount) },
              { key: "status", header: "Check", render: (r) => <Badge tone={r.status === "MATCHED" ? "success" : "danger"}>{humanize(r.status)}</Badge> },
              { key: "reconciled", header: "Reconciled", render: (r) => (r.reconciled ? "Yes" : "—") },
            ]} />
        </Card>
      )}
    </>
  );
}

// ================================================================== scholarships

export function ScholarshipsPage() {
  const { can, me } = useAuth();
  const qc = useQueryClient();
  const toast = useToast();
  const reviewer = can("scholarships.review");
  const student = !!me?.links?.studentId;
  const [tab, setTab] = useState<"schemes" | "applications">(reviewer ? "applications" : "schemes");
  const [applying, setApplying] = useState<Scheme | null>(null);
  const [schemeForm, setSchemeForm] = useState<Scheme | "new" | null>(null);
  const [recommending, setRecommending] = useState<Application | null>(null);
  const schemes = useQuery({ queryKey: ["schemes"], queryFn: () => get<Scheme[]>("/api/v1/scholarships/schemes") });
  const apps = useQuery({ queryKey: ["scholarship-apps"], queryFn: () => get<Application[]>("/api/v1/scholarships/applications") });
  const refresh = () => { qc.invalidateQueries({ queryKey: ["schemes"] }); qc.invalidateQueries({ queryKey: ["scholarship-apps"] }); };
  return (
    <>
      <PageHeader title="Scholarships" description={reviewer ? "Schemes and applications. Awards are approved by the principal and applied to the student's outstanding fees." : "Open schemes and your applications."}
        actions={reviewer && <Button variant="primary" onClick={() => setSchemeForm("new")}>New scheme</Button>} />
      <Tabs value={tab} onChange={setTab} tabs={[{ id: "schemes", label: "Schemes" }, { id: "applications", label: reviewer ? "Applications" : "My applications" }]} />
      {tab === "schemes" ? (
        <Card bodyless>
          <DataTable rows={schemes.data} loading={schemes.isLoading} error={schemes.error} rowKey={(r) => r.id} empty={<EmptyState title="No schemes" />}
            onRowClick={(r) => reviewer && setSchemeForm(r)} columns={[
              { key: "name", header: "Scheme", render: (r) => <><strong>{r.name}</strong>{r.description && <div className="muted small">{r.description}</div>}</> },
              { key: "award", header: "Award", render: (r) => r.awardType === "PERCENT" ? `${r.awardValue}% of tuition` : fmtMoney(r.awardValue) },
              { key: "dates", header: "Applications", render: (r) => `${fmtDate(r.opensOn)} – ${fmtDate(r.closesOn)}` },
              { key: "seats", header: "Seats", render: (r) => r.seats ? `${r.awarded}/${r.seats} awarded` : `${r.awarded} awarded` },
              { key: "status", header: "Status", render: (r) => <StatusBadge status={r.open ? "OPEN" : "CLOSED"} /> },
              { key: "x", header: "", render: (r) => student && (r.myApplicationStatus ? <StatusBadge status={r.myApplicationStatus} />
                : r.open && <Button size="sm" variant="primary" onClick={(e) => { e.stopPropagation(); setApplying(r); }}>Apply</Button>) },
            ]} />
        </Card>
      ) : (
        <Card bodyless>
          <DataTable rows={apps.data} loading={apps.isLoading} error={apps.error} rowKey={(r) => r.id} empty={<EmptyState title="No applications" />} columns={[
            { key: "createdAt", header: "Applied", render: (r) => fmtDate(r.createdAt) }, { key: "schemeName", header: "Scheme" },
            ...(reviewer ? [{ key: "student", header: "Student", render: (r: Application) => <Link to={`/fees/students/${r.studentId}`}>{r.studentName} ({r.rollNo})</Link> }] : []),
            { key: "statement", header: "Statement", render: (r) => <span className="clamp-2">{r.statement}</span> },
            { key: "amount", header: "Amount", render: (r) => r.awardedAmount !== null ? fmtMoney(r.awardedAmount) : r.recommendedAmount !== null ? `${fmtMoney(r.recommendedAmount)} recommended` : "—" },
            { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
            { key: "x", header: "", render: (r) => <div className="row">
              {r.approvalRequestId && <Link className="btn btn-sm" to={`/requests/${r.approvalRequestId}`}>Approval</Link>}
              {reviewer && r.status === "SUBMITTED" && <>
                <Button size="sm" variant="primary" onClick={() => setRecommending(r)}>Recommend</Button>
                <ConfirmButton size="sm" label="Reject" variant="danger" title="Reject application" requireReason onConfirm={async (reason) => { await post(`/api/v1/scholarships/applications/${r.id}/reject`, { reason }); refresh(); }} />
              </>}
              {!reviewer && r.status === "SUBMITTED" && <ConfirmButton size="sm" label="Withdraw" title="Withdraw application?" onConfirm={async () => { await post(`/api/v1/scholarships/applications/${r.id}/withdraw`); refresh(); }} />}
            </div> },
          ]} />
        </Card>
      )}
      <FormDialog title={`Apply: ${applying?.name ?? ""}`} open={!!applying} onClose={() => setApplying(null)} submitLabel="Apply"
        fields={[{ name: "statement", label: "Why should you receive this scholarship?", type: "textarea", required: true, span: 2 }]}
        onSubmit={async (v) => { await post("/api/v1/scholarships/applications", { schemeId: applying!.id, statement: v.statement }); toast("success", "Application submitted"); refresh(); }} />
      <FormDialog title={`Recommend award — ${recommending?.studentName ?? ""}`} open={!!recommending} onClose={() => setRecommending(null)} submitLabel="Send for approval"
        intro={recommending && <p>This scheme allows up to {fmtMoney(recommending.maxAward)} for this student. The principal approves the award.</p>}
        fields={[{ name: "amount", label: "Amount", type: "money", required: true, min: 0.01 }, { name: "note", label: "Note", type: "textarea", span: 2 }]}
        initial={{ amount: recommending?.maxAward }}
        onSubmit={async (v) => { await post(`/api/v1/scholarships/applications/${recommending!.id}/recommend`, { amount: Number(v.amount), note: v.note }); toast("success", "Sent for approval"); refresh(); }} />
      <FormDialog title={schemeForm === "new" ? "New scheme" : "Edit scheme"} open={schemeForm !== null} onClose={() => setSchemeForm(null)} wide editing={schemeForm !== "new"}
        fields={[
          { name: "name", label: "Name", required: true, span: 2 }, { name: "description", label: "Eligibility and description", type: "textarea", span: 2 },
          { name: "academicYearId", label: "Academic year", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/college/academic-years", label: "name" } },
          { name: "awardType", label: "Award type", type: "select", required: true, options: [{ value: "FIXED", label: "Fixed amount" }, { value: "PERCENT", label: "Percent of tuition" }] },
          { name: "awardValue", label: "Award value", type: "number", required: true, min: 0.01 }, { name: "seats", label: "Seats", type: "number", min: 1 },
          { name: "opensOn", label: "Opens", type: "date", required: true }, { name: "closesOn", label: "Closes", type: "date", required: true },
          { name: "status", label: "Status", type: "select", options: ["OPEN", "CLOSED"] },
        ]}
        initial={schemeForm && schemeForm !== "new" ? schemeForm : { awardType: "FIXED", status: "OPEN", opensOn: todayIso() }}
        onSubmit={async (v) => {
          const body = { ...v, awardValue: Number(v.awardValue), seats: v.seats ? Number(v.seats) : null };
          if (schemeForm === "new") await post("/api/v1/scholarships/schemes", body); else await put(`/api/v1/scholarships/schemes/${(schemeForm as Scheme).id}`, body);
          refresh();
        }} />
    </>
  );
}
