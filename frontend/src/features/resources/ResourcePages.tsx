import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link } from "react-router";
import { get, post, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Badge, Button, Card, ConfirmButton, EmptyState, PageHeader, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { addDays, fmtDateTime, fmtTime, humanize, todayIso } from "../../lib/format";

interface Resource { id: string; code: string; name: string; kind: string; roomId: string | null; roomName: string | null; departmentId: string | null; departmentName: string | null; capacity: number | null; requiresApproval: boolean; maxHours: number; description: string | null; active: boolean }
interface Booking { id: string; resourceId: string; resourceName: string; title: string; purpose: string | null; startsAt: string; endsAt: string; attendees: number | null; status: string; requestedByName: string; approvalRequestId: string | null; decisionNote: string | null; canCancel: boolean }

const KINDS = ["ROOM", "LAB", "AUDITORIUM", "SEMINAR_HALL", "EQUIPMENT", "SPORTS"];

export function ResourcesPage() {
  const { can } = useAuth();
  const manager = can("resources.manage");
  const qc = useQueryClient();
  const toast = useToast();
  const [tab, setTab] = useState<"book" | "mine" | "manage" | "resources">("book");
  const [booking, setBooking] = useState<Resource | null>(null);
  const [editing, setEditing] = useState<Resource | "new" | null>(null);
  const [selected, setSelected] = useState<string>("");
  const resources = useQuery({ queryKey: ["resources", manager], queryFn: () => get<Resource[]>("/api/v1/resources", { includeInactive: manager }) });
  const from = new Date(`${todayIso()}T00:00:00`).toISOString();
  const to = new Date(`${addDays(todayIso(), 14)}T00:00:00`).toISOString();
  const schedule = useQuery({ queryKey: ["resource-schedule", selected], queryFn: () => get<Booking[]>(`/api/v1/resources/${selected}/bookings`, { from, to }), enabled: !!selected });
  const mine = useQuery({ queryKey: ["bookings-mine"], queryFn: () => get<Booking[]>("/api/v1/resources/bookings/mine"), enabled: tab === "mine" });
  const managed = useQuery({ queryKey: ["bookings-managed"], queryFn: () => get<Booking[]>("/api/v1/resources/bookings"), enabled: tab === "manage" });
  const refresh = () => qc.invalidateQueries({ predicate: (q) => String(q.queryKey[0]).startsWith("bookings") || q.queryKey[0] === "resource-schedule" });
  const tabs: { id: typeof tab; label: string }[] = [{ id: "book", label: "Book" }, { id: "mine", label: "My bookings" }];
  if (manager) tabs.push({ id: "manage", label: "All bookings" }, { id: "resources", label: "Resources" });
  const bookingColumns = (showOwner: boolean) => [
    { key: "r", header: "Resource", render: (b: Booking) => <>{b.resourceName}<br /><span className="muted small">{b.title}{showOwner ? ` · ${b.requestedByName}` : ""}</span></> },
    { key: "w", header: "When", render: (b: Booking) => `${fmtDateTime(b.startsAt)} – ${fmtTime(b.endsAt)}` },
    { key: "s", header: "Status", render: (b: Booking) => <><StatusBadge status={b.status} />{b.decisionNote && <span className="muted small"> {b.decisionNote}</span>}</> },
    { key: "x", header: "", render: (b: Booking) => <div className="row">
      {b.approvalRequestId && b.status === "PENDING" && <Link className="btn btn-sm" to={`/requests/${b.approvalRequestId}`}>Approval</Link>}
      {b.canCancel && <ConfirmButton size="sm" label="Cancel" title="Cancel this booking?" onConfirm={async () => { await post(`/api/v1/resources/bookings/${b.id}/cancel`, {}); refresh(); }} />}
    </div> },
  ];
  return (
    <>
      <PageHeader title="Rooms & resources" description="Book halls, labs and equipment. Requests that need approval go to the resource manager; nobody can book a time that is already taken."
        actions={manager && <Button onClick={() => setEditing("new")}>Add resource</Button>} />
      <Tabs value={tab} onChange={setTab} tabs={tabs} />
      {tab === "book" && (
        <div className="grid-2-1">
          <Card bodyless>
            <DataTable rows={(resources.data ?? []).filter((r) => r.active)} loading={resources.isLoading} error={resources.error} rowKey={(r) => r.id} onRowClick={(r) => setSelected(r.id)}
              empty={<EmptyState title="No bookable resources yet" />} columns={[
                { key: "n", header: "Resource", render: (r) => <>{r.name}<span className="muted small"> · {humanize(r.kind)}{r.capacity ? ` · ${r.capacity} people` : ""}</span></> },
                { key: "a", header: "Approval", render: (r) => r.requiresApproval ? <Badge tone="warning">Needs approval</Badge> : <Badge tone="success">Instant</Badge> },
                { key: "b", header: "", render: (r) => can("resources.book") && <Button size="sm" variant="primary" onClick={(e) => { e.stopPropagation(); setBooking(r); }}>Book</Button> },
              ]} />
          </Card>
          <Card title={<h3>Next two weeks</h3>}>
            {!selected ? <p className="muted small">Choose a resource to see when it is taken.</p>
              : (schedule.data ?? []).length === 0 ? <p className="muted small">Free for the next two weeks.</p>
              : <ul className="plain-list small">{schedule.data!.map((b) => <li key={b.id}><strong>{fmtDateTime(b.startsAt)} – {fmtTime(b.endsAt)}</strong> · {b.title} <StatusBadge status={b.status} /></li>)}</ul>}
          </Card>
        </div>
      )}
      {tab === "mine" && <Card bodyless><DataTable rows={mine.data ?? []} loading={mine.isLoading} error={mine.error} rowKey={(b) => b.id} empty={<EmptyState title="No bookings" />} columns={bookingColumns(false)} /></Card>}
      {tab === "manage" && <Card bodyless><DataTable rows={managed.data ?? []} loading={managed.isLoading} error={managed.error} rowKey={(b) => b.id} empty={<EmptyState title="No bookings" />} columns={bookingColumns(true)} /></Card>}
      {tab === "resources" && (
        <Card bodyless>
          <DataTable rows={resources.data ?? []} loading={resources.isLoading} rowKey={(r) => r.id} onRowClick={setEditing} columns={[
            { key: "c", header: "Code", render: (r) => r.code },
            { key: "n", header: "Name", render: (r) => <>{r.name}{r.roomName && <span className="muted small"> · room {r.roomName}</span>}</> },
            { key: "k", header: "Kind", render: (r) => humanize(r.kind) },
            { key: "s", header: "Status", render: (r) => r.active ? <Badge tone="success">Active</Badge> : <Badge>Inactive</Badge> },
          ]} />
        </Card>
      )}
      <FormDialog title={`Book ${booking?.name ?? ""}`} open={booking !== null} onClose={() => setBooking(null)} submitLabel={booking?.requiresApproval ? "Request booking" : "Book"}
        intro={booking && <p className="muted small">Up to {booking.maxHours} hours.{booking.requiresApproval ? " The resource manager approves the request." : ""}</p>}
        fields={[
          { name: "title", label: "What for", required: true, span: 2 },
          { name: "startsAt", label: "From", type: "datetime", required: true },
          { name: "endsAt", label: "To", type: "datetime", required: true },
          { name: "attendees", label: "People", type: "number", min: 1 },
          { name: "purpose", label: "Details", type: "textarea", span: 2 },
        ]}
        initial={{}}
        onSubmit={async (v) => {
          const b = await post<Booking>("/api/v1/resources/bookings", { resourceId: booking!.id, title: v.title, purpose: v.purpose || null,
            startsAt: new Date(v.startsAt).toISOString(), endsAt: new Date(v.endsAt).toISOString(), attendees: v.attendees ? Number(v.attendees) : null });
          toast("success", b.status === "PENDING" ? "Requested — waiting for approval" : "Booked");
          setSelected(booking!.id);
          refresh();
        }} />
      <FormDialog title={editing === "new" ? "Add resource" : "Edit resource"} open={editing !== null} onClose={() => setEditing(null)} wide editing={editing !== "new"}
        fields={[
          { name: "code", label: "Code", required: true }, { name: "name", label: "Name", required: true },
          { name: "kind", label: "Kind", type: "select", required: true, options: KINDS },
          { name: "roomId", label: "Timetable room (if any)", type: "select", optionsFrom: { endpoint: "/api/v1/college/rooms", label: (r: { code: string; name: string }) => `${r.code} ${r.name}` } },
          { name: "capacity", label: "Capacity", type: "number", min: 1 }, { name: "maxHours", label: "Longest booking (hours)", type: "number", min: 1, max: 72 },
          { name: "departmentId", label: "Department", type: "select", optionsFrom: { endpoint: "/api/v1/departments", label: "name" } },
          { name: "requiresApproval", label: "Bookings need approval", type: "checkbox" }, { name: "active", label: "Active", type: "checkbox" },
          { name: "description", label: "Description", type: "textarea", span: 2 },
        ]}
        initial={editing && editing !== "new" ? editing : { kind: "SEMINAR_HALL", requiresApproval: true, active: true, maxHours: 8 }}
        onSubmit={async (v) => {
          const body = { ...v, roomId: v.roomId || null, departmentId: v.departmentId || null, capacity: v.capacity ? Number(v.capacity) : null,
            maxHours: v.maxHours ? Number(v.maxHours) : 8, requiresApproval: !!v.requiresApproval, active: !!v.active };
          if (editing === "new") await post("/api/v1/resources", body); else await put(`/api/v1/resources/${(editing as Resource).id}`, body);
          qc.invalidateQueries({ queryKey: ["resources"] });
        }} />
    </>
  );
}
