import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { get, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { Badge, Button, Card, Dialog, ErrorBox, PageHeader, Spinner } from "../../components/ui";
import { useToast } from "../../components/Toast";

interface Role { id: string; code: string; name: string; description: string; departmentScoped: boolean; privileged: boolean; permissions: string[] }
interface Permission { key: string; module: string; description: string; sensitive: boolean }

export function RolesPage() {
  const { can } = useAuth();
  const qc = useQueryClient();
  const toast = useToast();
  const roles = useQuery({ queryKey: ["roles"], queryFn: () => get<Role[]>("/api/v1/roles") });
  const perms = useQuery({ queryKey: ["permissions"], queryFn: () => get<Permission[]>("/api/v1/roles/permissions") });
  const [editing, setEditing] = useState<Role | null>(null);
  const [selected, setSelected] = useState<Set<string>>(new Set());
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  if (roles.isLoading || perms.isLoading) return <Spinner />;
  const modules = [...new Set((perms.data ?? []).map((p) => p.module))];
  return (
    <>
      <PageHeader title="Roles & permissions" description="Role is not sufficient on its own: the server also checks department, ownership and assignment on every action." />
      <ErrorBox error={roles.error ?? perms.error} />
      <div className="grid-2">
        {roles.data?.map((r) => (
          <Card key={r.id} title={<div className="row"><h3>{r.name}</h3>{r.privileged && <Badge tone="warning">Privileged</Badge>}{r.departmentScoped && <Badge tone="info">Department scoped</Badge>}</div>}
                actions={can("roles.manage") && r.code !== "SUPER_ADMIN" && <Button size="sm" onClick={() => { setEditing(r); setSelected(new Set(r.permissions)); setError(null); }}>Edit permissions</Button>}>
            <p className="muted">{r.description}</p>
            <p className="subtle" style={{ marginTop: 8 }}>{r.permissions.length} permissions · <code>{r.code}</code></p>
          </Card>
        ))}
      </div>
      <Dialog title={`Permissions — ${editing?.name ?? ""}`} open={!!editing} onClose={() => setEditing(null)} wide footer={
        <>
          <Button onClick={() => setEditing(null)}>Cancel</Button>
          <Button variant="primary" loading={busy} onClick={async () => {
            setBusy(true);
            try {
              await put(`/api/v1/roles/${editing!.id}/permissions`, [...selected]);
              qc.invalidateQueries({ queryKey: ["roles"] });
              toast("success", "Permissions updated");
              setEditing(null);
            } catch (e) {
              setError(e);
            } finally {
              setBusy(false);
            }
          }}>Save</Button>
        </>
      }>
        <div className="stack">
          <ErrorBox error={error} />
          {modules.map((m) => (
            <fieldset key={m} style={{ border: "1px solid var(--border)", borderRadius: 8, padding: 12 }}>
              <legend style={{ fontWeight: 600, padding: "0 6px" }}>{m}</legend>
              <div className="grid-2">
                {perms.data!.filter((p) => p.module === m).map((p) => (
                  <label key={p.key} className="checkbox">
                    <input type="checkbox" checked={selected.has(p.key)} onChange={(e) => {
                      const s = new Set(selected);
                      if (e.target.checked) s.add(p.key); else s.delete(p.key);
                      setSelected(s);
                    }} />
                    <span>{p.description} {p.sensitive && <Badge tone="danger">sensitive</Badge>}<br /><code className="subtle">{p.key}</code></span>
                  </label>
                ))}
              </div>
            </fieldset>
          ))}
        </div>
      </Dialog>
    </>
  );
}
