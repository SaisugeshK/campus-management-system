import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { get, post, put } from "../../api/client";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Badge, Button, Card, ConfirmButton, Details, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtDateTime, fmtMoney } from "../../lib/format";

interface Room { id: string; roomNo: string; floor: number | null; capacity: number; occupied: number; status: string; residents: string[] }
interface Block { id: string; name: string; gender: string; wardenUserId: string | null; wardenName: string | null; feeAmount: number | null; active: boolean; beds: number; occupied: number; rooms: Room[] }
interface Allocation { id: string; studentId: string; studentName: string; rollNo: string; roomId: string; roomNo: string; blockName: string; fromDate: string; toDate: string | null; status: string }
interface Maintenance { id: string; roomNo: string; blockName: string; reportedBy: string; description: string; status: string; resolution: string | null; createdAt: string; resolvedAt: string | null }
interface MyHostel { allocation: Allocation | null; roommates: string[]; wardenName: string | null; requests: Maintenance[] }

export function HostelAdminPage() {
  const qc = useQueryClient();
  const toast = useToast();
  const [tab, setTab] = useState<"rooms" | "residents" | "maintenance">("rooms");
  const [block, setBlock] = useState<Block | "new" | null>(null);
  const [roomFor, setRoomFor] = useState<Block | null>(null);
  const [allocate, setAllocate] = useState<{ block: Block; room: Room } | null>(null);
  const [resolving, setResolving] = useState<Maintenance | null>(null);
  const blocks = useQuery({ queryKey: ["hostel-blocks"], queryFn: () => get<Block[]>("/api/v1/hostel/blocks") });
  const allocations = useQuery({ queryKey: ["hostel-allocations"], queryFn: () => get<Allocation[]>("/api/v1/hostel/allocations"), enabled: tab === "residents" });
  const maint = useQuery({ queryKey: ["hostel-maintenance"], queryFn: () => get<Maintenance[]>("/api/v1/hostel/maintenance", { openOnly: true }), enabled: tab === "maintenance" });
  const refresh = () => qc.invalidateQueries({ predicate: (x) => String(x.queryKey[0]).startsWith("hostel") });
  return (
    <>
      <PageHeader title="Hostel" description="Blocks, rooms and residents. Hostel fees are charged through fees when a room is allocated."
        actions={<Button variant="primary" onClick={() => setBlock("new")}>Add block</Button>} />
      <Tabs value={tab} onChange={setTab} tabs={[{ id: "rooms", label: "Rooms" }, { id: "residents", label: "Residents" }, { id: "maintenance", label: "Maintenance" }]} />
      {tab === "rooms" && (blocks.isLoading ? <Spinner /> : blocks.error ? <ErrorBox error={blocks.error} /> : blocks.data!.length === 0 ? <EmptyState title="No hostel blocks yet" /> : (
        <div className="stack">
          {blocks.data!.map((b) => (
            <Card key={b.id} title={<h3>{b.name} <span className="muted small">· {b.gender.toLowerCase()} · {b.occupied}/{b.beds} beds{b.feeAmount ? ` · ${fmtMoney(b.feeAmount)} / semester` : ""}{b.wardenName ? ` · warden ${b.wardenName}` : ""}</span></h3>}
              actions={<><Button size="sm" onClick={() => setRoomFor(b)}>Add room</Button><Button size="sm" onClick={() => setBlock(b)}>Edit</Button></>} bodyless>
              <DataTable rows={b.rooms} rowKey={(r) => r.id} empty={<div className="card-body muted">No rooms.</div>} columns={[
                { key: "r", header: "Room", render: (r) => <>{r.roomNo}{r.floor !== null && <span className="muted small"> · floor {r.floor}</span>}</> },
                { key: "o", header: "Beds", render: (r) => <Badge tone={r.occupied >= r.capacity ? "danger" : "success"}>{r.occupied}/{r.capacity}</Badge> },
                { key: "p", header: "Residents", render: (r) => r.residents.join(", ") || <span className="muted">—</span> },
                { key: "s", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
                { key: "x", header: "", render: (r) => r.status === "ACTIVE" && r.occupied < r.capacity && <Button size="sm" variant="primary" onClick={() => setAllocate({ block: b, room: r })}>Allocate</Button> },
              ]} />
            </Card>
          ))}
        </div>
      ))}
      {tab === "residents" && (
        <Card bodyless>
          <DataTable rows={allocations.data ?? []} loading={allocations.isLoading} error={allocations.error} rowKey={(a) => a.id} empty={<EmptyState title="No residents" />} columns={[
            { key: "s", header: "Student", render: (a) => <>{a.studentName}<span className="muted small"> · {a.rollNo}</span></> },
            { key: "r", header: "Room", render: (a) => `${a.blockName} ${a.roomNo}` },
            { key: "f", header: "Since", render: (a) => fmtDate(a.fromDate) },
            { key: "x", header: "", render: (a) => <ConfirmButton size="sm" label="Check out" title={`Check out ${a.studentName}?`} message="An unpaid hostel fee is cancelled; a paid one stays for a refund decision."
              onConfirm={async () => { await post(`/api/v1/hostel/allocations/${a.id}/check-out`, {}); refresh(); }} /> },
          ]} />
        </Card>
      )}
      {tab === "maintenance" && (
        <Card bodyless>
          <DataTable rows={maint.data ?? []} loading={maint.isLoading} error={maint.error} rowKey={(m) => m.id} empty={<EmptyState title="No open requests" />} columns={[
            { key: "r", header: "Room", render: (m) => `${m.blockName} ${m.roomNo}` },
            { key: "d", header: "Problem", render: (m) => <>{m.description}<br /><span className="muted small">{m.reportedBy} · {fmtDateTime(m.createdAt)}</span></> },
            { key: "s", header: "Status", render: (m) => <StatusBadge status={m.status} /> },
            { key: "x", header: "", render: (m) => <div className="row">
              {m.status === "OPEN" && <Button size="sm" onClick={async () => { await put(`/api/v1/hostel/maintenance/${m.id}`, { status: "IN_PROGRESS" }); refresh(); }}>Start</Button>}
              <Button size="sm" variant="primary" onClick={() => setResolving(m)}>Resolve</Button>
            </div> },
          ]} />
        </Card>
      )}
      <FormDialog title={block === "new" ? "Add block" : "Edit block"} open={block !== null} onClose={() => setBlock(null)} editing={block !== "new"}
        fields={[{ name: "name", label: "Name", required: true }, { name: "gender", label: "For", type: "select", required: true, options: ["MALE", "FEMALE", "MIXED"] },
          { name: "wardenUserId", label: "Warden", type: "user", role: "HOSTEL_WARDEN" }, { name: "feeAmount", label: "Fee per semester", type: "money" },
          { name: "active", label: "Open", type: "checkbox" }]}
        initial={block && block !== "new" ? block : { gender: "MIXED", active: true }}
        onSubmit={async (v) => {
          const body = { ...v, wardenUserId: v.wardenUserId || null, feeAmount: v.feeAmount ? Number(v.feeAmount) : null, active: !!v.active };
          if (block === "new") await post("/api/v1/hostel/blocks", body); else await put(`/api/v1/hostel/blocks/${(block as Block).id}`, body);
          refresh();
        }} />
      <FormDialog title={`Add room to ${roomFor?.name ?? ""}`} open={roomFor !== null} onClose={() => setRoomFor(null)}
        fields={[{ name: "roomNo", label: "Room number", required: true }, { name: "floor", label: "Floor", type: "number" },
          { name: "capacity", label: "Beds", type: "number", required: true, min: 1 }, { name: "status", label: "Status", type: "select", required: true, options: ["ACTIVE", "MAINTENANCE", "CLOSED"] }]}
        initial={{ capacity: 2, status: "ACTIVE" }}
        onSubmit={async (v) => { await post(`/api/v1/hostel/blocks/${roomFor!.id}/rooms`, { ...v, floor: v.floor === "" ? null : Number(v.floor), capacity: Number(v.capacity) }); refresh(); }} />
      <FormDialog title={`Allocate ${allocate ? `${allocate.block.name} ${allocate.room.roomNo}` : ""}`} open={allocate !== null} onClose={() => setAllocate(null)} submitLabel="Allocate"
        fields={[{ name: "studentId", label: "Student", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/students", query: { status: "ACTIVE", size: 200 }, label: (r: { rollNo: string; fullName: string }) => `${r.rollNo} · ${r.fullName}` } },
          { name: "fromDate", label: "From", type: "date" }, { name: "chargeFee", label: "Charge the hostel fee", type: "checkbox" }]}
        initial={{ chargeFee: true }}
        onSubmit={async (v) => { await post("/api/v1/hostel/allocations", { roomId: allocate!.room.id, studentId: v.studentId, fromDate: v.fromDate || null, chargeFee: !!v.chargeFee }); toast("success", "Allocated"); refresh(); }} />
      <FormDialog title="Resolve request" open={resolving !== null} onClose={() => setResolving(null)} submitLabel="Resolve"
        fields={[{ name: "resolution", label: "What was done", type: "textarea", required: true, span: 2 }]} initial={{}}
        onSubmit={async (v) => { await put(`/api/v1/hostel/maintenance/${resolving!.id}`, { status: "RESOLVED", resolution: v.resolution }); refresh(); }} />
    </>
  );
}

export function MyHostelPage() {
  const qc = useQueryClient();
  const toast = useToast();
  const [reporting, setReporting] = useState(false);
  const q = useQuery({ queryKey: ["hostel-me"], queryFn: () => get<MyHostel>("/api/v1/hostel/me") });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const d = q.data!;
  if (!d.allocation) return <><PageHeader title="My hostel" /><EmptyState title="You do not have a hostel room" /></>;
  return (
    <>
      <PageHeader title="My hostel" description={`${d.allocation.blockName}, room ${d.allocation.roomNo}`} actions={<Button onClick={() => setReporting(true)}>Report a problem</Button>} />
      <div className="grid-2">
        <Card title={<h3>Room</h3>}><Details items={[["Room", `${d.allocation.blockName} ${d.allocation.roomNo}`], ["Since", fmtDate(d.allocation.fromDate)],
          ["Roommates", d.roommates.join(", ") || "None"], ["Warden", d.wardenName ?? "—"]]} /></Card>
        <Card title={<h3>My requests</h3>}>
          {d.requests.length === 0 ? <p className="muted small">None.</p> : <ul className="plain-list small">{d.requests.map((r) => <li key={r.id}>{r.description} — <StatusBadge status={r.status} />{r.resolution && <span className="muted"> {r.resolution}</span>}</li>)}</ul>}
        </Card>
      </div>
      <FormDialog title="Report a problem" open={reporting} onClose={() => setReporting(false)} submitLabel="Report"
        fields={[{ name: "description", label: "What is wrong?", type: "textarea", required: true, span: 2 }]} initial={{}}
        onSubmit={async (v) => { await post("/api/v1/hostel/maintenance", v); toast("success", "Reported to the warden"); qc.invalidateQueries({ queryKey: ["hostel-me"] }); }} />
    </>
  );
}
