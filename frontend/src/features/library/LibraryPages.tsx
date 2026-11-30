import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Search } from "lucide-react";
import { del, get, post } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Badge, Button, Card, ConfirmButton, Dialog, EmptyState, PageHeader, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtMoney } from "../../lib/format";

interface Copy { id: string; accessionNo: string; location: string | null; status: string; dueOn: string | null; borrowerName: string | null }
interface Title { id: string; isbn: string | null; title: string; authors: string | null; publisher: string | null; pubYear: number | null; subject: string | null; copies: number; available: number; waiting: number; myReservation: string | null; copyList: Copy[] }
interface Loan { id: string; accessionNo: string; title: string; borrowerName: string; issuedAt: string; dueOn: string; returnedAt: string | null; renewals: number; overdue: boolean; daysOverdue: number; fineAmount: number; lost: boolean; canRenew: boolean }
interface Reservation { id: string; titleId: string; title: string; status: string; readyUntil: string | null; position: number }

export function LibraryPage() {
  const { can } = useAuth();
  const staff = can("library.manage");
  const qc = useQueryClient();
  const toast = useToast();
  const [tab, setTab] = useState<"catalogue" | "mine" | "desk" | "overdue">(staff ? "desk" : "catalogue");
  const [q, setQ] = useState("");
  const [search, setSearch] = useState("");
  const [open, setOpen] = useState<Title | null>(null);
  const [adding, setAdding] = useState(false);
  const titles = useQuery({ queryKey: ["library-titles", search], queryFn: () => get<Title[]>("/api/v1/library/titles", { q: search || undefined }), enabled: tab === "catalogue" });
  const detail = useQuery({ queryKey: ["library-title", open?.id], queryFn: () => get<Title>(`/api/v1/library/titles/${open!.id}`), enabled: !!open });
  const loans = useQuery({ queryKey: ["library-mine"], queryFn: () => get<Loan[]>("/api/v1/library/loans/mine"), enabled: tab === "mine" });
  const reservations = useQuery({ queryKey: ["library-reservations"], queryFn: () => get<Reservation[]>("/api/v1/library/reservations/mine"), enabled: tab === "mine" });
  const desk = useQuery({ queryKey: ["library-desk", tab], queryFn: () => get<Loan[]>("/api/v1/library/loans", { overdueOnly: tab === "overdue" }), enabled: staff && (tab === "desk" || tab === "overdue") });
  const refresh = () => qc.invalidateQueries({ predicate: (x) => String(x.queryKey[0]).startsWith("library") });
  const tabs: { id: typeof tab; label: string }[] = [];
  if (staff) tabs.push({ id: "desk", label: "Issue & return" }, { id: "overdue", label: "Overdue" });
  tabs.push({ id: "catalogue", label: "Catalogue" }, { id: "mine", label: "My books" });
  const loanCols = (forStaff: boolean) => [
    { key: "t", header: "Book", render: (l: Loan) => <>{l.title}<span className="muted small"> · {l.accessionNo}</span></> },
    ...(forStaff ? [{ key: "b", header: "Borrower", render: (l: Loan) => l.borrowerName }] : []),
    { key: "d", header: "Due", render: (l: Loan) => l.returnedAt ? <span className="muted">Returned</span> : <>{fmtDate(l.dueOn)}{l.overdue && <> <Badge tone="danger">{l.daysOverdue} days late</Badge></>}</> },
    { key: "f", header: "Fine", render: (l: Loan) => l.fineAmount > 0 ? fmtMoney(l.fineAmount) : "—" },
    { key: "x", header: "", render: (l: Loan) => l.canRenew && <Button size="sm" onClick={async () => { await post(`/api/v1/library/loans/${l.id}/renew`, {}); toast("success", "Renewed"); refresh(); }}>Renew</Button> },
  ];
  return (
    <>
      <PageHeader title="Library" description={staff ? "Issue and return books, manage the catalogue, follow up overdue loans." : "Search the catalogue, reserve books and see your loans."}
        actions={staff && <Button onClick={() => setAdding(true)}>Add title</Button>} />
      <Tabs value={tab} onChange={setTab} tabs={tabs} />
      {tab === "desk" && <Desk onDone={refresh} />}
      {(tab === "desk" || tab === "overdue") && (
        <Card title={<h3>{tab === "overdue" ? "Overdue loans" : "Books on loan"}</h3>} bodyless>
          <DataTable rows={desk.data ?? []} loading={desk.isLoading} error={desk.error} rowKey={(l) => l.id} empty={<div className="card-body muted">None.</div>} columns={loanCols(true)} />
        </Card>
      )}
      {tab === "catalogue" && (
        <div className="stack">
          <form className="row" onSubmit={(e) => { e.preventDefault(); setSearch(q); }}>
            <input className="input" placeholder="Title, author, subject or ISBN" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Search the catalogue" />
            <Button type="submit"><Search size={16} aria-hidden="true" /> Search</Button>
          </form>
          <Card bodyless>
            <DataTable rows={titles.data ?? []} loading={titles.isLoading} error={titles.error} rowKey={(t) => t.id} onRowClick={setOpen} empty={<EmptyState title="No books found" />} columns={[
              { key: "t", header: "Title", render: (t) => <>{t.title}<br /><span className="muted small">{t.authors}{t.pubYear ? ` · ${t.pubYear}` : ""}</span></> },
              { key: "a", header: "Available", render: (t) => t.available > 0 ? <Badge tone="success">{t.available} of {t.copies}</Badge> : <Badge tone="warning">{t.copies ? `All out${t.waiting ? ` · ${t.waiting} waiting` : ""}` : "No copies"}</Badge> },
              { key: "m", header: "", render: (t) => t.myReservation ? <StatusBadge status={t.myReservation} /> : t.copies > 0 && t.available === 0 && can("library.borrow") &&
                <Button size="sm" onClick={async (e) => { e.stopPropagation(); await post(`/api/v1/library/titles/${t.id}/reserve`, {}); toast("success", "Reserved — we will tell you when it is ready"); refresh(); }}>Reserve</Button> },
            ]} />
          </Card>
        </div>
      )}
      {tab === "mine" && (
        <div className="stack">
          {(reservations.data ?? []).length > 0 && (
            <Card title={<h3>Reservations</h3>}>
              <ul className="plain-list">{reservations.data!.map((r) => <li key={r.id}>{r.title} — {r.status === "READY" ? <Badge tone="success">Ready to collect until {fmtDate(r.readyUntil)}</Badge> : <span className="muted small">number {r.position} in the queue</span>}
                {" "}<ConfirmButton size="sm" label="Cancel" title="Cancel this reservation?" onConfirm={async () => { await del(`/api/v1/library/reservations/${r.id}`); refresh(); }} /></li>)}</ul>
            </Card>
          )}
          <Card bodyless><DataTable rows={loans.data ?? []} loading={loans.isLoading} error={loans.error} rowKey={(l) => l.id} empty={<EmptyState title="No loans" />} columns={loanCols(false)} /></Card>
        </div>
      )}
      <Dialog title={open?.title ?? ""} open={open !== null} onClose={() => setOpen(null)} wide>
        {detail.data && (
          <div className="stack">
            <p className="small">{detail.data.authors} {detail.data.publisher && `· ${detail.data.publisher}`} {detail.data.isbn && `· ISBN ${detail.data.isbn}`}</p>
            {staff && <Button size="sm" onClick={async () => { await post(`/api/v1/library/titles/${open!.id}/copies`, { count: 1 }); refresh(); }}>Add a copy</Button>}
            {staff && detail.data.copyList.length > 0 && <ul className="plain-list small">{detail.data.copyList.map((c) => <li key={c.id}>{c.accessionNo} · <StatusBadge status={c.status} />{c.borrowerName && ` · ${c.borrowerName}, due ${fmtDate(c.dueOn)}`}{c.location && ` · ${c.location}`}</li>)}</ul>}
            {!staff && <p>{detail.data.available} of {detail.data.copies} copies available{detail.data.waiting ? `, ${detail.data.waiting} waiting` : ""}.</p>}
          </div>
        )}
      </Dialog>
      <FormDialog title="Add title" open={adding} onClose={() => setAdding(false)} wide
        fields={[
          { name: "title", label: "Title", required: true, span: 2 }, { name: "authors", label: "Authors", span: 2 },
          { name: "isbn", label: "ISBN" }, { name: "pubYear", label: "Year", type: "number", min: 1400, max: 2100 },
          { name: "publisher", label: "Publisher" }, { name: "subject", label: "Subject" },
          { name: "copies", label: "Copies to add", type: "number", min: 0, max: 50 }, { name: "location", label: "Shelf / location" },
        ]}
        initial={{ copies: 1 }}
        onSubmit={async (v) => {
          const t = await post<Title>("/api/v1/library/titles", { title: v.title, authors: v.authors || null, isbn: v.isbn || null, pubYear: v.pubYear ? Number(v.pubYear) : null,
            publisher: v.publisher || null, subject: v.subject || null });
          if (Number(v.copies) > 0) await post(`/api/v1/library/titles/${t.id}/copies`, { count: Number(v.copies), location: v.location || null });
          toast("success", "Added to the catalogue");
          refresh();
        }} />
    </>
  );
}

function Desk({ onDone }: { onDone: () => void }) {
  const toast = useToast();
  const [issuing, setIssuing] = useState(false);
  const [returning, setReturning] = useState(false);
  return (
    <Card title={<h3>Circulation desk</h3>} actions={<>
      <Button onClick={() => setReturning(true)}>Return a book</Button>
      <Button variant="primary" onClick={() => setIssuing(true)}>Issue a book</Button>
    </>}>
      <p className="muted small">Scan or type the accession number printed on the book. Limits, holds and overdue checks are applied automatically; late returns by students are charged as a library fine in their fees.</p>
      <FormDialog title="Issue a book" open={issuing} onClose={() => setIssuing(false)} submitLabel="Issue"
        fields={[{ name: "accessionNo", label: "Accession number", required: true }, { name: "borrowerId", label: "Borrower", type: "user", required: true }]}
        initial={{}}
        onSubmit={async (v) => { const l = await post<Loan>("/api/v1/library/loans", v); toast("success", `Issued — due ${fmtDate(l.dueOn)}`); onDone(); }} />
      <FormDialog title="Return a book" open={returning} onClose={() => setReturning(false)} submitLabel="Return"
        fields={[{ name: "accessionNo", label: "Accession number", required: true }, { name: "lost", label: "Book is lost", type: "checkbox" }]}
        initial={{ lost: false }}
        onSubmit={async (v) => { const l = await post<Loan>("/api/v1/library/returns", { accessionNo: v.accessionNo, lost: !!v.lost }); toast("success", l.fineAmount > 0 ? `Returned — fine ${fmtMoney(l.fineAmount)}` : "Returned"); onDone(); }} />
    </Card>
  );
}
