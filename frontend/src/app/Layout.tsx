import { useEffect, useState } from "react";
import { NavLink, Outlet, useLocation, useNavigate } from "react-router";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useAuth } from "../auth/AuthProvider";
import { get, post } from "../api/client";
import type { Page } from "../api/types";
import { relative } from "../lib/format";
import { Button } from "../components/ui";
import { NAV } from "./nav";

interface NotificationView {
  id: string;
  title: string;
  body: string | null;
  link: string | null;
  createdAt: string;
  readAt: string | null;
}

export function Layout() {
  const { me, can, hasRole, logout } = useAuth();
  const [menuOpen, setMenuOpen] = useState(false);
  const location = useLocation();
  const navigate = useNavigate();
  const [search, setSearch] = useState("");

  useEffect(() => setMenuOpen(false), [location.pathname]);

  const visible = NAV.map((s) => ({
    ...s,
    items: s.items.filter((i) => (!i.perm || i.perm.some((p) => can(p))) && (!i.roles || hasRole(...i.roles))
        && (!i.link || me?.links?.[i.link])),
  })).filter((s) => s.items.length > 0);

  return (
    <div className="shell">
      <a href="#main" className="sr-only">Skip to content</a>
      {menuOpen && <div className="scrim" onClick={() => setMenuOpen(false)} />}
      <aside className={`sidebar ${menuOpen ? "open" : ""}`}>
        <div className="brand"><img src="/favicon.svg" alt="" /> College Portal</div>
        <nav className="nav" aria-label="Main navigation">
          {visible.map((s) => (
            <div key={s.title} style={{ display: "contents" }}>
              <div className="nav-section">{s.title}</div>
              {s.items.map((i) => <NavLink key={i.to} to={i.to} end={i.to === "/"}>{i.label}</NavLink>)}
            </div>
          ))}
        </nav>
      </aside>
      <div className="main">
        {me?.environment !== "prod" && (
          <div className="demo-banner" role="note">Demo environment — synthetic data; emails, payments and GPS are simulated.</div>
        )}
        <header className="topbar">
          <Button variant="ghost" className="icon-btn menu-toggle" aria-label="Open menu" onClick={() => setMenuOpen(true)}>☰</Button>
          <form className="search" role="search" onSubmit={(e) => { e.preventDefault(); if (search.trim()) navigate(`/search?q=${encodeURIComponent(search.trim())}`); }}>
            <label htmlFor="global-search" className="sr-only">Search</label>
            <input id="global-search" className="input" type="search" placeholder="Search people, requests, records…" value={search} onChange={(e) => setSearch(e.target.value)} />
          </form>
          <div style={{ flex: 1 }} />
          <NotificationBell />
          <NavLink to="/profile" className="btn btn-ghost" title="Profile">{me?.displayName}</NavLink>
          <Button size="sm" onClick={async () => { await logout(); navigate("/login"); }}>Sign out</Button>
        </header>
        <main id="main" className="content">
          <Outlet />
        </main>
      </div>
    </div>
  );
}

function NotificationBell() {
  const [open, setOpen] = useState(false);
  const qc = useQueryClient();
  const navigate = useNavigate();
  const count = useQuery({ queryKey: ["notif-count"], queryFn: () => get<{ count: number }>("/api/v1/notifications/unread-count"), refetchInterval: 30_000 });
  const latest = useQuery({ queryKey: ["notif-latest"], queryFn: () => get<Page<NotificationView>>("/api/v1/notifications", { size: 8 }), enabled: open });
  const n = count.data?.count ?? 0;
  return (
    <div style={{ position: "relative" }}>
      <Button variant="ghost" className="icon-btn" aria-label={`Notifications (${n} unread)`} aria-expanded={open} onClick={() => setOpen(!open)}>
        <span aria-hidden="true">🔔</span>
        {n > 0 && <span className="notif-dot">{n > 99 ? "99+" : n}</span>}
      </Button>
      {open && (
        <div className="popover" role="dialog" aria-label="Recent notifications">
          <div className="card-header"><h3>Notifications</h3>
            <Button size="sm" variant="ghost" onClick={async () => { await post("/api/v1/notifications/read-all"); qc.invalidateQueries({ queryKey: ["notif-count"] }); qc.invalidateQueries({ queryKey: ["notif-latest"] }); }}>Mark all read</Button>
          </div>
          <ul className="list" style={{ maxHeight: 360, overflowY: "auto" }}>
            {latest.data?.items.length === 0 && <li className="muted">You're all caught up.</li>}
            {latest.data?.items.map((x) => (
              <li key={x.id} className={x.readAt ? "" : "unread"} style={{ cursor: x.link ? "pointer" : undefined }}
                  onClick={async () => {
                    await post(`/api/v1/notifications/${x.id}/read`);
                    qc.invalidateQueries({ queryKey: ["notif-count"] });
                    setOpen(false);
                    if (x.link) navigate(x.link);
                  }}>
                <div style={{ fontWeight: 600 }}>{x.title}</div>
                {x.body && <div className="subtle">{x.body}</div>}
                <div className="subtle">{relative(x.createdAt)}</div>
              </li>
            ))}
          </ul>
          <div className="card-body" style={{ padding: 8, textAlign: "center" }}>
            <Button size="sm" variant="ghost" onClick={() => { setOpen(false); navigate("/notifications"); }}>View all</Button>
          </div>
        </div>
      )}
    </div>
  );
}
