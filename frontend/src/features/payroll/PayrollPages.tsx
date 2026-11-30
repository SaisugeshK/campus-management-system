import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link } from "react-router";
import { get, post } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Button, Card, Dialog, EmptyState, PageHeader, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtMoney, fmtNumber } from "../../lib/format";

interface Payslip { id: string; runId: string; period: string; runStatus: string; staffId: string; staffName: string; employeeNo: string; department: string; daysInMonth: number; lopDays: number; basic: number; hra: number; da: number; otherAllowances: number; gross: number; lopDeduction: number; pf: number; professionalTax: number; tds: number; net: number }
interface Run { id: string; period: string; status: string; totalGross: number; totalNet: number; staffCount: number; approvalRequestId: string | null; preparedByName: string; paidOn: string | null; paymentReference: string | null; missingStructures: string[]; payslips: Payslip[] }
interface Structure { id: string; staffId: string; staffName: string; employeeNo: string; effectiveFrom: string; basic: number; hra: number; da: number; otherAllowances: number; pfPercent: number; professionalTax: number; tdsPercent: number }

function PayslipView({ p }: { p: Payslip }) {
  return (
    <div className="stack">
      <p className="small">{p.staffName} · {p.employeeNo} · {p.department} · {p.period}{p.lopDays > 0 && ` · ${fmtNumber(p.lopDays, 1)} day(s) loss of pay`}</p>
      <table className="table"><tbody>
        <tr><td>Basic</td><td className="num">{fmtMoney(p.basic)}</td><td>Provident fund</td><td className="num">{fmtMoney(p.pf)}</td></tr>
        <tr><td>HRA</td><td className="num">{fmtMoney(p.hra)}</td><td>Professional tax</td><td className="num">{fmtMoney(p.professionalTax)}</td></tr>
        <tr><td>DA</td><td className="num">{fmtMoney(p.da)}</td><td>TDS</td><td className="num">{fmtMoney(p.tds)}</td></tr>
        <tr><td>Other allowances</td><td className="num">{fmtMoney(p.otherAllowances)}</td><td>Loss of pay</td><td className="num">{fmtMoney(p.lopDeduction)}</td></tr>
        <tr><th>Gross</th><th className="num">{fmtMoney(p.gross)}</th><th>Net pay</th><th className="num">{fmtMoney(p.net)}</th></tr>
      </tbody></table>
    </div>
  );
}

export function PayslipsPage() {
  const [open, setOpen] = useState<Payslip | null>(null);
  const q = useQuery({ queryKey: ["payslips-mine"], queryFn: () => get<Payslip[]>("/api/v1/payroll/payslips/mine") });
  return (
    <>
      <PageHeader title="My payslips" description="Payslips appear once the month's payroll is approved." />
      <Card bodyless>
        <DataTable rows={q.data ?? []} loading={q.isLoading} error={q.error} rowKey={(p) => p.id} onRowClick={setOpen} empty={<EmptyState title="No payslips yet" />} columns={[
          { key: "p", header: "Month", render: (p) => p.period }, { key: "g", header: "Gross", render: (p) => fmtMoney(p.gross) },
          { key: "n", header: "Net", render: (p) => <strong>{fmtMoney(p.net)}</strong> }, { key: "s", header: "", render: (p) => <StatusBadge status={p.runStatus} /> },
        ]} />
      </Card>
      <Dialog title={`Payslip ${open?.period ?? ""}`} open={open !== null} onClose={() => setOpen(null)} wide footer={<Button onClick={() => window.print()}>Print</Button>}>
        {open && <PayslipView p={open} />}
      </Dialog>
    </>
  );
}

export function PayrollPage() {
  const { can } = useAuth();
  const manager = can("payroll.manage");
  const qc = useQueryClient();
  const toast = useToast();
  const [tab, setTab] = useState<"runs" | "structures">("runs");
  const [preparing, setPreparing] = useState(false);
  const [structure, setStructure] = useState(false);
  const [runId, setRunId] = useState<string | null>(null);
  const [paying, setPaying] = useState(false);
  const [slip, setSlip] = useState<Payslip | null>(null);
  const runs = useQuery({ queryKey: ["payroll-runs"], queryFn: () => get<Run[]>("/api/v1/payroll/runs") });
  const run = useQuery({ queryKey: ["payroll-run", runId], queryFn: () => get<Run>(`/api/v1/payroll/runs/${runId}`), enabled: !!runId });
  const structures = useQuery({ queryKey: ["payroll-structures"], queryFn: () => get<Structure[]>("/api/v1/payroll/structures"), enabled: manager && tab === "structures" });
  const refresh = () => qc.invalidateQueries({ predicate: (x) => String(x.queryKey[0]).startsWith("payroll") });
  const r = run.data;
  return (
    <>
      <PageHeader title="Payroll" description="Prepare the monthly run, send it for the principal's approval, then record payment. Deduction rates must be checked for your jurisdiction."
        actions={manager && <><Button onClick={() => setStructure(true)}>Set salary</Button><Button variant="primary" onClick={() => setPreparing(true)}>Prepare a month</Button></>} />
      {manager && <Tabs value={tab} onChange={setTab} tabs={[{ id: "runs", label: "Pay runs" }, { id: "structures", label: "Salary structures" }]} />}
      {tab === "runs" && (
        <Card bodyless>
          <DataTable rows={runs.data ?? []} loading={runs.isLoading} error={runs.error} rowKey={(x) => x.id} onRowClick={(x) => setRunId(x.id)} empty={<EmptyState title="No pay runs yet" />} columns={[
            { key: "p", header: "Month", render: (x) => x.period }, { key: "s", header: "Status", render: (x) => <StatusBadge status={x.status} /> },
            { key: "c", header: "Staff", render: (x) => x.staffCount }, { key: "g", header: "Gross", render: (x) => fmtMoney(x.totalGross) }, { key: "n", header: "Net", render: (x) => fmtMoney(x.totalNet) },
          ]} />
        </Card>
      )}
      {tab === "structures" && (
        <Card bodyless>
          <DataTable rows={structures.data ?? []} loading={structures.isLoading} rowKey={(x) => x.id} empty={<EmptyState title="No salary structures" />} columns={[
            { key: "n", header: "Staff", render: (x) => <>{x.staffName}<span className="muted small"> · {x.employeeNo}</span></> },
            { key: "e", header: "From", render: (x) => fmtDate(x.effectiveFrom) },
            { key: "g", header: "Monthly gross", render: (x) => fmtMoney(x.basic + x.hra + x.da + x.otherAllowances) },
            { key: "d", header: "Deductions", render: (x) => `PF ${x.pfPercent}% · PT ${fmtMoney(x.professionalTax)} · TDS ${x.tdsPercent}%` },
          ]} />
        </Card>
      )}
      <Dialog title={r ? `Payroll ${r.period}` : ""} open={runId !== null} onClose={() => setRunId(null)} wide
        footer={r && manager && <>
          {r.status === "DRAFT" && <><Button onClick={async () => { await post("/api/v1/payroll/runs", { period: r.period }); refresh(); }}>Recalculate</Button>
            <Button variant="primary" onClick={async () => { await post(`/api/v1/payroll/runs/${r.id}/submit`, {}); toast("success", "Sent for approval"); refresh(); }}>Send for approval</Button></>}
          {r.status === "APPROVED" && <Button variant="primary" onClick={() => setPaying(true)}>Record payment</Button>}
        </>}>
        {r && (
          <div className="stack">
            <p className="small"><StatusBadge status={r.status} /> · {r.staffCount} staff · gross {fmtMoney(r.totalGross)} · net {fmtMoney(r.totalNet)} · prepared by {r.preparedByName}
              {r.approvalRequestId && <> · <Link to={`/requests/${r.approvalRequestId}`}>approval</Link></>}{r.paidOn && ` · paid ${fmtDate(r.paidOn)} (${r.paymentReference})`}</p>
            {r.missingStructures.length > 0 && <p className="alert alert-warning">No salary structure for: {r.missingStructures.join(", ")}</p>}
            <DataTable rows={r.payslips} rowKey={(p) => p.id} onRowClick={setSlip} columns={[
              { key: "n", header: "Staff", render: (p) => p.staffName }, { key: "l", header: "LOP days", render: (p) => fmtNumber(p.lopDays, 1) },
              { key: "g", header: "Gross", render: (p) => fmtMoney(p.gross) }, { key: "t", header: "Net", render: (p) => fmtMoney(p.net) },
            ]} />
          </div>
        )}
      </Dialog>
      <Dialog title={`Payslip ${slip?.staffName ?? ""}`} open={slip !== null} onClose={() => setSlip(null)} wide>{slip && <PayslipView p={slip} />}</Dialog>
      <FormDialog title="Prepare a month" open={preparing} onClose={() => setPreparing(false)} submitLabel="Prepare"
        fields={[{ name: "period", label: "Month (YYYY-MM)", required: true, placeholder: "2026-11" }]} initial={{ period: new Date().toISOString().slice(0, 7) }}
        onSubmit={async (v) => { const x = await post<Run>("/api/v1/payroll/runs", v); refresh(); setRunId(x.id); }} />
      <FormDialog title="Set salary structure" open={structure} onClose={() => setStructure(false)} wide
        intro={<p className="muted small">A new structure applies from its effective date; earlier months keep their own. Check PF, professional tax and TDS rates for your state and the employee's tax position.</p>}
        fields={[
          { name: "staffId", label: "Staff", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/staff", query: { status: "ACTIVE", size: 200 }, label: (s: { fullName: string; employeeNo: string }) => `${s.fullName} · ${s.employeeNo}` } },
          { name: "effectiveFrom", label: "Effective from", type: "date", required: true },
          { name: "basic", label: "Basic", type: "money", required: true }, { name: "hra", label: "HRA", type: "money" }, { name: "da", label: "DA", type: "money" },
          { name: "otherAllowances", label: "Other allowances", type: "money" }, { name: "pfPercent", label: "PF %", type: "number", min: 0, max: 100 },
          { name: "professionalTax", label: "Professional tax (monthly)", type: "money" }, { name: "tdsPercent", label: "TDS %", type: "number", min: 0, max: 100 },
        ]}
        initial={{ pfPercent: 12, professionalTax: 200, tdsPercent: 0 }}
        onSubmit={async (v) => {
          const n = (x: unknown) => (x === "" || x == null ? null : Number(x));
          await post("/api/v1/payroll/structures", { staffId: v.staffId, effectiveFrom: v.effectiveFrom, basic: Number(v.basic), hra: n(v.hra), da: n(v.da),
            otherAllowances: n(v.otherAllowances), pfPercent: n(v.pfPercent), professionalTax: n(v.professionalTax), tdsPercent: n(v.tdsPercent) });
          toast("success", "Saved");
          refresh();
        }} />
      <FormDialog title="Record payment" open={paying} onClose={() => setPaying(false)}
        fields={[{ name: "paidOn", label: "Paid on", type: "date", required: true }, { name: "reference", label: "Bank reference", required: true }]} initial={{}}
        onSubmit={async (v) => { await post(`/api/v1/payroll/runs/${runId}/paid`, v); refresh(); }} />
    </>
  );
}
