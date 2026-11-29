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
import { AppointmentDetailPage, AppointmentsPage, BookAppointmentPage, ManageCalendarPage } from "../features/appointments/AppointmentPages";
import { AttendanceSheetPage, MyAttendancePage, MyCorrectionsPage, MySchedulePage, OfferingsPage, StaffAttendancePage, SubjectsPage, SwapsPage, TimetablePage } from "../features/teaching/TeachingPages";
import { CoverageBoardPage, LeaveDetailPage, MyLeavePage, MySubstitutionsPage } from "../features/leave/LeavePages";
import {
  AdmissionDetailPage, AdmissionsPage, AdviseesPage, ClearanceTasksPage, MyChildrenPage, MyStaffRecordPage, MyStudentRecordPage,
  RecruitmentPage, StaffDetailPage, StaffPage, StudentDetailPage, StudentsPage,
} from "../features/people/PeoplePages";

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
  // Phase 2
  { path: "admissions", element: <AdmissionsPage /> },
  { path: "admissions/:id", element: <AdmissionDetailPage /> },
  { path: "students", element: <StudentsPage /> },
  { path: "students/:id", element: <StudentDetailPage /> },
  { path: "me/student", element: <MyStudentRecordPage /> },
  { path: "me/children", element: <MyChildrenPage /> },
  { path: "me/staff", element: <MyStaffRecordPage /> },
  { path: "advisees", element: <AdviseesPage /> },
  { path: "staff", element: <StaffPage /> },
  { path: "staff/:id", element: <StaffDetailPage /> },
  { path: "staff-clearance", element: <ClearanceTasksPage /> },
  { path: "recruitment", element: <RecruitmentPage /> },
  { path: "academics/subjects", element: <SubjectsPage /> },
  { path: "academics/offerings", element: <OfferingsPage /> },
  { path: "timetables", element: <TimetablePage /> },
  { path: "classes", element: <MySchedulePage /> },
  { path: "timetable/swaps", element: <SwapsPage /> },
  { path: "attendance/sessions/:id", element: <AttendanceSheetPage /> },
  { path: "attendance/corrections", element: <MyCorrectionsPage /> },
  { path: "attendance/me", element: <MyAttendancePage /> },
  { path: "staff-attendance", element: <StaffAttendancePage /> },
  { path: "leave", element: <MyLeavePage /> },
  { path: "leave/:id", element: <LeaveDetailPage /> },
  { path: "coverage", element: <CoverageBoardPage /> },
  { path: "substitutions", element: <MySubstitutionsPage /> },
  { path: "appointments", element: <AppointmentsPage /> },
  { path: "appointments/book", element: <BookAppointmentPage /> },
  { path: "appointments/calendar", element: <ManageCalendarPage /> },
  { path: "appointments/:id", element: <AppointmentDetailPage /> },
];
