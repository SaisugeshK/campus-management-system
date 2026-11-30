// Sidebar navigation. Items are shown when the user holds any listed permission or role; the server still enforces access.
import {
  Award, BadgeIndianRupee, CreditCard, FileCheck2, FileSpreadsheet, GraduationCap as Grad, Library, NotebookPen, Ticket,
  Activity, BookOpen, Bell, BriefcaseBusiness, Building2, CalendarCheck, CalendarClock, CalendarDays, CalendarRange,
  ClipboardCheck, ClipboardList, DoorOpen, FileClock, FileSearch, FileStack, GitBranch, GraduationCap, Inbox,
  LayoutDashboard, Layers, ListChecks, Mail, Megaphone, Medal, PartyPopper, HeartHandshake, FileBadge, FlaskConical, Handshake, MessageSquareText, Stamp, FileUp, CalendarSync, FileDown, Bus, DoorClosed, Trophy, BookMarked, BedDouble, Wallet, ShoppingCart, Package, LifeBuoy, ShieldAlert, Search as SearchIcon, Gavel, BadgeCheck, IdCard, DoorOpen as GateIcon, GraduationCap as AlumniIcon, Repeat2, School, ScrollText, Settings2, ShieldCheck, Sparkles, UserCog,
  UserRound, UserRoundCheck, Users, UsersRound, Workflow, type LucideIcon,
} from "lucide-react";

export interface NavItem {
  label: string;
  to: string;
  icon: LucideIcon;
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
      { label: "Dashboard", to: "/", icon: LayoutDashboard },
      { label: "Notifications", to: "/notifications", icon: Bell },
      { label: "My requests", to: "/requests", icon: FileStack },
      { label: "Approvals", to: "/approvals", icon: Inbox, perm: ["approvals.decide"] },
      // Phase 4 (Track A)
      { label: "Circulars & news", to: "/posts", icon: Megaphone },
      { label: "Events & trips", to: "/events", icon: PartyPopper },
      { label: "Achievements", to: "/achievements", icon: Medal },
      // Phase 4 (Track B)
      { label: "Rooms & resources", to: "/resources", icon: DoorClosed, perm: ["resources.book", "resources.manage"] },
      { label: "Library", to: "/library", icon: BookMarked, perm: ["library.borrow", "library.manage"] },
      { label: "Clubs & activities", to: "/activities", icon: Trophy, perm: ["activities.participate", "activities.manage"] },
      { label: "My transport", to: "/transport/me", icon: Bus, perm: ["transport.view"] },
      { label: "My trips", to: "/transport/driver", icon: Bus, perm: ["transport.drive"] },
      { label: "Transport", to: "/transport", icon: Bus, perm: ["transport.manage"] },
      // Phase 5 (Track B)
      { label: "Help desk", to: "/services/tickets", icon: LifeBuoy },
      { label: "Grievances", to: "/services/grievances", icon: ShieldAlert },
      { label: "Lost & found", to: "/services/lost-found", icon: SearchIcon },
      { label: "Gate passes", to: "/gate-passes", icon: GateIcon, link: "studentId" },
      { label: "Gate passes", to: "/gate-passes", icon: GateIcon, perm: ["gatepass.approve", "visitors.manage"] },
      { label: "Visitors", to: "/visitors", icon: IdCard, link: "staffId" },
      { label: "Visitors", to: "/visitors", icon: IdCard, perm: ["visitors.manage", "hostel.manage"] },
      { label: "My hostel", to: "/hostel/me", icon: BedDouble, link: "studentId" },
      { label: "Clearance", to: "/services/clearance", icon: BadgeCheck, link: "studentId" },
      { label: "My record (discipline)", to: "/services/discipline/me", icon: Gavel, link: "studentId" },
      { label: "My payslips", to: "/payslips", icon: Wallet, link: "staffId" },
      { label: "Purchasing", to: "/procurement", icon: ShoppingCart, perm: ["procurement.request", "procurement.manage", "expenses.manage"] },
      { label: "Alumni", to: "/alumni", icon: AlumniIcon },
    ],
  },
  {
    title: "My college",
    items: [
      { label: "My classes", to: "/classes", icon: CalendarDays, link: "staffId" },
      { label: "Substitutions", to: "/substitutions", icon: Repeat2, link: "staffId" },
      { label: "My advisees", to: "/advisees", icon: UsersRound, link: "staffId" },
      { label: "My staff record", to: "/me/staff", icon: UserRound, link: "staffId" },
      { label: "My record", to: "/me/student", icon: UserRound, link: "studentId" },
      { label: "My attendance", to: "/attendance/me", icon: Activity, link: "studentId" },
      { label: "My children", to: "/me/children", icon: UsersRound, link: "children" },
      { label: "Leave", to: "/leave", icon: CalendarRange, perm: ["leave.request"] },
      { label: "Appointments", to: "/appointments", icon: CalendarClock, perm: ["appointments.book", "appointments.host"] },
      { label: "Manage calendar", to: "/appointments/calendar", icon: CalendarCheck, perm: ["appointments.host"] },
      { label: "Attendance corrections", to: "/attendance/corrections", icon: FileClock, perm: ["attendance.mark"] },
    ],
  },
  {
    title: "Learning",
    items: [
      { label: "My courses", to: "/courses", icon: Library, link: "staffId" },
      { label: "My courses", to: "/courses", icon: Library, link: "studentId" },
      { label: "Registration", to: "/registration", icon: NotebookPen, link: "studentId" },
      // Phase 5 (Track A)
      { label: "My adviser", to: "/mentoring/me", icon: HeartHandshake, link: "studentId" },
      { label: "My certificates", to: "/certificates", icon: FileBadge, link: "studentId" },
      { label: "Placements", to: "/placements", icon: Handshake, link: "studentId" },
      { label: "Feedback", to: "/surveys", icon: MessageSquareText, link: "studentId" },
      { label: "Hall tickets", to: "/hall-tickets", icon: Ticket, link: "studentId" },
      { label: "My results", to: "/results", icon: Grad, link: "studentId" },
      { label: "Marks", to: "/marks", icon: FileSpreadsheet, perm: ["marks.enter", "marks.moderate"] },
      { label: "Registrations", to: "/registrations", icon: NotebookPen, link: "staffId" },
      { label: "Exams", to: "/exams", icon: FileCheck2, perm: ["exams.manage", "marks.publish"] },
      { label: "Curricula", to: "/curricula", icon: ScrollText, perm: ["curriculum.view", "curriculum.propose", "curriculum.approve"] },
      // Phase 5 (Track A)
      { label: "Mentoring", to: "/mentoring", icon: HeartHandshake, link: "staffId" },
      { label: "Research", to: "/research", icon: FlaskConical, perm: ["research.submit", "research.manage"] },
      { label: "Feedback & surveys", to: "/surveys", icon: MessageSquareText, link: "staffId" },
      { label: "Feedback & surveys", to: "/surveys", icon: MessageSquareText, perm: ["surveys.manage", "quality.results"] },
      { label: "Certificate requests", to: "/certificates/requests", icon: Stamp, perm: ["certificates.issue"] },
      { label: "Placements", to: "/placements", icon: Handshake, perm: ["placements.manage"] },
      { label: "Accreditation", to: "/accreditation", icon: FileBadge, perm: ["accreditation.manage"] },
    ],
  },
  {
    title: "Finance",
    items: [
      { label: "My fees", to: "/fees/me", icon: BadgeIndianRupee, link: "studentId" },
      { label: "Scholarships", to: "/scholarships", icon: Award, link: "studentId" },
      { label: "Fees", to: "/fees", icon: BadgeIndianRupee, perm: ["fees.manage"] },
      { label: "Payments", to: "/payments", icon: CreditCard, perm: ["fees.manage", "finance.reconcile"] },
      { label: "Scholarships", to: "/scholarships", icon: Award, perm: ["scholarships.review"] },
    ],
  },
  {
    title: "Academics",
    items: [
      { label: "Timetables", to: "/timetables", icon: Layers, perm: ["timetable.view", "timetable.manage"] },
      { label: "Class allocations", to: "/academics/offerings", icon: GitBranch, perm: ["timetable.manage"] },
      { label: "Subjects", to: "/academics/subjects", icon: BookOpen, perm: ["timetable.view", "timetable.manage"] },
      { label: "Leave & coverage", to: "/coverage", icon: ClipboardCheck, perm: ["coverage.manage", "leave.approve"] },
    ],
  },
  {
    title: "People",
    items: [
      { label: "Admissions", to: "/admissions", icon: Sparkles, perm: ["admissions.view"] },
      { label: "Students", to: "/students", icon: GraduationCap, perm: ["students.view"] },
      { label: "Staff", to: "/staff", icon: Users, perm: ["staff.view"] },
      { label: "Recruitment", to: "/recruitment", icon: BriefcaseBusiness, perm: ["staff.recruitment"] },
      { label: "Staff attendance", to: "/staff-attendance", icon: UserRoundCheck, perm: ["attendance.staff_manage"] },
      { label: "Clearance tasks", to: "/staff-clearance", icon: ListChecks, perm: ["staff.manage", "library.manage", "fees.manage", "assets.manage"] },
    ],
  },
  {
    title: "Administration",
    items: [
      { label: "Users", to: "/admin/users", icon: UserCog, perm: ["users.view"] },
      { label: "Roles & permissions", to: "/admin/roles", icon: ShieldCheck, perm: ["roles.view"] },
      { label: "Approval templates", to: "/admin/workflows", icon: Workflow, perm: ["approvals.templates"] },
      { label: "Policy settings", to: "/admin/settings", icon: Settings2, perm: ["settings.manage"] },
      { label: "Audit log", to: "/admin/audit", icon: FileSearch, perm: ["audit.view"] },
      // Phase 5 (Track B)
      { label: "Hostel", to: "/hostel", icon: BedDouble, perm: ["hostel.manage"] },
      { label: "Payroll", to: "/payroll", icon: Wallet, perm: ["payroll.view", "payroll.manage"] },
      { label: "Assets & stock", to: "/assets", icon: Package, perm: ["assets.manage"] },
      { label: "Discipline", to: "/services/discipline", icon: Gavel, perm: ["discipline.manage"] },
      { label: "Clearances", to: "/services/clearance", icon: BadgeCheck, perm: ["tickets.manage", "students.manage"] },
      // Phase 6
      { label: "Reports & exports", to: "/exports", icon: FileDown, perm: ["reports.export"] },
      { label: "Imports", to: "/admin/imports", icon: FileUp, perm: ["staff.manage", "admissions.enroll"] },
      { label: "Year rollover", to: "/admin/rollover", icon: CalendarSync, perm: ["students.promote"] },
      { label: "Demo mailbox", to: "/admin/mailbox", icon: Mail, perm: ["settings.manage"] },
    ],
  },
  {
    title: "College setup",
    items: [
      { label: "College profile", to: "/setup/college", icon: School, perm: ["college.manage"] },
      { label: "Departments", to: "/setup/departments", icon: Building2 },
      { label: "Academic calendar", to: "/setup/calendar", icon: ScrollText },
      { label: "Programs & batches", to: "/setup/programs", icon: ClipboardList, perm: ["college.manage"] },
      { label: "Rooms", to: "/setup/rooms", icon: DoorOpen, perm: ["college.manage"] },
    ],
  },
];
