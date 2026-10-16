import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "react-router";
import { get, post } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { localToIso } from "../../components/Form";
import { Button, Card, ConfirmButton, Details, PageHeader, StatusBadge } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDateTime } from "../../lib/format";

interface DelegationView { id: string; delegatorId: string; delegatorName: string; delegateId: string; delegateName: string; scope: string; validFrom: string; validTo: string; reason: string | null; revokedAt: string | null; active: boolean }

export function ProfilePage() {
  const { me, logout } = useAuth();
  const toast = useToast();
  const navigate = useNavigate();
  const qc = useQueryClient();
  const [pw, setPw] = useState(false);
  const [delegating, setDelegating] = useState(false);
  const [theme, setTheme] = useState(() => {
    try { return localStorage.getItem("theme") ?? "system"; } catch { return "system"; }
  });
  const delegations = useQuery({ queryKey: ["delegations"], queryFn: () => get<DelegationView[]>("/api/v1/delegations") });
  if (!me) return null;
  const applyTheme = (t: string) => {
    setTheme(t);
    try { localStorage.setItem("theme", t); } catch { /* storage unavailable */ }
    if (t === "system") document.documentElement.removeAttribute("data-theme");
    else document.documentElement.setAttribute("data-theme", t);
  };
  return (
    <>
      <PageHeader title="Profile & settings" actions={<Button onClick={() => setPw(true)}>Change password</Button>} />
      <div className="stack-lg">
        <div className="grid-2">
          <Card title="Account">
            <Details items={[
              ["Name", me.displayName], ["Email", <>{me.email} {me.emailVerified ? <StatusBadge status="VERIFIED" /> : <Button size="sm" onClick={async () => { await post("/api/v1/auth/verify-email/send"); toast("success", "Verification email sent"); }}>Verify</Button>}</>],
              ["Phone", me.phone], ["Roles", me.roles.map((r) => r.name + (r.departmentName ? ` (${r.departmentName})` : "")).join(", ")],
              ["Timezone", me.timezone ?? me.institutionTimezone],
            ]} />
          </Card>
          <Card title="Appearance">
            <div className="row">
              {["system", "light", "dark"].map((t) => (
                <label key={t} className="checkbox"><input type="radio" name="theme" checked={theme === t} onChange={() => applyTheme(t)} /> {t[0].toUpperCase() + t.slice(1)}</label>
              ))}
            </div>
          </Card>
        </div>
        <Card title="Delegations" actions={<Button size="sm" variant="primary" onClick={() => setDelegating(true)}>Delegate my authority</Button>} bodyless>
          <DataTable rows={delegations.data} loading={delegations.isLoading} error={delegations.error} rowKey={(d) => d.id} caption="Delegations" columns={[
            { key: "from", header: "From", render: (d) => d.delegatorName },
            { key: "to", header: "To", render: (d) => d.delegateName },
            { key: "scope", header: "Scope", render: (d) => d.scope },
            { key: "window", header: "Valid", render: (d) => `${fmtDateTime(d.validFrom)} → ${fmtDateTime(d.validTo)}` },
            { key: "status", header: "Status", render: (d) => <StatusBadge status={d.revokedAt ? "REVOKED" : d.active ? "ACTIVE" : "EXPIRED"} /> },
            { key: "x", header: "", render: (d) => !d.revokedAt && d.delegatorId === me.id && (
                <ConfirmButton size="sm" label="Revoke" variant="danger" title="Revoke delegation?" confirmLabel="Revoke"
                               onConfirm={async () => { await post(`/api/v1/delegations/${d.id}/revoke`); qc.invalidateQueries({ queryKey: ["delegations"] }); }} />) },
          ]} />
        </Card>
      </div>
      <FormDialog title="Change password" open={pw} onClose={() => setPw(false)} submitLabel="Change password"
                  intro={<p className="subtle">You will be signed out and need to sign in with the new password.</p>}
                  fields={[{ name: "currentPassword", label: "Current password", type: "password", required: true, span: 2 },
                    { name: "newPassword", label: "New password", type: "password", required: true, hint: "10+ characters with letters and digits", span: 2 }]}
                  onSubmit={async (v) => {
                    await post("/api/v1/auth/password", v);
                    toast("success", "Password changed. Please sign in again.");
                    await logout();
                    navigate("/login");
                  }} />
      <FormDialog title="Delegate authority" open={delegating} onClose={() => setDelegating(false)}
                  intro={<p className="subtle">The delegate can act on your behalf within the scope until the end time. Every action records both of you. Delegates can never approve their own requests.</p>}
                  fields={[
                    { name: "delegateId", label: "Delegate", type: "user", required: true, span: 2 },
                    { name: "scope", label: "Scope", type: "select", required: true, options: [{ value: "APPROVALS", label: "All approvals" }, { value: "APPOINTMENTS", label: "Appointment calendar" }, { value: "LEAVE", label: "Leave approvals only" }] },
                    { name: "validFrom", label: "From", type: "datetime", required: true },
                    { name: "validTo", label: "Until", type: "datetime", required: true },
                    { name: "reason", label: "Reason", span: 2 },
                  ]}
                  onSubmit={async (v) => {
                    await post("/api/v1/delegations", { delegatorId: me.id, delegateId: v.delegateId, scope: v.scope, validFrom: localToIso(v.validFrom), validTo: localToIso(v.validTo), reason: v.reason });
                    qc.invalidateQueries({ queryKey: ["delegations"] });
                    toast("success", "Delegation created");
                  }} />
    </>
  );
}
