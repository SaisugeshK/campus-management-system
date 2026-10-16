import { useQuery } from "@tanstack/react-query";
import { useNavigate } from "react-router";
import { get } from "../../api/client";
import { DataTable } from "../../components/DataTable";
import { Badge, Card, EmptyState, PageHeader } from "../../components/ui";
import { fmtDateTime, fmtMoney } from "../../lib/format";
import type { RequestSummary } from "./MyRequestsPage";
import { requestTypeLabel } from "./requestForms";

interface InboxItem {
  request: RequestSummary;
  stage: { id: string; name: string; dueAt: string | null };
  onBehalfOf: string | null;
  onBehalfOfName: string | null;
  overdue: boolean;
}

export function ApprovalsInboxPage() {
  const navigate = useNavigate();
  const inbox = useQuery({ queryKey: ["approvals-inbox"], queryFn: () => get<InboxItem[]>("/api/v1/approvals/inbox"), refetchInterval: 60_000 });
  return (
    <>
      <PageHeader title="Approvals" description="Requests waiting for your decision, including those delegated to you." />
      <Card bodyless>
        <DataTable rows={inbox.data} loading={inbox.isLoading} error={inbox.error} rowKey={(i) => i.stage.id} caption="Approvals inbox"
                   onRowClick={(i) => navigate(`/approvals/${i.request.id}`)}
                   empty={<EmptyState title="Nothing waiting for you">New requests needing your decision will appear here.</EmptyState>}
                   columns={[
                     { key: "title", header: "Request", render: (i) => <><strong>{i.request.title}</strong><div className="subtle">{requestTypeLabel(i.request.requestType)}</div></> },
                     { key: "from", header: "From", render: (i) => <>{i.request.requesterName}<div className="subtle">{i.request.departmentName ?? ""}</div></> },
                     { key: "amount", header: "Amount", render: (i) => i.request.amount != null ? fmtMoney(i.request.amount, i.request.currency) : "—" },
                     { key: "stage", header: "Stage", render: (i) => <>{i.stage.name}{i.onBehalfOfName && <div className="subtle">on behalf of {i.onBehalfOfName}</div>}</> },
                     { key: "due", header: "Due", render: (i) => <>{fmtDateTime(i.stage.dueAt)} {i.overdue && <Badge tone="danger">Overdue</Badge>}</> },
                     { key: "submitted", header: "Submitted", render: (i) => fmtDateTime(i.request.submittedAt) },
                   ]} />
      </Card>
    </>
  );
}
