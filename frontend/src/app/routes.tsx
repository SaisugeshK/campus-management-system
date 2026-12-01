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
import { CurriculaPage, CurriculumDetailPage } from "../features/curriculum/CurriculumPages";
import { AchievementDetailPage, AchievementReviewPage, AchievementsPage, PostDetailPage, PostsPage } from "../features/content/ContentPages";
import { EventDetailPage, EventsPage } from "../features/events/EventPages";
import { MenteePage, MenteesPage, MyMentoringPage } from "../features/mentoring/MentoringPages";
import { CertificateQueuePage, CertificateViewPage, MyCertificatesPage } from "../features/certificates/CertificatePages";
import { ResearchPage, ResearchProjectPage } from "../features/research/ResearchPages";
import { DrivePage, PlacementsPage } from "../features/placements/PlacementPages";
import { AccreditationPage, SurveyPage, SurveysPage } from "../features/quality/QualityPages";
import { ExportsPage, ImportsPage, RolloverPage } from "../features/dataops/DataOpsPages";
import { ResourcesPage } from "../features/resources/ResourcePages";
import { LibraryPage } from "../features/library/LibraryPages";
import { DriverPage, MyTransportPage, TransportAdminPage } from "../features/transport/TransportPages";
import { ActivitiesPage, ActivityEventPage } from "../features/activities/ActivityPages";
import { HostelAdminPage, MyHostelPage } from "../features/hostel/HostelPages";
import { PayrollPage, PayslipsPage } from "../features/payroll/PayrollPages";
import { AssetsPage, ProcurementPage, PurchaseRequestPage } from "../features/procurement/ProcurementPages";
import { ClearancePage, DisciplinePage, GrievancesPage, HelpdeskPage, LostFoundPage, TicketPage } from "../features/services/ServicesPages";
import { GatePassesPage, VisitorsPage } from "../features/visitors/VisitorPages";
import { AlumniPage } from "../features/alumni/AlumniPages";
import { AssignmentPage, CoursePage, CoursesPage } from "../features/learning/LearningPages";
import { MyRegistrationPage, RegistrationAdminPage } from "../features/registration/RegistrationPages";
import { ExamDetailPage, ExamsPage, HallTicketsPage, MarkSheetPage, MarksPage, MyResultsPage, RevaluationsPage } from "../features/exams/ExamPages";
import {
  FeePlanPage, FeesAdminPage, MyFeesPage, PaymentsPage, ReceiptPage, SandboxCheckoutPage, ScholarshipsPage, StudentFeesPage,
} from "../features/finance/FinancePages";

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
  // Phase 5 (Track B)
  { path: "hostel", element: <HostelAdminPage /> },
  { path: "hostel/me", element: <MyHostelPage /> },
  { path: "payroll", element: <PayrollPage /> },
  { path: "payslips", element: <PayslipsPage /> },
  { path: "procurement", element: <ProcurementPage /> },
  { path: "procurement/:id", element: <PurchaseRequestPage /> },
  { path: "assets", element: <AssetsPage /> },
  { path: "services/tickets", element: <HelpdeskPage /> },
  { path: "services/tickets/:id", element: <TicketPage /> },
  { path: "services/grievances", element: <GrievancesPage /> },
  { path: "services/lost-found", element: <LostFoundPage /> },
  { path: "services/discipline", element: <DisciplinePage /> },
  { path: "services/discipline/me", element: <DisciplinePage /> },
  { path: "services/clearance", element: <ClearancePage /> },
  { path: "visitors", element: <VisitorsPage /> },
  { path: "gate-passes", element: <GatePassesPage /> },
  { path: "alumni", element: <AlumniPage /> },
  // Phase 4 (Track B)
  { path: "resources", element: <ResourcesPage /> },
  { path: "library", element: <LibraryPage /> },
  { path: "transport", element: <TransportAdminPage /> },
  { path: "transport/me", element: <MyTransportPage /> },
  { path: "transport/driver", element: <DriverPage /> },
  { path: "activities", element: <ActivitiesPage /> },
  { path: "activities/:id", element: <ActivityEventPage /> },
  // Phase 6
  { path: "admin/imports", element: <ImportsPage /> },
  { path: "admin/rollover", element: <RolloverPage /> },
  { path: "exports", element: <ExportsPage /> },
  // Phase 5 (Track A)
  { path: "mentoring", element: <MenteesPage /> },
  { path: "mentoring/me", element: <MyMentoringPage /> },
  { path: "mentoring/students/:id", element: <MenteePage /> },
  { path: "certificates", element: <MyCertificatesPage /> },
  { path: "certificates/requests", element: <CertificateQueuePage /> },
  { path: "certificates/view/:id", element: <CertificateViewPage /> },
  { path: "research", element: <ResearchPage /> },
  { path: "research/:id", element: <ResearchProjectPage /> },
  { path: "placements", element: <PlacementsPage /> },
  { path: "placements/drives/:id", element: <DrivePage /> },
  { path: "surveys", element: <SurveysPage /> },
  { path: "surveys/:id", element: <SurveyPage /> },
  { path: "accreditation", element: <AccreditationPage /> },
  // Phase 4 (Track A)
  { path: "posts", element: <PostsPage /> },
  { path: "posts/:id", element: <PostDetailPage /> },
  { path: "achievements", element: <AchievementsPage /> },
  { path: "achievements/review", element: <AchievementReviewPage /> },
  { path: "achievements/:id", element: <AchievementDetailPage /> },
  { path: "events", element: <EventsPage /> },
  { path: "events/:id", element: <EventDetailPage /> },
  // Phase 3
  { path: "curricula", element: <CurriculaPage /> },
  { path: "curricula/:id", element: <CurriculumDetailPage /> },
  { path: "courses", element: <CoursesPage /> },
  { path: "courses/:id", element: <CoursePage /> },
  { path: "assignments/:id", element: <AssignmentPage /> },
  { path: "registration", element: <MyRegistrationPage /> },
  { path: "registrations", element: <RegistrationAdminPage /> },
  { path: "exams", element: <ExamsPage /> },
  { path: "exams/revaluations", element: <RevaluationsPage /> },
  { path: "exams/:id", element: <ExamDetailPage /> },
  { path: "marks", element: <MarksPage /> },
  { path: "marks/:paperId", element: <MarkSheetPage /> },
  { path: "results", element: <MyResultsPage /> },
  { path: "hall-tickets", element: <HallTicketsPage /> },
  { path: "fees", element: <FeesAdminPage /> },
  { path: "fees/me", element: <MyFeesPage /> },
  { path: "fees/students/:id", element: <StudentFeesPage /> },
  { path: "fees/plans/:id", element: <FeePlanPage /> },
  { path: "payments", element: <PaymentsPage /> },
  { path: "payments/sandbox/:ref", element: <SandboxCheckoutPage /> },
  { path: "receipts/:id", element: <ReceiptPage /> },
  { path: "scholarships", element: <ScholarshipsPage /> },
];
