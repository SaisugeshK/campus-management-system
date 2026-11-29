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
    title: "My college",
    items: [
      { label: "My classes", to: "/classes", link: "staffId" },
      { label: "Substitutions", to: "/substitutions", link: "staffId" },
      { label: "My advisees", to: "/advisees", link: "staffId" },
      { label: "My staff record", to: "/me/staff", link: "staffId" },
      { label: "My record", to: "/me/student", link: "studentId" },
      { label: "My attendance", to: "/attendance/me", link: "studentId" },
      { label: "My children", to: "/me/children", link: "children" },
      { label: "Leave", to: "/leave", perm: ["leave.request"] },
      { label: "Appointments", to: "/appointments", perm: ["appointments.book", "appointments.host"] },
      { label: "Manage calendar", to: "/appointments/calendar", perm: ["appointments.host"] },
      { label: "Attendance corrections", to: "/attendance/corrections", perm: ["attendance.mark"] },
    ],
  },
  {
    title: "Academics",
    items: [
      { label: "Timetables", to: "/timetables", perm: ["timetable.view", "timetable.manage"] },
      { label: "Class allocations", to: "/academics/offerings", perm: ["timetable.manage"] },
      { label: "Subjects", to: "/academics/subjects", perm: ["timetable.view", "timetable.manage"] },
      { label: "Leave & coverage", to: "/coverage", perm: ["coverage.manage", "leave.approve"] },
    ],
  },
  {
    title: "People",
    items: [
      { label: "Admissions", to: "/admissions", perm: ["admissions.view"] },
      { label: "Students", to: "/students", perm: ["students.view"] },
      { label: "Staff", to: "/staff", perm: ["staff.view"] },
      { label: "Recruitment", to: "/recruitment", perm: ["staff.recruitment"] },
      { label: "Staff attendance", to: "/staff-attendance", perm: ["attendance.staff_manage"] },
      { label: "Clearance tasks", to: "/staff-clearance", perm: ["staff.manage", "library.manage", "fees.manage", "assets.manage"] },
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
