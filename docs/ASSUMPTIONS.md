# Assumptions and institutional defaults

Policies the owner has not yet confirmed (PLAN.md section 16). Each is configurable — under **Administration → Policy settings**
or **Approval templates** — unless noted. Resolve each before its workflow goes live.

| Area | Default used | Where to change |
|---|---|---|
| Timezone / currency | Asia/Kolkata, INR | College profile |
| Academic structure | Semesters (odd Jul–Dec, even Jan–May); demo has CSE, ECE, MECH, MBA + administrative departments | College setup |
| Attendance eligibility | 75% minimum; alerts below 80% | `attendance.min_percent`, `attendance.shortage_alert_percent` |
| Attendance denominator | Excused absences excluded from the denominator; cancelled sessions never counted | `attendance.excused_in_denominator` |
| Attendance lock | 48 hours after the session; later changes need an approved correction | `attendance.lock_hours` |
| Leave | HOD approves; principal also approves leave longer than 5 days | LEAVE template, `leave.principal_threshold_days` |
| Coverage | Elective leave needs all classes covered before final approval; emergency leave may be approved uncovered with a warning | `leave.require_coverage_elective` |
| Substitute load | Max 6 sessions/day including substitutions; offers expire after 12 hours | `coverage.*` |
| Purchases / reimbursements | HOD → Finance → Principal at or above 50,000 | PURCHASE / REIMBURSEMENT templates |
| Student permission | Adviser; HOD as well when longer than 2 days | STUDENT_LEAVE template |
| Appointments | Pending requests reserve the slot for 60 minutes; recurring series limited to 26 occurrences | `appointments.*` |
| Appointment details | Meetings the host (or their assistant) schedules on the host's own calendar are confirmed immediately; requests from others need acceptance. Blocking time does not cancel existing bookings, the host is notified of clashes instead. Declining a host's counter-proposal to a pending request withdraws the request; declining a proposal to move an accepted meeting keeps the original time. A reschedule resets invited participants' responses. Host-only notes are visible to the host and the note's author, not to assistants. College-wide holidays remove slots | Code rules |
| Library | 14-day loans, 4 concurrent, fine 2/day, 2 renewals | `library.*` |
| Exams | 40% pass mark by default; grading rules are versioned per exam | `exams.pass_percent`, grade rule versions |
| Self-approval | Never allowed. If nobody except the requester can decide a stage, it is re-routed to the escalation role (default Principal) and recorded in the history | Code rule |
| DEPARTMENT stages on requests without a department | Skipped (recorded as SKIPPED) | Code rule |
| Escalation | Alerts the escalation role and reminds approvers; never approves | Code rule |
| Delegation | At most 90 days, scoped (all approvals, appointments, or one request type), revocable | Code rule |
| Passwords | At least 10 characters with letters and digits; 5 failures in 15 minutes lock sign-in for that window | `app.security.*` |
| Sessions | 30 minutes idle; password change or suspension ends existing sessions | `SESSION_TIMEOUT` |
| Payroll, privacy, retention | Not production-ready until verified for the institution's jurisdiction | Owner decision |
