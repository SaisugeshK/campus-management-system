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
| Curriculum | Proposals: HOD review, then principal approval. Approved versions never change; a batch keeps the version it was mapped to | CURRICULUM template |
| Registration | Cores are included automatically; one subject per elective group; credit limits per window; the adviser (or HOD) approves | Registration windows |
| Exam eligibility | Attendance below the exam's minimum (default: the attendance policy, 75%) makes a student not eligible for that paper; no recorded classes counts as eligible; overrides need a reason | Exam settings |
| Hall tickets and fees | Overdue fees show a warning on the hall ticket; set `exams.hall_ticket_requires_no_dues` to withhold tickets instead | Policy settings |
| Grading | Ten-point scale v1: O ≥ 90, A+ ≥ 80, A ≥ 70, B+ ≥ 60, B ≥ 50, C ≥ 40, F below; pass 40%; percentages rounded half-up to 2 decimals; internal exams do not earn credits | Grade rules (add new versions; never edit) |
| Moderation and corrections | The person who submitted marks cannot moderate them. After publication, corrections need exam officer and principal approval (MARK_REVISION) and create a new result version | MARK_REVISION template |
| Revaluation | Open for 7 days after publication (per exam), once per paper; fee 0 by default | `exams.revaluation_days`, `exams.revaluation_fee` |
| Payments | The demo uses a clearly labelled sandbox gateway; unfinished online attempts expire after 30 minutes; a late success callback still applies; overpayments become credit on account | `finance.payment_expiry_minutes`; gateway choice is an owner decision |
| Refunds and scholarships | Refunds: accounts review, then principal. Scholarships: finance recommends (capped by the scheme), principal approves; awards apply to outstanding fees, tuition first | REFUND / SCHOLARSHIP templates |
| Circulars | Department review (HOD), then publisher. College-wide posts skip the department stage. Any edit to a published post is a new version that is reviewed again; readers keep seeing the published version until then | CIRCULAR template |
| Circular audiences | Everyone, all staff, all students, a role, a department (its staff and students) or a batch. Authors, reviewers and publishers always see the post | Code rule |
| Public content | Only holders of `content.publish_public` can approve the final stage of a public post or achievement | Role permissions |
| Achievements | Owners submit with a file or verification link; a verifier in their department (not themselves) verifies, returns or rejects; publication is a separate ACHIEVEMENT approval of a verified record | ACHIEVEMENT template |
| Event permissions | Dates are checked when given (end not before start, not in the past). Approved requests with a date go on the campus calendar; requests created through the API without dates are approved as before but get no calendar entry | Code rule |
| Trip participants | Organizers add students up to the approved number; students confirm or decline themselves. Guardian consent is not collected yet | Code rule |
| Mentoring | The active adviser, the department's HOD and counsellors see a student's mentoring record. Meeting summaries and actions are shared with the student; adviser notes are not | Code rule |
| Counselling | Confidential notes are read only by their author and the Counsellor role (`mentoring.confidential`); every read is audited. Principals and HODs do not see them by default | COUNSELLOR role |
| Certificates | Bonafide and transcript: issued directly by office staff. Transfer certificate: office then principal approval, and no outstanding fees. Revoked certificates stay on record and show as revoked when verified | TRANSFER_CERTIFICATE template |
| Transcripts | Only published results of credit-bearing exams; the best passing result per subject; CGPA weighted by credits | Code rule |
| Research ethics | Needed when the project says so (human participants, personal data); the protocol is attached to the project; research committee (quality coordinator) then principal | RESEARCH_ETHICS template |
| Placements | One accepted full-time offer per student; accepting it withdraws other open placement applications. Internships are not limited. CGPA and backlogs are snapshotted when applying | Code rule / database constraint |
| Feedback | Anonymous by default. Teachers see averages for their own classes only after the survey closes and with at least the survey's minimum answers (default 5); written comments go to quality staff only | Survey settings |
| Imports | CSV, UTF-8, up to 2,000 rows / 2 MB per file. A file with any invalid row cannot be committed. Students need `students.manage` and `admissions.enroll`; staff need `staff.manage`. Invitations are sent only when ticked. Discarded uploads are deleted | Code rule |
| Rollover | Moves each active batch one semester (or graduates it), creates the next year's semesters by shifting dates and names by one year, closes the old year's semesters, and makes the new year current only when the current year is rolled over. Admin only (`college.manage` + `students.promote`) | Code rule |
| Exports | CSV with a byte-order mark for Excel; at most 50,000 rows; 3 running exports per person; department heads export only their departments; contact details only for those who may manage student records; audit exports at most 31 days | Code rule |
| Resource bookings | A pending request holds its slot until decided. Resource managers' own bookings are approved at once. Rooms linked to the timetable cannot be booked over a scheduled class | Code rule |
| Library | Students 3 books for 14 days, staff 6 for 30; 2 renewals, none while overdue or reserved; fine 2 per overdue day, charged to students through fees (staff fines are recorded only); returned books are held 3 days for the next reader | Policy settings `library.*` |
| Transport | One active allocation per person; seats = vehicle capacity; the route fee is charged per semester when allocated and cancelled if unpaid when the allocation ends; positions in the demo are simulated and labelled | Code rule |
| Activities | Waitlisted students move up in registration order; attendance is recorded once, after the event starts; only students who attended get a certificate | Code rule |
| Hostel | One room per student; the block's gender must match the student's recorded gender (mixed blocks take anyone); fee per semester charged on allocation | Code rule |
| Payroll | Gross = basic + HRA + DA + other; loss of pay = gross × LOP days / days in month; PF on (basic + DA) after LOP; professional tax monthly; TDS a flat percentage per person. All rates are inputs to be verified for the institution's state and the employee's tax position | Salary structures |
| Procurement | The person who raises a request cannot issue its order; the person who issues the order cannot record its payment; payment only after a goods receipt; an order cannot exceed the approved estimate | Code rule |
| Grievances | Handled by holders of `grievances.manage` (principal by default); anonymous grievances hide the submitter from handlers and the audit summary | Code rule |
| Gate passes | At most 12 hours (`gatepass.max_hours`); approved by the student's HOD or their hostel warden; exit allowed from 30 minutes before the planned time until the return deadline | Policy settings |
| Hostel visitors | Visiting hours 16:00–19:00 by default (`hostel.visiting_from/to`); every visit to a resident needs the warden's approval | Policy settings |
| Alumni | Listing, contact details and mentoring are each opt-in and can be withdrawn; contacts are exchanged only when the alumnus accepts a mentoring request | Code rule |

