import { useState } from "react";
import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "react-router";
import { get, post } from "../../api/client";
import type { Page } from "../../api/types";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable, Pagination } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import type { FieldDef } from "../../components/Form";
import { Button, Card, Dialog, PageHeader, StatusBadge } from "../../components/ui";
import { fmtDateTime, fmtMoney } from "../../lib/format";
import { useToast } from "../../components/Toast";
import { REQUEST_FORMS, requestTypeLabel } from "./requestForms";

export interface RequestSummary {
  id: string;
  requestType: string;
  title: string;
  requesterId: string;
  requesterName: string;
  departmentId: string | null;
  departmentName: string | null;
  amount: number | null;
  currency: string | null;
  status: string;
  currentSeq: number | null;
  currentStage: string | null;
  submittedAt: string | null;
  completedAt: string | null;
  createdAt: string;
  version: number;
}

export function MyRequestsPage() {
  const [page, setPage] = useState(0);
  const [status, setStatus] = useState("");
  const [picking, setPicking] = useState(false);
  const [type, setType] = useState<string | null>(null);
  const navigate = useNavigate();
  const { me, can } = useAuth();
  const qc = useQueryClient();
  const toast = useToast();
  const list = useQuery({
    queryKey: ["my-requests", page, status],
    queryFn: () => get<Page<RequestSummary>>("/api/v1/requests", { page, status }),
    placeholderData: keepPreviousData,
  });
  const types = useQuery({ queryKey: ["request-types"], queryFn: () => get<string[]>("/api/v1/requests/types") });
  const creatable = (types.data ?? []).filter((t) => REQUEST_FORMS[t]);
  const form = type ? REQUEST_FORMS[type] : null;
  const myDept = me?.roles.find((r) => r.departmentId)?.departmentId ?? null;

  const fields: FieldDef[] = form ? [
    { name: "title", label: "Title", required: true, span: 2, maxLength: 300 },
    { name: "departmentId", label: "Department", type: "select", optionsFrom: { endpoint: "/api/v1/departments", label: "name" }, hint: "Routes approval to this department's HOD" },
    ...(form.amountLabel ? [{ name: "amount", label: form.amountLabel, type: "money" as const, min: 0 }] : []),
    ...form.fields,
  ] : [];

  return (
    <>
      <PageHeader title="My requests" description="Permission, purchase, travel and other requests you have raised."
                  actions={can("requests.create") && <Button variant="primary" onClick={() => setPicking(true)}>New request</Button>} />
      <Card bodyless>
        <div className="toolbar">
          <div className="field">
            <label htmlFor="status">Status</label>
            <select id="status" className="select" value={status} onChange={(e) => { setStatus(e.target.value); setPage(0); }}>
              <option value="">All</option>
              {["DRAFT", "PENDING", "RETURNED", "APPROVED", "REJECTED", "CANCELLED", "REVOKED"].map((s) => <option key={s} value={s}>{s.toLowerCase()}</option>)}
            </select>
          </div>
        </div>
        <DataTable rows={list.data?.items} loading={list.isLoading} error={list.error} rowKey={(r) => r.id} caption="My requests"
                   onRowClick={(r) => navigate(`/requests/${r.id}`)}
                   columns={[
                     { key: "title", header: "Title", render: (r) => <strong>{r.title}</strong> },
                     { key: "type", header: "Type", render: (r) => requestTypeLabel(r.requestType) },
                     { key: "amount", header: "Amount", render: (r) => r.amount != null ? fmtMoney(r.amount, r.currency) : "—" },
                     { key: "status", header: "Status", render: (r) => <StatusBadge status={r.status} /> },
                     { key: "stage", header: "Waiting on", render: (r) => r.currentStage ?? "—" },
                     { key: "created", header: "Created", render: (r) => fmtDateTime(r.createdAt) },
                   ]} />
        {list.data && <Pagination page={list.data.page} totalPages={list.data.totalPages} totalElements={list.data.totalElements} onPage={setPage} />}
      </Card>

      <Dialog title="New request" open={picking} onClose={() => setPicking(false)}>
        <div className="grid-2">
          {creatable.map((t) => (
            <Button key={t} onClick={() => { setPicking(false); setType(t); }}>{REQUEST_FORMS[t].label}</Button>
          ))}
        </div>
        <p className="subtle" style={{ marginTop: 12 }}>Leave, bookings, circulars and similar requests are raised from their own screens.</p>
      </Dialog>

      {form && (
        <FormDialog title={`New ${form.label.toLowerCase()} request`} open={!!type} onClose={() => setType(null)} fields={fields}
                    initial={{ departmentId: myDept }} submitLabel="Submit for approval" wide
                    onSubmit={async (v) => {
                      const { title, departmentId, amount, ...details } = v;
                      const created = await post<{ request: RequestSummary }>("/api/v1/requests", {
                        requestType: type, title, departmentId: departmentId || null, amount: amount ?? null,
                        payload: JSON.stringify(details), submit: true,
                      });
                      toast("success", "Request submitted");
                      qc.invalidateQueries({ queryKey: ["my-requests"] });
                      navigate(`/requests/${created.request.id}`);
                    }} />
      )}
    </>
  );
}
