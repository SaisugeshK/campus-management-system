import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useParams } from "react-router";
import { del, get, post, put } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { CrudPage } from "../../components/CrudPage";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Button, Card, ConfirmButton, Details, ErrorBox, PageHeader, Spinner, StatusBadge } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtDateTime } from "../../lib/format";

interface UserSummary {
  id: string; email: string; displayName: string; phone: string | null; status: string;
  emailVerified: boolean; lastLoginAt: string | null; createdAt: string;
}
interface Assignment {
  id: string; roleCode: string; roleName: string; departmentId: string | null; departmentName: string | null;
  validFrom: string; validTo: string | null; revokedAt: string | null; effective: boolean;
}
interface UserDetail { user: UserSummary; mfaRequired: boolean; suspendedReason: string | null; assignments: Assignment[]; version: number }
interface Role { id: string; code: string; name: string; departmentScoped: boolean; privileged: boolean }

const roleOptions = { endpoint: "/api/v1/roles", value: "code", label: "name" };
const deptOptions = { endpoint: "/api/v1/departments", label: "name" };

export function UsersPage() {
  return (
    <CrudPage<UserSummary> config={{
      title: "Users", description: "Accounts for staff, students, guardians and administrators.",
      endpoint: "/api/v1/users", paged: true, search: true, defaultSort: "displayName,asc",
      createPerm: "users.manage", createLabel: "Invite user",
      detailPath: (u) => `/admin/users/${u.id}`,
      filters: [{ name: "status", label: "Status", type: "select", options: ["INVITED", "ACTIVE", "SUSPENDED", "DEACTIVATED"] }],
      columns: [
        { key: "displayName", header: "Name", sortable: true, render: (u) => <strong>{u.displayName}</strong> },
        { key: "email", header: "Email", sortable: true },
        { key: "status", header: "Status", render: (u) => <StatusBadge status={u.status} /> },
        { key: "lastLoginAt", header: "Last sign-in", sortable: true, render: (u) => fmtDateTime(u.lastLoginAt) },
      ],
      fields: [
        { name: "displayName", label: "Full name", required: true },
        { name: "email", label: "Email", type: "email", required: true },
        { name: "phone", label: "Phone" },
        { name: "roleCode", label: "Initial role", type: "select", optionsFrom: roleOptions },
        { name: "departmentId", label: "Department (for department roles)", type: "select", optionsFrom: deptOptions },
        { name: "sendInvitation", label: "Send invitation email now", type: "checkbox" },
      ],
      defaultValues: { sendInvitation: true },
    }} />
  );
}

export function UserDetailPage() {
  const { id } = useParams();
  const { can } = useAuth();
  const qc = useQueryClient();
  const toast = useToast();
  const [assigning, setAssigning] = useState(false);
  const [editing, setEditing] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const q = useQuery({ queryKey: ["user", id], queryFn: () => get<UserDetail>(`/api/v1/users/${id}`) });
  const roles = useQuery({ queryKey: ["roles"], queryFn: () => get<Role[]>("/api/v1/roles") });
  if (q.isLoading) return <Spinner />;
  if (!q.data) return <ErrorBox error={q.error} />;
  const d = q.data;
  const set = (data: UserDetail) => qc.setQueryData(["user", id], data);
  const run = async (fn: () => Promise<UserDetail | void>, ok: string) => {
    setError(null);
    try {
      const r = await fn();
      if (r) set(r);
      toast("success", ok);
    } catch (e) {
      setError(e);
      throw e;
    }
  };
  return (
    <>
      <PageHeader title={d.user.displayName} crumbs={<Link to="/admin/users">Users</Link>} description={<>{d.user.email} · <StatusBadge status={d.user.status} /></>}
                  actions={
                    <>
                      {can("users.manage") && <Button onClick={() => setEditing(true)}>Edit</Button>}
                      {can("users.manage") && d.user.status === "INVITED" && <Button onClick={() => run(() => post(`/api/v1/users/${id}/invite`), "Invitation sent")}>Resend invitation</Button>}
                      {can("users.suspend") && d.user.status !== "SUSPENDED" && (
                        <ConfirmButton label="Suspend" variant="danger" title="Suspend account?" requireReason confirmLabel="Suspend"
                                       message="The user is signed out immediately and cannot sign in until reactivated."
                                       onConfirm={(reason) => run(() => post<UserDetail>(`/api/v1/users/${id}/suspend`, { reason }), "Account suspended")} />
                      )}
                      {can("users.suspend") && d.user.status === "SUSPENDED" && <Button onClick={() => run(() => post<UserDetail>(`/api/v1/users/${id}/reactivate`), "Reactivated")}>Reactivate</Button>}
                    </>
                  } />
      <div className="stack-lg">
        <ErrorBox error={error} />
        <Card title="Account">
          <Details items={[
            ["Phone", d.user.phone], ["Email verified", d.user.emailVerified ? "Yes" : "No"],
            ["Two-step sign-in (email code)", d.mfaRequired ? "Required" : "Off"],
            ["Last sign-in", fmtDateTime(d.user.lastLoginAt)], ["Created", fmtDateTime(d.user.createdAt)],
            ...(d.suspendedReason ? [["Suspension reason", d.suspendedReason] as [string, string]] : []),
          ]} />
        </Card>
        <Card title="Roles" actions={can("roles.assign") && <Button size="sm" variant="primary" onClick={() => setAssigning(true)}>Assign role</Button>} bodyless>
          <DataTable rows={d.assignments} rowKey={(a) => a.id} caption="Role assignments" columns={[
            { key: "role", header: "Role", render: (a) => <strong>{a.roleName}</strong> },
            { key: "dept", header: "Department", render: (a) => a.departmentName ?? "College-wide" },
            { key: "from", header: "From", render: (a) => fmtDate(a.validFrom) },
            { key: "to", header: "Until", render: (a) => a.validTo ? fmtDate(a.validTo) : "—" },
            { key: "eff", header: "Status", render: (a) => <StatusBadge status={a.effective ? "ACTIVE" : "SCHEDULED"} /> },
            { key: "x", header: "", render: (a) => can("roles.assign") && (
                <ConfirmButton size="sm" label="Revoke" title={`Revoke ${a.roleName}?`} variant="danger" confirmLabel="Revoke"
                               onConfirm={() => run(() => del<UserDetail>(`/api/v1/users/${id}/roles/${a.id}`), "Role revoked")} />) },
          ]} />
        </Card>
      </div>
      <FormDialog title="Assign role" open={assigning} onClose={() => setAssigning(false)}
                  intro={<p className="subtle">Privileged roles (admin, principal, accounts, exams) need the privileged assignment permission.</p>}
                  fields={[
                    { name: "roleCode", label: "Role", type: "select", required: true, options: (roles.data ?? []).map((r) => ({ value: r.code, label: r.name + (r.privileged ? " (privileged)" : "") })) },
                    { name: "departmentId", label: "Department", type: "select", optionsFrom: deptOptions,
                      hidden: (v) => !roles.data?.find((r) => r.code === v.roleCode)?.departmentScoped },
                    { name: "validFrom", label: "Effective from", type: "date" },
                    { name: "validTo", label: "Effective until", type: "date" },
                  ]}
                  onSubmit={async (v) => { set(await post<UserDetail>(`/api/v1/users/${id}/roles`, v)); toast("success", "Role assigned"); }} />
      <FormDialog title="Edit account" open={editing} onClose={() => setEditing(false)}
                  fields={[
                    { name: "displayName", label: "Full name", required: true },
                    { name: "phone", label: "Phone" },
                    { name: "mfaRequired", label: "Require email code at sign-in", type: "checkbox" },
                  ]}
                  initial={{ displayName: d.user.displayName, phone: d.user.phone, mfaRequired: d.mfaRequired }}
                  onSubmit={async (v) => { set(await put<UserDetail>(`/api/v1/users/${id}`, { ...v, version: d.version })); toast("success", "Saved"); }} />
    </>
  );
}
