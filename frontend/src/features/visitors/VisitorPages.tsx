import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { get, post } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Badge, Button, ConfirmButton, Card, EmptyState, PageHeader, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDateTime } from "../../lib/format";

interface Visitor { id: string; passNo: string; name: string; phone: string | null; purpose: string; hostName: string | null; hostelVisit: boolean; expectedAt: string | null; status: string; badgeNo: string | null; checkedInAt: string | null; checkedOutAt: string | null }
interface GatePass { id: string; passNo: string; studentName: string; rollNo: string; reason: string; leaveAt: string; returnBy: string; status: string; decidedBy: string | null; decisionNote: string | null; exitedAt: string | null; returnedAt: string | null; late: boolean; canDecide: boolean }

export function VisitorsPage() {
  const { can } = useAuth();
  const qc = useQueryClient();
  const toast = useToast();
  const gateStaff = can("visitors.manage");
  const warden = can("hostel.manage");
  const [tab, setTab] = useState<"mine" | "gate" | "hostel">(gateStaff ? "gate" : warden ? "hostel" : "mine");
  const [registering, setRegistering] = useState(false);
  const q = useQuery({ queryKey: ["visitors", tab], queryFn: () => get<Visitor[]>("/api/v1/visitors", { scope: tab }), refetchInterval: tab === "gate" ? 30_000 : false });
  const refresh = () => qc.invalidateQueries({ queryKey: ["visitors"] });
  const tabs: { id: typeof tab; label: string }[] = [];
  if (gateStaff) tabs.push({ id: "gate", label: "Gate" });
  if (warden) tabs.push({ id: "hostel", label: "Hostel visits" });
  tabs.push({ id: "mine", label: "My visitors" });
  return (
    <>
      <PageHeader title="Visitors" description="Pre-register your visitors so the gate expects them. Visits to hostel residents need the warden's approval and are allowed in visiting hours."
        actions={<Button variant="primary" onClick={() => setRegistering(true)}>{gateStaff ? "Register visitor" : "Expect a visitor"}</Button>} />
      {tabs.length > 1 && <Tabs value={tab} onChange={setTab} tabs={tabs} />}
      <Card bodyless>
        <DataTable rows={q.data ?? []} loading={q.isLoading} error={q.error} rowKey={(v) => v.id} empty={<EmptyState title="No visitors" />} columns={[
          { key: "n", header: "Visitor", render: (v) => <>{v.name}{v.phone && <span className="muted small"> · {v.phone}</span>}<br /><span className="muted small">{v.passNo} · {v.purpose}</span></> },
          { key: "h", header: "Visiting", render: (v) => <>{v.hostName ?? "—"}{v.hostelVisit && <> <Badge tone="info">Hostel</Badge></>}</> },
          { key: "w", header: "When", render: (v) => v.checkedInAt ? `In ${fmtDateTime(v.checkedInAt)}${v.checkedOutAt ? ` · out ${fmtDateTime(v.checkedOutAt)}` : ""}` : v.expectedAt ? `Expected ${fmtDateTime(v.expectedAt)}` : "—" },
          { key: "s", header: "Status", render: (v) => <StatusBadge status={v.status} /> },
          { key: "x", header: "", render: (v) => <div className="row">
            {tab === "hostel" && v.status === "PENDING_APPROVAL" && <>
              <Button size="sm" variant="primary" onClick={async () => { await post(`/api/v1/visitors/${v.id}/hostel-decision`, { approve: true }); refresh(); }}>Approve</Button>
              <Button size="sm" onClick={async () => { await post(`/api/v1/visitors/${v.id}/hostel-decision`, { approve: false }); refresh(); }}>Deny</Button>
            </>}
            {tab === "gate" && v.status === "EXPECTED" && <Button size="sm" variant="primary" onClick={async () => { await post(`/api/v1/visitors/${v.id}/check-in`, {}); toast("success", "Checked in; host notified"); refresh(); }}>Check in</Button>}
            {tab === "gate" && v.status === "CHECKED_IN" && <Button size="sm" onClick={async () => { await post(`/api/v1/visitors/${v.id}/check-out`, {}); refresh(); }}>Check out</Button>}
            {["EXPECTED", "PENDING_APPROVAL"].includes(v.status) && tab !== "hostel" && <ConfirmButton size="sm" label="Cancel" title="Cancel this visit?" onConfirm={async () => { await post(`/api/v1/visitors/${v.id}/cancel`, {}); refresh(); }} />}
          </div> },
        ]} />
      </Card>
      <FormDialog title={gateStaff ? "Register visitor" : "Expect a visitor"} open={registering} onClose={() => setRegistering(false)} wide
        fields={[{ name: "name", label: "Name", required: true }, { name: "phone", label: "Phone" }, { name: "purpose", label: "Purpose", required: true, span: 2 },
          ...(gateStaff ? [{ name: "hostUserId", label: "Visiting (person)", type: "user" as const }] : []), { name: "expectedAt", label: "Expected at", type: "datetime" }]}
        initial={{}}
        onSubmit={async (v) => {
          const x = await post<Visitor>("/api/v1/visitors", { name: v.name, phone: v.phone || null, purpose: v.purpose, hostUserId: v.hostUserId || null, expectedAt: v.expectedAt ? new Date(v.expectedAt).toISOString() : null });
          toast("success", x.status === "PENDING_APPROVAL" ? "Sent to the warden for approval" : `Pass ${x.passNo} created`);
          refresh();
        }} />
    </>
  );
}

export function GatePassesPage() {
  const { can } = useAuth();
  const qc = useQueryClient();
  const toast = useToast();
  const gateStaff = can("visitors.manage");
  const approver = can("gatepass.approve");
  const [tab, setTab] = useState<"mine" | "approve" | "gate">(gateStaff ? "gate" : approver ? "approve" : "mine");
  const [requesting, setRequesting] = useState(false);
  const q = useQuery({ queryKey: ["gate-passes", tab], queryFn: () => get<GatePass[]>("/api/v1/gate-passes", { scope: tab }) });
  const refresh = () => qc.invalidateQueries({ queryKey: ["gate-passes"] });
  const act = async (id: string, path: string, body: unknown = {}) => { await post(`/api/v1/gate-passes/${id}/${path}`, body); refresh(); };
  const tabs: { id: typeof tab; label: string }[] = [];
  if (gateStaff) tabs.push({ id: "gate", label: "At the gate" });
  if (approver) tabs.push({ id: "approve", label: "To approve" });
  if (!gateStaff && !approver) tabs.push({ id: "mine", label: "My passes" });
  return (
    <>
      <PageHeader title="Gate passes" description="Students request permission to leave campus during the day; the HOD (or warden for hostel residents) approves."
        actions={tab === "mine" && <Button variant="primary" onClick={() => setRequesting(true)}>Request a pass</Button>} />
      {tabs.length > 1 && <Tabs value={tab} onChange={setTab} tabs={tabs} />}
      <Card bodyless>
        <DataTable rows={q.data ?? []} loading={q.isLoading} error={q.error} rowKey={(p) => p.id} empty={<EmptyState title="No gate passes" />} columns={[
          { key: "s", header: "Student", render: (p) => <>{p.studentName}<span className="muted small"> · {p.rollNo} · {p.passNo}</span><br /><span className="muted small">{p.reason}</span></> },
          { key: "w", header: "Out / back by", render: (p) => `${fmtDateTime(p.leaveAt)} → ${fmtDateTime(p.returnBy)}` },
          { key: "t", header: "Status", render: (p) => <><StatusBadge status={p.status} />{p.late && <> <Badge tone="danger">Late</Badge></>}{p.decisionNote && <span className="muted small"> {p.decisionNote}</span>}</> },
          { key: "x", header: "", render: (p) => <div className="row">
            {p.canDecide && <><Button size="sm" variant="primary" onClick={() => act(p.id, "decision", { approve: true })}>Approve</Button>
              <ConfirmButton size="sm" label="Reject" title="Reject this pass?" requireReason reasonLabel="Reason" onConfirm={(note) => act(p.id, "decision", { approve: false, note })} /></>}
            {tab === "gate" && p.status === "APPROVED" && <Button size="sm" variant="primary" onClick={async () => { await act(p.id, "exit"); toast("success", "Exit recorded"); }}>Exit</Button>}
            {tab === "gate" && p.status === "OUT" && <Button size="sm" onClick={() => act(p.id, "return")}>Returned</Button>}
          </div> },
        ]} />
      </Card>
      <FormDialog title="Request a gate pass" open={requesting} onClose={() => setRequesting(false)} submitLabel="Request"
        fields={[{ name: "reason", label: "Reason", type: "textarea", required: true, span: 2 }, { name: "leaveAt", label: "Leaving at", type: "datetime", required: true },
          { name: "returnBy", label: "Back by", type: "datetime", required: true }]}
        initial={{}}
        onSubmit={async (v) => { await post("/api/v1/gate-passes", { reason: v.reason, leaveAt: new Date(v.leaveAt).toISOString(), returnBy: new Date(v.returnBy).toISOString() }); toast("success", "Sent for approval"); refresh(); }} />
    </>
  );
}
