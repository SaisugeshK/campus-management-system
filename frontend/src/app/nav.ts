// Sidebar navigation. Items are shown when the user holds any listed permission or role; the server still enforces access.
export interface NavItem {
  label: string;
  to: string;
  perm?: string[];
  roles?: string[];
  link?: string; // requires a profile link (e.g. studentId)
}

export interface NavSection {
  title: string;
  items: NavItem[];
}

export const NAV: NavSection[] = [
  {
    title: "General",
    items: [
      { label: "Dashboard", to: "/" },
      { label: "Notifications", to: "/notifications" },
      { label: "My requests", to: "/requests" },
      { label: "Approvals", to: "/approvals", perm: ["approvals.decide"] },
    ],
  },
  {
    title: "Administration",
    items: [
      { label: "Users", to: "/admin/users", perm: ["users.view"] },
      { label: "Roles & permissions", to: "/admin/roles", perm: ["roles.view"] },
      { label: "Approval templates", to: "/admin/workflows", perm: ["approvals.templates"] },
      { label: "Policy settings", to: "/admin/settings", perm: ["settings.manage"] },
      { label: "Audit log", to: "/admin/audit", perm: ["audit.view"] },
      { label: "Demo mailbox", to: "/admin/mailbox", perm: ["settings.manage"] },
    ],
  },
  {
    title: "College setup",
    items: [
      { label: "College profile", to: "/setup/college", perm: ["college.manage"] },
      { label: "Departments", to: "/setup/departments" },
      { label: "Academic calendar", to: "/setup/calendar" },
      { label: "Programs & batches", to: "/setup/programs", perm: ["college.manage"] },
      { label: "Rooms", to: "/setup/rooms", perm: ["college.manage"] },
    ],
  },
];
