import { useEffect, useRef, useState } from "react";
import { Link, NavLink, Outlet, useLocation, useNavigate } from "react-router";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Bell, ChevronsLeft, ChevronsRight, GraduationCap, LogOut, Menu, Monitor, Moon, Search, Sun, X } from "lucide-react";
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

function readPref(key: string): string | null {
  try {
    return localStorage.getItem(key);
  } catch {
    return null;
  }
}

function writePref(key: string, value: string | null) {
  try {
    if (value === null) localStorage.removeItem(key);
    else localStorage.setItem(key, value);
  } catch {
    // storage unavailable: the choice lasts for this page only
  }
}

export function initials(name?: string | null) {
  if (!name) return "?";
  const parts = name.replace(/^(Dr\.|Mr\.|Ms\.|Mrs\.|Prof\.)\s+/i, "").split(/\s+/).filter(Boolean);
  return ((parts[0]?.[0] ?? "") + (parts.length > 1 ? parts[parts.length - 1][0] : "")).toUpperCase();
}

export function Layout() {
  const { me, can, hasRole, logout } = useAuth();
  const [menuOpen, setMenuOpen] = useState(false);
  const [collapsed, setCollapsed] = useState(() => readPref("sidebar-collapsed") === "1");
  const location = useLocation();
  const navigate = useNavigate();
  const [search, setSearch] = useState("");
  const searchRef = useRef<HTMLInputElement>(null);

  useEffect(() => setMenuOpen(false), [location.pathname]);

  // Ctrl/⌘ + K jumps to search from anywhere.
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        searchRef.current?.focus();
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, []);

  const toggleCollapsed = () => {
    setCollapsed((c) => {
      writePref("sidebar-collapsed", c ? null : "1");
      return !c;
    });
  };

  // An item may be listed twice for different audiences (e.g. "My courses" for staff and for students): keep one per path.
  const seen = new Set<string>();
  const visible = NAV.map((s) => ({
    ...s,
    items: s.items.filter((i) => (!i.perm || i.perm.some((p) => can(p))) && (!i.roles || hasRole(...i.roles))
        && (!i.link || me?.links?.[i.link]) && !seen.has(i.to) && !!seen.add(i.to)),
  })).filter((s) => s.items.length > 0);

  const primaryRole = me?.roles[0];
  const signOut = async () => {
    await logout();
    navigate("/login");
  };

  return (
    <div className={`shell ${collapsed ? "collapsed" : ""}`}>
      <a href="#main" className="skip-link">Skip to content</a>
      {menuOpen && <div className="scrim" onClick={() => setMenuOpen(false)} />}
      <aside className={`sidebar ${menuOpen ? "open" : ""}`}>
        <div className="sidebar-head">
          <Link to="/" className="brand" aria-label="College Portal home">
            <span className="brand-mark" aria-hidden="true"><GraduationCap size={18} strokeWidth={2.2} /></span>
            <span className="brand-name">College Portal</span>
          </Link>
          <button type="button" className="sidebar-close" aria-label="Close menu" onClick={() => setMenuOpen(false)}><X size={18} /></button>
        </div>
        <nav className="nav" aria-label="Main navigation">
          {visible.map((s) => (
            <div key={s.title} className="nav-group">
              <div className="nav-section">{s.title}</div>
              {s.items.map((i) => {
                const Icon = i.icon;
                return (
                  <NavLink key={i.to} to={i.to} end={i.to === "/"} title={collapsed ? i.label : undefined}>
                    <Icon className="nav-icon" size={18} strokeWidth={1.9} aria-hidden="true" />
                    <span className="nav-label">{i.label}</span>
                  </NavLink>
                );
              })}
            </div>
          ))}
        </nav>
        <div className="sidebar-foot">
          <Link to="/profile" className="user-card" title={collapsed ? me?.displayName : undefined}>
            <span className="avatar" aria-hidden="true">{initials(me?.displayName)}</span>
            <span className="user-meta">
              <span className="user-name">{me?.displayName}</span>
              <span className="user-role">{primaryRole ? primaryRole.name + (primaryRole.departmentName ? ` · ${primaryRole.departmentName}` : "") : ""}</span>
            </span>
          </Link>
          <button type="button" className="collapse-btn" onClick={toggleCollapsed} aria-label={collapsed ? "Expand sidebar" : "Collapse sidebar"} aria-pressed={collapsed}>
            {collapsed ? <ChevronsRight size={16} /> : <><ChevronsLeft size={16} /><span>Collapse</span></>}
          </button>
        </div>
      </aside>
      <div className="main">
        {me?.environment !== "prod" && (
          <div className="demo-banner" role="note"><span className="demo-dot" aria-hidden="true" />Demo environment · synthetic data; emails, payments and GPS are simulated</div>
        )}
        <header className="topbar">
          <button type="button" className="icon-btn ghost menu-toggle" aria-label="Open menu" onClick={() => setMenuOpen(true)}><Menu size={20} /></button>
          <form className="search" role="search" onSubmit={(e) => { e.preventDefault(); if (search.trim()) navigate(`/search?q=${encodeURIComponent(search.trim())}`); }}>
            <Search className="search-icon" size={16} aria-hidden="true" />
            <label htmlFor="global-search" className="sr-only">Search</label>
            <input id="global-search" ref={searchRef} className="input" type="search" placeholder="Search people, requests, records…" value={search} onChange={(e) => setSearch(e.target.value)} />
            <kbd className="search-kbd" aria-hidden="true">Ctrl K</kbd>
          </form>
          <div className="topbar-actions">
            <Link to="/search" className="icon-btn ghost search-mobile" aria-label="Search"><Search size={18} /></Link>
            <ThemeSwitch />
            <NotificationBell />
            <Link to="/profile" className="topbar-user" title="Your profile">
              <span className="avatar sm" aria-hidden="true">{initials(me?.displayName)}</span>
              <span className="topbar-user-name">{me?.displayName}</span>
            </Link>
            <button type="button" className="icon-btn ghost" aria-label="Sign out" title="Sign out" onClick={signOut}><LogOut size={18} /></button>
          </div>
        </header>
        <main id="main" className="content">
          <Outlet />
        </main>
      </div>
    </div>
  );
}

/** Cycles system → light → dark; "system" follows the device setting. */
function ThemeSwitch() {
  const [mode, setMode] = useState<string>(() => readPref("theme") ?? "system");
  const next = mode === "system" ? "light" : mode === "light" ? "dark" : "system";
  const apply = () => {
    if (next === "system") {
      document.documentElement.removeAttribute("data-theme");
      writePref("theme", null);
    } else {
      document.documentElement.setAttribute("data-theme", next);
      writePref("theme", next);
    }
    setMode(next);
  };
  const Icon = mode === "light" ? Sun : mode === "dark" ? Moon : Monitor;
  const label = `Theme: ${mode}. Switch to ${next}`;
  return <button type="button" className="icon-btn ghost" aria-label={label} title={label} onClick={apply}><Icon size={18} /></button>;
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
      <button type="button" className="icon-btn ghost" aria-label={`Notifications (${n} unread)`} aria-expanded={open} onClick={() => setOpen(!open)}>
        <Bell size={18} />
        {n > 0 && <span className="notif-dot">{n > 99 ? "99+" : n}</span>}
      </button>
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
