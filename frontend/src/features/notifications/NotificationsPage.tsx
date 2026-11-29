import { useState } from "react";
import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "react-router";
import { get, post } from "../../api/client";
import type { Page } from "../../api/types";
import { Button, Card, EmptyState, ErrorBox, PageHeader, Spinner } from "../../components/ui";
import { Pagination } from "../../components/DataTable";
import { fmtDateTime } from "../../lib/format";

interface NotificationView {
  id: string;
  category: string;
  title: string;
  body: string | null;
  link: string | null;
  createdAt: string;
  readAt: string | null;
}

export function NotificationsPage() {
  const [page, setPage] = useState(0);
  const [unreadOnly, setUnreadOnly] = useState(false);
  const qc = useQueryClient();
  const navigate = useNavigate();
  const list = useQuery({
    queryKey: ["notifications", page, unreadOnly],
    queryFn: () => get<Page<NotificationView>>("/api/v1/notifications", { page, size: 20, unreadOnly }),
    placeholderData: keepPreviousData,
  });
  const refresh = () => {
    qc.invalidateQueries({ queryKey: ["notifications"] });
    qc.invalidateQueries({ queryKey: ["notif-count"] });
  };
  return (
    <>
      <PageHeader title="Notifications" actions={
        <>
          <label className="checkbox"><input type="checkbox" checked={unreadOnly} onChange={(e) => { setUnreadOnly(e.target.checked); setPage(0); }} /> Unread only</label>
          <Button onClick={async () => { await post("/api/v1/notifications/read-all"); refresh(); }}>Mark all read</Button>
        </>
      } />
      <Card bodyless>
        {list.isLoading && <Spinner />}
        <ErrorBox error={list.error} />
        {list.data?.items.length === 0 && <EmptyState title="No notifications" />}
        <ul className="list">
          {list.data?.items.map((n) => (
            <li key={n.id} className={n.readAt ? "" : "unread"}>
              <div className="row-between">
                <div>
                  <div style={{ fontWeight: 600 }}>{n.title}</div>
                  {n.body && <div className="muted">{n.body}</div>}
                  <div className="subtle">{fmtDateTime(n.createdAt)} · {n.category}</div>
                </div>
                <div className="row">
                  {n.link && <Button size="sm" onClick={async () => { await post(`/api/v1/notifications/${n.id}/read`); refresh(); navigate(n.link!); }}>Open</Button>}
                  {!n.readAt && <Button size="sm" variant="ghost" onClick={async () => { await post(`/api/v1/notifications/${n.id}/read`); refresh(); }}>Mark read</Button>}
                </div>
              </div>
            </li>
          ))}
        </ul>
        {list.data && <Pagination page={list.data.page} totalPages={list.data.totalPages} totalElements={list.data.totalElements} onPage={setPage} />}
      </Card>
    </>
  );
}
