import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router";
import { get, post } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Badge, Button, Card, ConfirmButton, Details, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtDateTime, fmtMoney, fmtNumber, humanize } from "../../lib/format";

interface Item { id: string; seq: number; description: string; quantity: number; unit: string; estUnitPrice: number; itemType: string; receivedQty: number }
interface Quote { id: string; vendorId: string; vendorName: string; amount: number; validUntil: string | null; notes: string | null }
interface Order { id: string; poNo: string; vendorName: string; amount: number; status: string; paidAmount: number; issuedAt: string }
interface Request { id: string; requestNo: string; title: string; justification: string; departmentName: string | null; requestedBy: string; requestedByName: string; totalEstimate: number; status: string; approvalRequestId: string | null; createdAt: string; items: Item[]; quotes: Quote[]; order: Order | null; canManage: boolean }
interface Vendor { id: string; name: string; gstin: string | null; contact: string | null; email: string | null; phone: string | null; active: boolean }
interface StockItem { id: string; name: string; unit: string; quantity: number; reorderLevel: number; low: boolean }
interface Asset { id: string; tag: string; name: string; category: string | null; departmentName: string | null; location: string | null; custodianName: string | null; purchaseDate: string | null; cost: number | null; status: string }

/** "description | quantity | unit | unit price | ASSET or CONSUMABLE", one item per line. */
function parseItems(raw: string) {
  return raw.split("\n").map((l) => l.trim()).filter(Boolean).map((l) => {
    const [description, qty, unit, price, type] = l.split("|").map((s) => s.trim());
    return { description, quantity: Number(qty || 1), unit: unit || "nos", estUnitPrice: Number(price || 0), itemType: (type || "CONSUMABLE").toUpperCase() };
  });
}

export function ProcurementPage() {
  const { can } = useAuth();
  const navigate = useNavigate();
  const qc = useQueryClient();
  const [tab, setTab] = useState<"requests" | "vendors">("requests");
  const [raising, setRaising] = useState(false);
  const [vendor, setVendor] = useState(false);
  const list = useQuery({ queryKey: ["purchase-requests"], queryFn: () => get<Request[]>("/api/v1/procurement/requests") });
  const vendors = useQuery({ queryKey: ["vendors"], queryFn: () => get<Vendor[]>("/api/v1/procurement/vendors"), enabled: can("procurement.manage") && tab === "vendors" });
  return (
    <>
      <PageHeader title="Purchasing" description="Request → approval → quotes and order → goods receipt → payment. Each step is done by a different person."
        actions={<>
          {can("procurement.manage") && <Button onClick={() => setVendor(true)}>Add vendor</Button>}
          {can("procurement.request") && <Button variant="primary" onClick={() => setRaising(true)}>New purchase request</Button>}
        </>} />
      {can("procurement.manage") && <Tabs value={tab} onChange={setTab} tabs={[{ id: "requests", label: "Requests" }, { id: "vendors", label: "Vendors" }]} />}
      {tab === "requests" && (
        <Card bodyless>
          <DataTable rows={list.data ?? []} loading={list.isLoading} error={list.error} rowKey={(r) => r.id} onRowClick={(r) => navigate(`/procurement/${r.id}`)}
            empty={<EmptyState title="No purchase requests" />} columns={[
              { key: "n", header: "Request", render: (r) => <>{r.requestNo} — {r.title}<br /><span className="muted small">{r.requestedByName}{r.departmentName ? ` · ${r.departmentName}` : ""}</span></> },
              { key: "a", header: "Estimate", render: (r) => fmtMoney(r.totalEstimate) },
              { key: "s", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
              { key: "o", header: "Order", render: (r) => r.order ? `${r.order.poNo} · ${r.order.vendorName}` : "—" },
            ]} />
        </Card>
      )}
      {tab === "vendors" && (
        <Card bodyless>
          <DataTable rows={vendors.data ?? []} loading={vendors.isLoading} rowKey={(v) => v.id} empty={<EmptyState title="No vendors" />} columns={[
            { key: "n", header: "Vendor", render: (v) => v.name }, { key: "g", header: "GSTIN", render: (v) => v.gstin ?? "—" },
            { key: "c", header: "Contact", render: (v) => [v.contact, v.email, v.phone].filter(Boolean).join(" · ") || "—" },
          ]} />
        </Card>
      )}
      <FormDialog title="New purchase request" open={raising} onClose={() => setRaising(false)} wide submitLabel="Submit for approval"
        intro={<p className="muted small">It goes to your HOD, then finance, and to the principal above the purchase threshold.</p>}
        fields={[
          { name: "title", label: "Title", required: true, span: 2 },
          { name: "justification", label: "Why is it needed?", type: "textarea", required: true, span: 2 },
          { name: "items", label: "Items", type: "textarea", required: true, span: 2, hint: "One per line: description | quantity | unit | estimated unit price | ASSET or CONSUMABLE" },
        ]}
        initial={{ items: "Desktop computer | 2 | nos | 45000 | ASSET\nPrinter paper (A4 ream) | 20 | ream | 280 | CONSUMABLE" }}
        onSubmit={async (v) => { const r = await post<Request>("/api/v1/procurement/requests", { title: v.title, justification: v.justification, items: parseItems(v.items) }); navigate(`/procurement/${r.id}`); }} />
      <FormDialog title="Add vendor" open={vendor} onClose={() => setVendor(false)}
        fields={[{ name: "name", label: "Name", required: true }, { name: "gstin", label: "GSTIN" }, { name: "contact", label: "Contact person" },
          { name: "email", label: "Email", type: "email" }, { name: "phone", label: "Phone" }]} initial={{}}
        onSubmit={async (v) => { await post("/api/v1/procurement/vendors", v); qc.invalidateQueries({ queryKey: ["vendors"] }); }} />
    </>
  );
}

export function PurchaseRequestPage() {
  const { id } = useParams();
  const { can } = useAuth();
  const qc = useQueryClient();
  const toast = useToast();
  const [quoting, setQuoting] = useState(false);
  const [receiving, setReceiving] = useState(false);
  const [paying, setPaying] = useState(false);
  const q = useQuery({ queryKey: ["purchase-request", id], queryFn: () => get<Request>(`/api/v1/procurement/requests/${id}`) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const r = q.data!;
  const set = (x: Request) => qc.setQueryData(["purchase-request", id], x);
  const open = r.items.filter((i) => i.receivedQty < i.quantity);
  return (
    <>
      <PageHeader title={`${r.requestNo} — ${r.title}`} crumbs={<Link to="/procurement">Purchasing</Link>} description={<>{r.requestedByName} · {fmtDateTime(r.createdAt)} · <StatusBadge status={r.status} /></>}
        actions={<>
          {r.canManage && ["IN_APPROVAL", "APPROVED", "RETURNED"].includes(r.status) && <Button onClick={() => setQuoting(true)}>Add quote</Button>}
          {r.canManage && r.order && open.length > 0 && <Button variant="primary" onClick={() => setReceiving(true)}>Record receipt</Button>}
          {can("expenses.manage") && r.order && r.order.status !== "ISSUED" && r.order.paidAmount < r.order.amount && <Button onClick={() => setPaying(true)}>Record payment</Button>}
          {["IN_APPROVAL", "RETURNED", "APPROVED"].includes(r.status) && <ConfirmButton variant="danger" label="Cancel" title="Cancel this request?" onConfirm={async () => set(await post<Request>(`/api/v1/procurement/requests/${id}/cancel`, {}))} />}
        </>} />
      <div className="grid-2-1">
        <div className="stack">
          <Card title={<h3>Items</h3>} bodyless>
            <DataTable rows={r.items} rowKey={(i) => i.id} columns={[
              { key: "d", header: "Item", render: (i) => <>{i.description} <Badge>{humanize(i.itemType)}</Badge></> },
              { key: "q", header: "Quantity", render: (i) => `${fmtNumber(i.quantity, 2)} ${i.unit}` },
              { key: "p", header: "Est. price", render: (i) => fmtMoney(i.estUnitPrice) },
              { key: "r", header: "Received", render: (i) => r.order ? `${fmtNumber(i.receivedQty, 2)} / ${fmtNumber(i.quantity, 2)}` : "—" },
            ]} />
          </Card>
          {r.canManage && (
            <Card title={<h3>Quotes</h3>} bodyless>
              <DataTable rows={r.quotes} rowKey={(x) => x.id} empty={<div className="card-body muted">No quotes yet.</div>} columns={[
                { key: "v", header: "Vendor", render: (x) => x.vendorName }, { key: "a", header: "Amount", render: (x) => fmtMoney(x.amount) },
                { key: "u", header: "Valid until", render: (x) => fmtDate(x.validUntil) },
                { key: "o", header: "", render: (x) => r.status === "APPROVED" && !r.order && <ConfirmButton size="sm" variant="primary" label="Issue order" title={`Order from ${x.vendorName}?`}
                  onConfirm={async () => { set(await post<Request>(`/api/v1/procurement/requests/${id}/order`, { quoteId: x.id })); toast("success", "Purchase order issued"); }} /> },
              ]} />
            </Card>
          )}
        </div>
        <Card title={<h3>Details</h3>}>
          <Details items={[["Justification", r.justification], ["Estimate", fmtMoney(r.totalEstimate)], ["Department", r.departmentName ?? "—"],
            ...(r.approvalRequestId ? [["Approval", <Link to={`/requests/${r.approvalRequestId}`}>View request</Link>] as [string, React.ReactNode]] : []),
            ...(r.order ? [["Order", `${r.order.poNo} · ${r.order.vendorName}`] as [string, React.ReactNode], ["Order value", fmtMoney(r.order.amount)] as [string, React.ReactNode],
              ["Order status", <StatusBadge status={r.order.status} />] as [string, React.ReactNode], ["Paid", fmtMoney(r.order.paidAmount)] as [string, React.ReactNode]] : [])]} />
        </Card>
      </div>
      <FormDialog title="Add vendor quote" open={quoting} onClose={() => setQuoting(false)}
        fields={[{ name: "vendorId", label: "Vendor", type: "select", required: true, optionsFrom: { endpoint: "/api/v1/procurement/vendors", label: "name" } },
          { name: "amount", label: "Amount", type: "money", required: true }, { name: "validUntil", label: "Valid until", type: "date" }, { name: "notes", label: "Notes", type: "textarea", span: 2 }]}
        initial={{}} onSubmit={async (v) => set(await post<Request>(`/api/v1/procurement/requests/${id}/quotes`, { ...v, amount: Number(v.amount), validUntil: v.validUntil || null }))} />
      <FormDialog title="Record goods receipt" open={receiving} onClose={() => setReceiving(false)} wide
        intro={<p className="muted small">Assets get tags; consumables go into stock.</p>}
        fields={[{ name: "receivedOn", label: "Received on", type: "date", required: true }, { name: "assetLocation", label: "Where assets go" },
          ...open.map((i) => ({ name: `q_${i.id}`, label: `${i.description} (${fmtNumber(i.quantity - i.receivedQty, 2)} ${i.unit} due)`, type: "number" as const, min: 0 })),
          { name: "notes", label: "Notes", type: "textarea", span: 2 }]}
        initial={Object.fromEntries(open.map((i) => [`q_${i.id}`, i.quantity - i.receivedQty]))}
        onSubmit={async (v) => {
          const lines = open.map((i) => ({ itemId: i.id, quantity: Number(v[`q_${i.id}`] || 0) })).filter((l) => l.quantity > 0);
          set(await post<Request>(`/api/v1/procurement/requests/${id}/receipts`, { receivedOn: v.receivedOn, lines, notes: v.notes || null, assetLocation: v.assetLocation || null }));
        }} />
      <FormDialog title="Record vendor payment" open={paying} onClose={() => setPaying(false)}
        fields={[{ name: "amount", label: "Amount", type: "money", required: true }, { name: "paidOn", label: "Paid on", type: "date", required: true }, { name: "reference", label: "Reference", required: true }]}
        initial={{ amount: r.order ? r.order.amount - r.order.paidAmount : 0 }}
        onSubmit={async (v) => set(await post<Request>(`/api/v1/procurement/requests/${id}/payments`, { ...v, amount: Number(v.amount) }))} />
    </>
  );
}

export function AssetsPage() {
  const qc = useQueryClient();
  const toast = useToast();
  const [tab, setTab] = useState<"assets" | "stock">("assets");
  const [event, setEvent] = useState<Asset | null>(null);
  const [issuing, setIssuing] = useState<StockItem | null>(null);
  const assets = useQuery({ queryKey: ["assets"], queryFn: () => get<Asset[]>("/api/v1/procurement/assets"), enabled: tab === "assets" });
  const stock = useQuery({ queryKey: ["stock"], queryFn: () => get<StockItem[]>("/api/v1/procurement/stock"), enabled: tab === "stock" });
  return (
    <>
      <PageHeader title="Assets & stock" description="Tagged equipment and consumable stock, filled from goods receipts." />
      <Tabs value={tab} onChange={setTab} tabs={[{ id: "assets", label: "Assets" }, { id: "stock", label: "Stock" }]} />
      {tab === "assets" && (
        <Card bodyless>
          <DataTable rows={assets.data ?? []} loading={assets.isLoading} error={assets.error} rowKey={(a) => a.id} empty={<EmptyState title="No assets" />} columns={[
            { key: "t", header: "Tag", render: (a) => a.tag }, { key: "n", header: "Asset", render: (a) => <>{a.name}{a.departmentName && <span className="muted small"> · {a.departmentName}</span>}</> },
            { key: "l", header: "Location", render: (a) => a.location ?? "—" }, { key: "c", header: "Cost", render: (a) => a.cost ? fmtMoney(a.cost) : "—" },
            { key: "s", header: "Status", render: (a) => <StatusBadge status={a.status} /> },
            { key: "x", header: "", render: (a) => a.status !== "DISPOSED" && <Button size="sm" onClick={() => setEvent(a)}>Update</Button> },
          ]} />
        </Card>
      )}
      {tab === "stock" && (
        <Card bodyless>
          <DataTable rows={stock.data ?? []} loading={stock.isLoading} error={stock.error} rowKey={(s) => s.id} empty={<EmptyState title="No stock" />} columns={[
            { key: "n", header: "Item", render: (s) => s.name }, { key: "q", header: "In stock", render: (s) => <>{fmtNumber(s.quantity, 2)} {s.unit}{s.low && <> <Badge tone="warning">Reorder</Badge></>}</> },
            { key: "x", header: "", render: (s) => s.quantity > 0 && <Button size="sm" onClick={() => setIssuing(s)}>Issue</Button> },
          ]} />
        </Card>
      )}
      <FormDialog title={`Update ${event?.tag ?? ""}`} open={event !== null} onClose={() => setEvent(null)}
        fields={[{ name: "kind", label: "What happened", type: "select", required: true, options: ["MOVED", "REPAIR", "RETURNED", "DISPOSED"] },
          { name: "location", label: "New location" }, { name: "cost", label: "Cost (repairs)", type: "money" }, { name: "note", label: "Note", type: "textarea", span: 2 }]}
        initial={{ kind: "MOVED" }}
        onSubmit={async (v) => { await post(`/api/v1/procurement/assets/${event!.id}/events`, { ...v, cost: v.cost ? Number(v.cost) : null, location: v.location || null, note: v.note || null }); qc.invalidateQueries({ queryKey: ["assets"] }); }} />
      <FormDialog title={`Issue ${issuing?.name ?? ""}`} open={issuing !== null} onClose={() => setIssuing(null)} submitLabel="Issue"
        fields={[{ name: "quantity", label: `Quantity (${issuing?.unit ?? ""})`, type: "number", required: true, min: 0.01, step: 0.01 }, { name: "reference", label: "Issued to / for", required: true }]}
        initial={{}} onSubmit={async (v) => { await post(`/api/v1/procurement/stock/${issuing!.id}/issue`, { quantity: Number(v.quantity), reference: v.reference }); toast("success", "Issued"); qc.invalidateQueries({ queryKey: ["stock"] }); }} />
    </>
  );
}
