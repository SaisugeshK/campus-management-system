-- Default approval routes (PLAN.md 6.2 table). Institutional configuration; editable via the templates screen.
-- Thresholds: leave longer than 5 days and purchases >= 50,000 need the principal (owner may change).

CREATE TEMPORARY TABLE tmp_templates (code varchar(50), request_type varchar(50), name varchar(200), attachments int, description varchar(500));
CREATE TEMPORARY TABLE tmp_stages (code varchar(50), seq int, name varchar(100), role varchar(50), scope varchar(20), due int, escalate varchar(50), min_amount numeric(14,2));

INSERT INTO tmp_templates VALUES
('leave','LEAVE','Faculty leave','0','Faculty leave: HOD, then principal for long leave (amount = days)'),
('leave_staff','LEAVE_STAFF','Staff leave','0','Non-teaching staff leave: HR, then principal for long leave'),
('student_leave','STUDENT_LEAVE','Student leave / permission','0','Student permission: adviser, then HOD for more than 2 days'),
('event','EVENT','Event approval','0','Organizer → HOD → Principal'),
('guest','GUEST_LECTURE','Guest lecture','0','Organizer → HOD → Principal'),
('visit','INDUSTRIAL_VISIT','Industrial visit','0','Faculty → HOD → Principal → Finance and Transport clearances in parallel'),
('conference','CONFERENCE','Conference participation','0','Faculty → HOD → Principal'),
('exam_perm','EXTERNAL_EXAM','External exam permission','0','Faculty → HOD → Principal'),
('purchase','PURCHASE','Purchase request','0','Requester → HOD → Finance → Principal above threshold'),
('reimburse','REIMBURSEMENT','Reimbursement','1','Requester → HOD → Finance → Principal above threshold; receipt required'),
('resource','RESOURCE_BOOKING','Resource booking','0','Requester → resource manager'),
('circular','CIRCULAR','Circular / news publication','0','Author → department reviewer → publisher'),
('achievement','ACHIEVEMENT','Achievement publication','0','Author → department verification → publisher'),
('curriculum','CURRICULUM','Curriculum version','0','Proposal → HOD academic review → Principal'),
('refund','REFUND','Fee refund','0','Accountant review → Principal'),
('payroll','PAYROLL_RUN','Payroll run','0','HR prepared → Principal approval'),
('attendance_fix','ATTENDANCE_CORRECTION','Attendance correction','0','Teacher request → HOD'),
('scholarship','SCHOLARSHIP','Scholarship award','0','Finance review → Principal'),
('general','GENERAL','General permission','0','Requester → HOD → Principal');

INSERT INTO tmp_stages VALUES
('leave',1,'HOD approval','HOD','DEPARTMENT',24,'PRINCIPAL',NULL),
('leave',2,'Principal approval','PRINCIPAL','COLLEGE',48,NULL,5.5),
('leave_staff',1,'HR approval','HR','COLLEGE',24,'PRINCIPAL',NULL),
('leave_staff',2,'Principal approval','PRINCIPAL','COLLEGE',48,NULL,5.5),
('student_leave',1,'Adviser approval','FACULTY','ADVISER',24,'HOD',NULL),
('student_leave',2,'HOD approval','HOD','DEPARTMENT',24,'PRINCIPAL',2.5),
('event',1,'HOD approval','HOD','DEPARTMENT',48,'PRINCIPAL',NULL),
('event',2,'Principal approval','PRINCIPAL','COLLEGE',72,NULL,NULL),
('guest',1,'HOD approval','HOD','DEPARTMENT',48,'PRINCIPAL',NULL),
('guest',2,'Principal approval','PRINCIPAL','COLLEGE',72,NULL,NULL),
('visit',1,'HOD approval','HOD','DEPARTMENT',48,'PRINCIPAL',NULL),
('visit',2,'Principal approval','PRINCIPAL','COLLEGE',72,NULL,NULL),
('visit',3,'Finance clearance','ACCOUNTANT','COLLEGE',48,'PRINCIPAL',NULL),
('visit',3,'Transport clearance','TRANSPORT_MANAGER','COLLEGE',48,'PRINCIPAL',NULL),
('conference',1,'HOD approval','HOD','DEPARTMENT',48,'PRINCIPAL',NULL),
('conference',2,'Principal approval','PRINCIPAL','COLLEGE',72,NULL,NULL),
('exam_perm',1,'HOD approval','HOD','DEPARTMENT',48,'PRINCIPAL',NULL),
('exam_perm',2,'Principal approval','PRINCIPAL','COLLEGE',72,NULL,NULL),
('purchase',1,'HOD approval','HOD','DEPARTMENT',48,'PRINCIPAL',NULL),
('purchase',2,'Finance review','ACCOUNTANT','COLLEGE',48,'PRINCIPAL',NULL),
('purchase',3,'Principal approval','PRINCIPAL','COLLEGE',72,NULL,50000),
('reimburse',1,'HOD approval','HOD','DEPARTMENT',48,'PRINCIPAL',NULL),
('reimburse',2,'Finance review','ACCOUNTANT','COLLEGE',48,'PRINCIPAL',NULL),
('reimburse',3,'Principal approval','PRINCIPAL','COLLEGE',72,NULL,50000),
('resource',1,'Resource manager approval','RESOURCE_MANAGER','COLLEGE',24,'PRINCIPAL',NULL),
('circular',1,'Department review','HOD','DEPARTMENT',24,'CONTENT_PUBLISHER',NULL),
('circular',2,'Publisher approval','CONTENT_PUBLISHER','COLLEGE',24,'PRINCIPAL',NULL),
('achievement',1,'Department verification','HOD','DEPARTMENT',72,'CONTENT_PUBLISHER',NULL),
('achievement',2,'Publisher approval','CONTENT_PUBLISHER','COLLEGE',72,'PRINCIPAL',NULL),
('curriculum',1,'Academic review (HOD)','HOD','DEPARTMENT',120,'PRINCIPAL',NULL),
('curriculum',2,'Principal approval','PRINCIPAL','COLLEGE',120,NULL,NULL),
('refund',1,'Accounts review','ACCOUNTANT','COLLEGE',48,'PRINCIPAL',NULL),
('refund',2,'Principal approval','PRINCIPAL','COLLEGE',72,NULL,NULL),
('payroll',1,'Principal approval','PRINCIPAL','COLLEGE',72,NULL,NULL),
('attendance_fix',1,'HOD approval','HOD','DEPARTMENT',48,'PRINCIPAL',NULL),
('scholarship',1,'Finance review','ACCOUNTANT','COLLEGE',72,'PRINCIPAL',NULL),
('scholarship',2,'Principal approval','PRINCIPAL','COLLEGE',72,NULL,NULL),
('general',1,'HOD approval','HOD','DEPARTMENT',48,'PRINCIPAL',NULL),
('general',2,'Principal approval','PRINCIPAL','COLLEGE',72,NULL,NULL);

CREATE TEMPORARY TABLE tmp_ids AS SELECT code, gen_random_uuid() AS id FROM tmp_templates;

INSERT INTO workflow_templates (id, request_type, name, template_version, active, required_attachments, description, created_at, updated_at)
SELECT i.id, t.request_type, t.name, 1, true, t.attachments, t.description, now(), now()
FROM tmp_templates t JOIN tmp_ids i ON i.code = t.code;

INSERT INTO workflow_template_stages (id, template_id, seq, name, approver_role, approver_scope, quorum, due_hours, escalate_to_role, min_amount)
SELECT gen_random_uuid(), i.id, s.seq, s.name, s.role, s.scope, 1, s.due, s.escalate, s.min_amount
FROM tmp_stages s JOIN tmp_ids i ON i.code = s.code;

DROP TABLE tmp_ids;
DROP TABLE tmp_stages;
DROP TABLE tmp_templates;
