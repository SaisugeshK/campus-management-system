import { useQuery } from "@tanstack/react-query";
import { Link } from "react-router";
import { get } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { Card, EmptyState, ErrorBox, PageHeader, Spinner } from "../../components/ui";
import { fmtDateTime } from "../../lib/format";

interface Tile {
  key: string;
  title: string;
  value: string;
  hint: string | null;
  link: string | null;
  tone: string | null;
}

interface ListItem {
  title: string;
  subtitle: string | null;
  link: string | null;
  at: string | null;
}

interface Panel {
  key: string;
  title: string;
  items: ListItem[];
  link: string | null;
}

interface Dashboard {
  tiles: Tile[];
  panels: Panel[];
}

/** Role dashboard: modules contribute tiles and panels the server has already filtered by permission. */
export function DashboardPage() {
  const { me } = useAuth();
  const dash = useQuery({ queryKey: ["dashboard"], queryFn: () => get<Dashboard>("/api/v1/dashboard"), refetchInterval: 60_000 });
  const roles = me?.roles.map((r) => r.name + (r.departmentName ? ` · ${r.departmentName}` : "")).join(", ");
  return (
    <>
      <PageHeader title={`Welcome, ${me?.displayName.split(" ")[0] ?? ""}`} description={roles} />
      {dash.isLoading && <Spinner />}
      <ErrorBox error={dash.error} retry={() => dash.refetch()} />
      {dash.data && (
        <div className="stack-lg">
          <div className="grid-4">
            {dash.data.tiles.map((t) => {
              const inner = (
                <div className="card card-body stat" style={t.tone === "danger" ? { borderColor: "var(--danger)" } : undefined}>
                  <span className="label">{t.title}</span>
                  <span className="value">{t.value}</span>
                  {t.hint && <span className="subtle">{t.hint}</span>}
                </div>
              );
              return t.link ? <Link key={t.key} to={t.link} style={{ color: "inherit", textDecoration: "none" }}>{inner}</Link> : <div key={t.key}>{inner}</div>;
            })}
          </div>
          <div className="grid-2">
            {dash.data.panels.map((p) => (
              <Card key={p.key} title={p.title} actions={p.link ? <Link to={p.link}>View all</Link> : undefined} bodyless>
                {p.items.length === 0 ? <EmptyState title="Nothing to show" /> : (
                  <ul className="list">
                    {p.items.map((i, idx) => (
                      <li key={idx}>
                        {i.link ? <Link to={i.link}>{i.title}</Link> : <strong>{i.title}</strong>}
                        {(i.subtitle || i.at) && <div className="subtle">{[i.subtitle, i.at ? fmtDateTime(i.at) : null].filter(Boolean).join(" · ")}</div>}
                      </li>
                    ))}
                  </ul>
                )}
              </Card>
            ))}
          </div>
        </div>
      )}
    </>
  );
}
