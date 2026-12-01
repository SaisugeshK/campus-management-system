import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Bus, MapPin } from "lucide-react";
import { get, post, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Badge, Button, Card, ConfirmButton, Details, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtDateTime, fmtMoney } from "../../lib/format";

interface Vehicle { id: string; regNo: string; kind: string; makeModel: string | null; capacity: number; status: string; insuranceExpiry: string | null; fitnessExpiry: string | null; permitExpiry: string | null; pollutionExpiry: string | null; warnings: string[]; lastService: string | null; nextServiceDue: string | null }
interface Driver { id: string; userId: string; name: string; licenceNo: string; licenceExpiry: string; phone: string | null; active: boolean; warnings: string[] }
interface Stop { id: string; seq: number; name: string; pickupTime: string | null; dropTime: string | null; latitude: number | null; longitude: number | null; riders: number }
interface Route { id: string; code: string; name: string; vehicleId: string | null; vehicleRegNo: string | null; seats: number; driverId: string | null; driverName: string | null; driverPhone: string | null; feeAmount: number | null; active: boolean; allocated: number; stops: Stop[] }
interface Allocation { id: string; routeCode: string; routeName: string; stopName: string; pickupTime: string | null; name: string; rollNo: string | null; fromDate: string; status: string }
interface Position { latitude: number; longitude: number; simulated: boolean; recordedAt: string }
interface Trip { id: string | null; routeId: string; routeCode: string; routeName: string; tripDate: string; direction: string; status: string; startedAt: string | null; completedAt: string | null; lastPosition: Position | null }
interface MyTransport { allocation: Allocation | null; route: Route | null; todayPickup: Trip | null; todayDrop: Trip | null }

function TripLine({ label, trip }: { label: string; trip: Trip | null }) {
  return (
    <p>{label}: {trip ? <><StatusBadge status={trip.status} />{trip.lastPosition && <span className="muted small"> · <MapPin size={12} aria-hidden="true" /> {trip.lastPosition.latitude.toFixed(4)}, {trip.lastPosition.longitude.toFixed(4)} at {fmtDateTime(trip.lastPosition.recordedAt)}
      {trip.lastPosition.simulated && <> <Badge tone="warning">Simulated position (demo)</Badge></>}</span>}</> : <span className="muted">not started</span>}</p>
  );
}

export function MyTransportPage() {
  const q = useQuery({ queryKey: ["my-transport"], queryFn: () => get<MyTransport>("/api/v1/transport/me"), refetchInterval: 30_000 });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const d = q.data!;
  if (!d.allocation) return <><PageHeader title="My transport" /><EmptyState title="You are not allocated to a college bus" /></>;
  return (
    <>
      <PageHeader title="My transport" description={<>Route {d.route!.code} — {d.route!.name}</>} />
      <div className="grid-2">
        <Card title={<h3><Bus size={16} aria-hidden="true" /> Your stop</h3>}>
          <Details items={[["Stop", d.allocation.stopName], ["Pickup", d.allocation.pickupTime ?? "—"], ["Vehicle", d.route!.vehicleRegNo ?? "—"],
            ["Driver", d.route!.driverName ? `${d.route!.driverName}${d.route!.driverPhone ? ` · ${d.route!.driverPhone}` : ""}` : "—"], ["Since", fmtDate(d.allocation.fromDate)]]} />
        </Card>
        <Card title={<h3>Today</h3>}>
          <TripLine label="Morning pickup" trip={d.todayPickup} />
          <TripLine label="Evening drop" trip={d.todayDrop} />
          <ol className="small">{d.route!.stops.map((s) => <li key={s.id}>{s.name}{s.pickupTime && <span className="muted"> · {s.pickupTime}</span>}</li>)}</ol>
        </Card>
      </div>
    </>
  );
}

export function DriverPage() {
  const qc = useQueryClient();
  const toast = useToast();
  const q = useQuery({ queryKey: ["driver-today"], queryFn: () => get<Trip[]>("/api/v1/transport/driver/today") });
  const refresh = () => qc.invalidateQueries({ queryKey: ["driver-today"] });
  const simulate = async (t: Trip) => {
    const base = t.lastPosition ?? { latitude: 12.9716, longitude: 77.5946 };
    await post(`/api/v1/transport/trips/${t.id}/positions/simulated`, { latitude: +(base.latitude + 0.002).toFixed(6), longitude: +(base.longitude + 0.002).toFixed(6) });
    refresh();
  };
  return (
    <>
      <PageHeader title="My trips today" description="Start each trip when you leave and complete it at the end. In the demo, positions are simulated and shown as such." />
      <Card bodyless>
        <DataTable rows={q.data ?? []} loading={q.isLoading} error={q.error} rowKey={(t) => `${t.routeId}-${t.direction}`} empty={<EmptyState title="You have no routes assigned" />} columns={[
          { key: "r", header: "Route", render: (t) => `${t.routeCode} — ${t.routeName}` },
          { key: "d", header: "Trip", render: (t) => t.direction === "PICKUP" ? "Morning pickup" : "Evening drop" },
          { key: "s", header: "Status", render: (t) => t.status === "NOT_STARTED" ? <span className="muted">Not started</span> : <StatusBadge status={t.status} /> },
          { key: "x", header: "", render: (t) => <div className="row">
            {t.status === "NOT_STARTED" && <Button size="sm" variant="primary" onClick={async () => { await post(`/api/v1/transport/routes/${t.routeId}/trips?direction=${t.direction}`, {}); toast("success", "Trip started"); refresh(); }}>Start</Button>}
            {t.status === "STARTED" && <>
              <Button size="sm" onClick={() => simulate(t)}>Send simulated position</Button>
              <Button size="sm" variant="primary" onClick={async () => { await post(`/api/v1/transport/trips/${t.id}/complete`, {}); refresh(); }}>Complete</Button>
            </>}
          </div> },
        ]} />
      </Card>
    </>
  );
}

export function TransportAdminPage() {
  const qc = useQueryClient();
  const toast = useToast();
  const { can } = useAuth();
  const [tab, setTab] = useState<"routes" | "allocations" | "vehicles" | "drivers">("routes");
  const [vehicle, setVehicle] = useState<Vehicle | "new" | null>(null);
  const [route, setRoute] = useState<Route | "new" | null>(null);
  const [allocating, setAllocating] = useState<Route | null>(null);
  const [driver, setDriver] = useState(false);
  const [service, setService] = useState<Vehicle | null>(null);
  const routes = useQuery({ queryKey: ["transport-routes"], queryFn: () => get<Route[]>("/api/v1/transport/routes") });
  const vehicles = useQuery({ queryKey: ["transport-vehicles"], queryFn: () => get<Vehicle[]>("/api/v1/transport/vehicles"), enabled: can("transport.manage") });
  const drivers = useQuery({ queryKey: ["transport-drivers"], queryFn: () => get<Driver[]>("/api/v1/transport/drivers"), enabled: can("transport.manage") });
  const allocs = useQuery({ queryKey: ["transport-allocations"], queryFn: () => get<Allocation[]>("/api/v1/transport/allocations"), enabled: tab === "allocations" });
  const refresh = () => qc.invalidateQueries({ predicate: (x) => String(x.queryKey[0]).startsWith("transport") });
  const warnings = [...(vehicles.data ?? []).flatMap((v) => v.warnings.filter((w) => !w.includes("no expiry")).map((w) => `${v.regNo}: ${w}`)), ...(drivers.data ?? []).flatMap((d) => d.warnings.map((w) => `${d.name}: ${w}`))];
  return (
    <>
      <PageHeader title="Transport" description="Routes, vehicles, drivers and seat allocations. Route fees are charged to students through fees."
        actions={<>
          <Button onClick={() => setVehicle("new")}>Add vehicle</Button>
          <Button onClick={() => setDriver(true)}>Add driver</Button>
          <Button variant="primary" onClick={() => setRoute("new")}>New route</Button>
        </>} />
      {warnings.length > 0 && <div className="alert alert-warning"><strong>Document renewals due.</strong> These are reminders to renew paperwork; they do not certify that a vehicle is roadworthy.<ul className="small">{warnings.map((w) => <li key={w}>{w}</li>)}</ul></div>}
      <Tabs value={tab} onChange={setTab} tabs={[{ id: "routes", label: "Routes" }, { id: "allocations", label: "Allocations" }, { id: "vehicles", label: "Vehicles" }, { id: "drivers", label: "Drivers" }]} />
      {tab === "routes" && (
        <Card bodyless>
          <DataTable rows={routes.data ?? []} loading={routes.isLoading} error={routes.error} rowKey={(r) => r.id} onRowClick={setRoute} empty={<EmptyState title="No routes yet" />} columns={[
            { key: "c", header: "Route", render: (r) => <>{r.code} — {r.name}<br /><span className="muted small">{r.stops.length} stops</span></> },
            { key: "v", header: "Vehicle / driver", render: (r) => <>{r.vehicleRegNo ?? "—"}<br /><span className="muted small">{r.driverName ?? "no driver"}</span></> },
            { key: "s", header: "Seats", render: (r) => <Badge tone={r.allocated >= r.seats && r.seats > 0 ? "danger" : undefined}>{r.allocated} / {r.seats}</Badge> },
            { key: "f", header: "Fee / semester", render: (r) => r.feeAmount ? fmtMoney(r.feeAmount) : "—" },
            { key: "x", header: "", render: (r) => <Button size="sm" onClick={(e) => { e.stopPropagation(); setAllocating(r); }}>Allocate</Button> },
          ]} />
        </Card>
      )}
      {tab === "allocations" && (
        <Card bodyless>
          <DataTable rows={allocs.data ?? []} loading={allocs.isLoading} error={allocs.error} rowKey={(a) => a.id} empty={<EmptyState title="Nobody allocated" />} columns={[
            { key: "n", header: "Rider", render: (a) => <>{a.name}{a.rollNo && <span className="muted small"> · {a.rollNo}</span>}</> },
            { key: "r", header: "Route / stop", render: (a) => `${a.routeCode} · ${a.stopName}` },
            { key: "f", header: "Since", render: (a) => fmtDate(a.fromDate) },
            { key: "x", header: "", render: (a) => <ConfirmButton size="sm" label="End" title={`End ${a.name}'s allocation?`} message="An unpaid route fee is cancelled; a paid one stays for a refund decision."
              onConfirm={async () => { await post(`/api/v1/transport/allocations/${a.id}/end`, {}); refresh(); }} /> },
          ]} />
        </Card>
      )}
      {tab === "vehicles" && (
        <Card bodyless>
          <DataTable rows={vehicles.data ?? []} loading={vehicles.isLoading} rowKey={(v) => v.id} onRowClick={setVehicle} empty={<EmptyState title="No vehicles" />} columns={[
            { key: "r", header: "Vehicle", render: (v) => <>{v.regNo}<span className="muted small"> · {v.kind}{v.makeModel ? ` · ${v.makeModel}` : ""}</span></> },
            { key: "c", header: "Seats", render: (v) => v.capacity },
            { key: "s", header: "Status", render: (v) => <StatusBadge status={v.status} /> },
            { key: "w", header: "Documents", render: (v) => v.warnings.length ? <Badge tone="warning">{v.warnings.length} reminder(s)</Badge> : <Badge tone="success">Up to date</Badge> },
            { key: "x", header: "", render: (v) => <Button size="sm" onClick={(e) => { e.stopPropagation(); setService(v); }}>Log service</Button> },
          ]} />
        </Card>
      )}
      {tab === "drivers" && (
        <Card bodyless>
          <DataTable rows={drivers.data ?? []} loading={drivers.isLoading} rowKey={(d) => d.id} empty={<EmptyState title="No drivers" />} columns={[
            { key: "n", header: "Driver", render: (d) => <>{d.name}{d.phone && <span className="muted small"> · {d.phone}</span>}</> },
            { key: "l", header: "Licence", render: (d) => <>{d.licenceNo}<span className="muted small"> · until {fmtDate(d.licenceExpiry)}</span></> },
            { key: "w", header: "", render: (d) => d.warnings.length ? <Badge tone="warning">{d.warnings[0]}</Badge> : null },
          ]} />
        </Card>
      )}
      <FormDialog title={vehicle === "new" ? "Add vehicle" : "Edit vehicle"} open={vehicle !== null} onClose={() => setVehicle(null)} wide editing={vehicle !== "new"}
        fields={[
          { name: "regNo", label: "Registration", required: true }, { name: "kind", label: "Kind", type: "select", required: true, options: ["BUS", "MINIBUS", "VAN", "CAR"] },
          { name: "makeModel", label: "Make / model" }, { name: "capacity", label: "Seats", type: "number", required: true, min: 1 },
          { name: "status", label: "Status", type: "select", required: true, options: ["ACTIVE", "MAINTENANCE", "RETIRED"] },
          { name: "insuranceExpiry", label: "Insurance expiry", type: "date" }, { name: "fitnessExpiry", label: "Fitness certificate expiry", type: "date" },
          { name: "permitExpiry", label: "Permit expiry", type: "date" }, { name: "pollutionExpiry", label: "Pollution certificate expiry", type: "date" },
        ]}
        initial={vehicle && vehicle !== "new" ? vehicle : { kind: "BUS", status: "ACTIVE", capacity: 40 }}
        onSubmit={async (v) => {
          const body = { ...v, capacity: Number(v.capacity), makeModel: v.makeModel || null, insuranceExpiry: v.insuranceExpiry || null, fitnessExpiry: v.fitnessExpiry || null,
            permitExpiry: v.permitExpiry || null, pollutionExpiry: v.pollutionExpiry || null };
          if (vehicle === "new") await post("/api/v1/transport/vehicles", body); else await put(`/api/v1/transport/vehicles/${(vehicle as Vehicle).id}`, body);
          refresh();
        }} />
      <FormDialog title="Add driver" open={driver} onClose={() => setDriver(false)} intro={<p className="muted small">The person needs the Driver role first (Administration → Users).</p>}
        fields={[{ name: "userId", label: "Person", type: "user", role: "DRIVER", required: true }, { name: "licenceNo", label: "Licence number", required: true },
          { name: "licenceExpiry", label: "Licence expiry", type: "date", required: true }, { name: "phone", label: "Phone" }]}
        initial={{}} onSubmit={async (v) => { await post("/api/v1/transport/drivers", { ...v, phone: v.phone || null }); refresh(); }} />
      <FormDialog title={`Service log: ${service?.regNo ?? ""}`} open={service !== null} onClose={() => setService(null)}
        fields={[{ name: "serviceDate", label: "Date", type: "date", required: true }, { name: "kind", label: "Kind", type: "select", required: true, options: ["SERVICE", "REPAIR", "INSPECTION", "TYRES", "OTHER"] },
          { name: "cost", label: "Cost", type: "money" }, { name: "nextDue", label: "Next service due", type: "date" }, { name: "description", label: "Notes", type: "textarea", span: 2 }]}
        initial={{ kind: "SERVICE" }}
        onSubmit={async (v) => { await post(`/api/v1/transport/vehicles/${service!.id}/maintenance`, { ...v, cost: v.cost ? Number(v.cost) : null, nextDue: v.nextDue || null, description: v.description || null }); toast("success", "Logged"); refresh(); }} />
      <FormDialog title={route === "new" ? "New route" : `Route ${(route as Route | null)?.code ?? ""}`} open={route !== null} onClose={() => setRoute(null)} wide editing={route !== "new"}
        fields={[
          { name: "code", label: "Code", required: true }, { name: "name", label: "Name", required: true },
          { name: "vehicleId", label: "Vehicle", type: "select", optionsFrom: { endpoint: "/api/v1/transport/vehicles", label: (v: Vehicle) => `${v.regNo} (${v.capacity} seats)` } },
          { name: "driverId", label: "Driver", type: "select", optionsFrom: { endpoint: "/api/v1/transport/drivers", label: "name" } },
          { name: "feeAmount", label: "Fee per semester", type: "money" }, { name: "active", label: "Active", type: "checkbox" },
          { name: "stops", label: "Stops, in order", type: "textarea", required: true, span: 2, hint: "One per line: name | pickup time (HH:MM) | drop time (HH:MM)" },
        ]}
        initial={route && route !== "new" ? { ...route, stops: route.stops.map((s) => [s.name, s.pickupTime?.slice(0, 5) ?? "", s.dropTime?.slice(0, 5) ?? ""].join(" | ")).join("\n") } : { active: true }}
        onSubmit={async (v) => {
          const stops = String(v.stops).split("\n").map((l) => l.trim()).filter(Boolean).map((l) => {
            const [name, pickup, drop] = l.split("|").map((s) => s.trim());
            return { name, pickupTime: pickup || null, dropTime: drop || null };
          });
          const body = { code: v.code, name: v.name, vehicleId: v.vehicleId || null, driverId: v.driverId || null, feeAmount: v.feeAmount ? Number(v.feeAmount) : null, active: !!v.active, stops };
          if (route === "new") await post("/api/v1/transport/routes", body); else await put(`/api/v1/transport/routes/${(route as Route).id}`, body);
          refresh();
        }} />
      <FormDialog title={`Allocate a seat on ${allocating?.code ?? ""}`} open={allocating !== null} onClose={() => setAllocating(null)} submitLabel="Allocate"
        intro={allocating && <p className="muted small">{allocating.seats - allocating.allocated} seat(s) left.{allocating.feeAmount ? ` Students are charged ${fmtMoney(allocating.feeAmount)}.` : ""}</p>}
        fields={[{ name: "userId", label: "Rider", type: "user", required: true },
          { name: "stopId", label: "Stop", type: "select", required: true, options: (allocating?.stops ?? []).map((s) => ({ value: s.id, label: `${s.name}${s.pickupTime ? ` (${s.pickupTime.slice(0, 5)})` : ""}` })) },
          { name: "fromDate", label: "From", type: "date" }, { name: "chargeFee", label: "Charge the route fee (students)", type: "checkbox" }]}
        initial={{ chargeFee: true }}
        onSubmit={async (v) => { await post("/api/v1/transport/allocations", { routeId: allocating!.id, stopId: v.stopId, userId: v.userId, fromDate: v.fromDate || null, chargeFee: !!v.chargeFee }); toast("success", "Allocated"); refresh(); }} />
    </>
  );
}
