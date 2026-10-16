import type { RouteObject } from "react-router";
import { DashboardPage } from "../features/dashboard/DashboardPage";
import { NotificationsPage } from "../features/notifications/NotificationsPage";
import { MyRequestsPage } from "../features/requests/MyRequestsPage";
import { RequestDetailPage } from "../features/requests/RequestDetailPage";
import { ApprovalsInboxPage } from "../features/requests/ApprovalsInboxPage";
import { UsersPage, UserDetailPage } from "../features/admin/UsersPages";
import { RolesPage } from "../features/admin/RolesPage";
import { WorkflowsPage } from "../features/admin/WorkflowsPage";
import { SettingsPage, AuditPage, MailboxPage } from "../features/admin/AdminPages";
import { CollegePage, DepartmentsPage, CalendarPage, ProgramsPage, RoomsPage } from "../features/setup/SetupPages";
import { ProfilePage } from "../features/profile/ProfilePage";
import { SearchPage } from "../features/misc/SearchPage";

export const routes: RouteObject[] = [
  { index: true, element: <DashboardPage /> },
  { path: "notifications", element: <NotificationsPage /> },
  { path: "requests", element: <MyRequestsPage /> },
  { path: "requests/:id", element: <RequestDetailPage /> },
  { path: "approvals", element: <ApprovalsInboxPage /> },
  { path: "approvals/:id", element: <RequestDetailPage /> },
  { path: "admin/users", element: <UsersPage /> },
  { path: "admin/users/:id", element: <UserDetailPage /> },
  { path: "admin/roles", element: <RolesPage /> },
  { path: "admin/workflows", element: <WorkflowsPage /> },
  { path: "admin/settings", element: <SettingsPage /> },
  { path: "admin/audit", element: <AuditPage /> },
  { path: "admin/mailbox", element: <MailboxPage /> },
  { path: "setup/college", element: <CollegePage /> },
  { path: "setup/departments", element: <DepartmentsPage /> },
  { path: "setup/calendar", element: <CalendarPage /> },
  { path: "setup/programs", element: <ProgramsPage /> },
  { path: "setup/rooms", element: <RoomsPage /> },
  { path: "profile", element: <ProfilePage /> },
  { path: "search", element: <SearchPage /> },
];
