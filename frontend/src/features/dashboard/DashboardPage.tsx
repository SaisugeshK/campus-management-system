import { useEffect } from "react";
import { useQuery } from "@tanstack/react-query";
import { Link } from "react-router";
import {
  Activity, AlertTriangle, ArrowUpRight, Bell, CalendarClock, CalendarDays, CalendarPlus, CalendarRange, ClipboardCheck,
  FilePlus2, FileSearch, FileSpreadsheet, FileStack, GraduationCap, Inbox, LayoutGrid, Library, Repeat2, Sparkles, UserPlus, Users, Wallet,
  type LucideIcon,
} from "lucide-react";
import { get } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { ErrorBox, Spinner, StatusBadge } from "../../components/ui";
import { fmtDateTime, fmtTime, todayIso } from "../../lib/format";
import type { SessionView } from "../teaching/TeachingPages";

interface Tile { key: string; title: string; value: string; hint: string | null; link: string | null; tone: string | null }
interface ListItem { title: string; subtitle: string | null; link: string | null; at: string | null }
interface Panel { key: string; title: string; items: ListItem[]; link: string | null }
interface Dashboard { tiles: Tile[]; panels: Panel[] }

const TILE_ICONS: Record<string, LucideIcon> = {
  approvals: Inbox, "my-requests": FileStack, substitutions: Repeat2, appointment_requests: CalendarClock,
  appointment_proposals: CalendarClock, uncovered: AlertTriangle, "classes-today": CalendarDays,
  "admissions-review": Sparkles, "my-attendance": Activity, notifications: Bell, users: Users,
  "my-fees": Wallet, "collections-today": Wallet, "fees-overdue": AlertTriangle, "marks-to-enter": FileSpreadsheet,
  "marks-to-moderate": FileSpreadsheet, revaluations: FileSearch, "my-results": GraduationCap,
};

interface QuickAction { label: string; hint: string; to: string; icon: LucideIcon; show: boolean }

function greeting(hour: number) {
  if (hour < 12) return "Good morning";
  if (hour < 17) return "Good afternoon";
  return "Good evening";
}

/** Role dashboard: modules contribute tiles and panels the server has already filtered by permission. */
export function DashboardPage() {
  const { me, can } = useAuth();
  const dash = useQuery({ queryKey: ["dashboard"], queryFn: () => get<Dashboard>("/api/v1/dashboard"), refetchInterval: 60_000 });
  const staffId = me?.links?.staffId as string | undefined;
  const sectionId = me?.links?.sectionId as string | undefined;
  const today = todayIso();
  const schedule = useQuery({
    queryKey: ["sessions", "today", staffId, sectionId, today],
    queryFn: () => get<SessionView[]>("/api/v1/sessions", staffId ? { mine: true, from: today, to: today } : { sectionId, from: today, to: today }),
    enabled: !!staffId || !!sectionId,
  });
  useEffect(() => {
    document.title = "Dashboard · College Portal";
  }, []);

  const first = me?.displayName.replace(/^(Dr\.|Mr\.|Ms\.|Mrs\.|Prof\.)\s+/i, "").split(" ")[0] ?? "";
  const now = new Date();
  const dateLine = now.toLocaleDateString(undefined, { weekday: "long", day: "numeric", month: "long", year: "numeric" });

  const actions: QuickAction[] = [
    { label: "Take attendance", hint: "Today's classes", to: "/classes", icon: ClipboardCheck, show: !!staffId },
    { label: "Review approvals", hint: "Waiting on you", to: "/approvals", icon: Inbox, show: can("approvals.decide") },
    { label: "Pay fees", hint: "Dues and receipts", to: "/fees/me", icon: Wallet, show: !!me?.links?.studentId },
    { label: "My courses", hint: "Materials, assignments", to: "/courses", icon: Library, show: !!me?.links?.studentId },
    { label: "Enter marks", hint: "Papers open now", to: "/marks", icon: FileSpreadsheet, show: can("marks.enter") && !!staffId },
    { label: "Apply for leave", hint: "Request time off", to: "/leave", icon: CalendarRange, show: can("leave.request") },
    { label: "Book an appointment", hint: "Office hours", to: "/appointments/book", icon: CalendarPlus, show: can("appointments.book") },
    { label: "New request", hint: "Events, travel, buys", to: "/requests", icon: FilePlus2, show: can("requests.create") },
    { label: "Admissions", hint: "Applications", to: "/admissions", icon: UserPlus, show: can("admissions.view") },
    { label: "My attendance", hint: "By subject", to: "/attendance/me", icon: Activity, show: !!me?.links?.studentId },
  ].filter((a) => a.show).slice(0, 4);

  const roleChips = me?.roles.map((r) => r.name + (r.departmentName ? ` · ${r.departmentName}` : "")) ?? [];
  const tiles = dash.data?.tiles ?? [];
  const panels = dash.data?.panels ?? [];

  return (
    <div className="dash">
      <section className="dash-hero">
        <div className="dash-hero-text">
          <p className="dash-date">{dateLine}</p>
          <h1>{greeting(now.getHours())}, {first}</h1>
          <div className="dash-roles">{roleChips.map((r) => <span key={r} className="role-chip">{r}</span>)}</div>
        </div>
        {actions.length > 0 && (
          <div className="quick-actions" aria-label="Quick actions">
            {actions.map((a) => (
              <Link key={a.to} to={a.to} className="quick-action">
                <span className="qa-icon"><a.icon size={18} /></span>
                <span className="qa-text"><strong>{a.label}</strong><span>{a.hint}</span></span>
              </Link>
            ))}
          </div>
        )}
      </section>

      {dash.isLoading && <Spinner />}
      <ErrorBox error={dash.error} retry={() => dash.refetch()} />

      {tiles.length > 0 && (
        <section className="stat-grid" aria-label="At a glance">
          {tiles.map((t) => {
            const Icon = TILE_ICONS[t.key] ?? LayoutGrid;
            const alert = t.tone === "danger";
            const body = (
              <>
                <div className="stat-top">
                  <span className={`stat-icon ${alert ? "alert" : ""}`}><Icon size={18} /></span>
                  {t.link && <ArrowUpRight className="stat-go" size={16} aria-hidden="true" />}
                </div>
                <span className="stat-value">{t.value}</span>
                <span className="stat-title">{t.title}</span>
                {t.hint && <span className="stat-hint">{t.hint}</span>}
              </>
            );
            return t.link
              ? <Link key={t.key} to={t.link} className={`stat-card ${alert ? "alert" : ""}`}>{body}</Link>
              : <div key={t.key} className={`stat-card ${alert ? "alert" : ""}`}>{body}</div>;
          })}
        </section>
      )}

      <div className="dash-columns">
        {(staffId || sectionId) && (
          <section className="panel">
            <header className="panel-head">
              <h2>Today's schedule</h2>
              <Link to={staffId ? "/classes" : "/attendance/me"} className="panel-link">{staffId ? "Week view" : "Attendance"}</Link>
            </header>
            {schedule.isLoading ? <Spinner /> : (schedule.data ?? []).length === 0 ? (
              <div className="panel-empty"><CalendarDays size={22} aria-hidden="true" /><p>No classes today.</p></div>
            ) : (
              <ol className="timeline">
                {schedule.data!.map((s) => (
                  <li key={s.id} className={s.status === "CANCELLED" ? "cancelled" : ""}>
                    <span className="tl-time">{fmtTime(s.startAt)}</span>
                    <span className="tl-body">
                      {staffId
                        ? <Link to={`/attendance/sessions/${s.id}`}>{s.offeringLabel.split(" — ")[0]}</Link>
                        : <strong>{s.offeringLabel.split(" — ")[0]}</strong>}
                      <span className="tl-meta">{s.slotName}{s.roomCode ? ` · ${s.roomCode}` : ""}{staffId ? ` · ${s.sectionName}` : ` · ${s.assignedStaffName}`}</span>
                    </span>
                    <StatusBadge status={s.status === "CANCELLED" ? "CANCELLED" : s.attendanceStatus} />
                  </li>
                ))}
              </ol>
            )}
          </section>
        )}
        {panels.map((p) => (
          <section key={p.key} className="panel">
            <header className="panel-head">
              <h2>{p.title}</h2>
              {p.link && <Link to={p.link} className="panel-link">View all</Link>}
            </header>
            {p.items.length === 0 ? (
              <div className="panel-empty"><Inbox size={22} aria-hidden="true" /><p>Nothing here right now.</p></div>
            ) : (
              <ul className="feed">
                {p.items.map((i, idx) => (
                  <li key={idx}>
                    <span className="feed-dot" aria-hidden="true" />
                    <span className="feed-body">
                      {i.link ? <Link to={i.link}>{i.title}</Link> : <strong>{i.title}</strong>}
                      {(i.subtitle || i.at) && <span className="feed-meta">{[i.subtitle, i.at ? fmtDateTime(i.at) : null].filter(Boolean).join(" · ")}</span>}
                    </span>
                  </li>
                ))}
              </ul>
            )}
          </section>
        ))}
      </div>
    </div>
  );
}
