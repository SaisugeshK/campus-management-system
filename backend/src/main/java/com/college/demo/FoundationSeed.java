package com.college.demo;

import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.UUID;

/** College structure and one account for every role (PLAN.md section 4). Password: app.demo.password. */
@Component
public class FoundationSeed implements DemoSeedStep {

    @Override
    public String name() {
        return "foundation";
    }

    @Override
    public int order() {
        return 10;
    }

    @Override
    public void apply(SeedSupport s) {
        var jdbc = s.jdbc();
        UUID college = UUID.randomUUID();
        jdbc.update("""
                insert into colleges (id, code, name, timezone, currency, address, email, phone, created_at, updated_at)
                values (?, 'DEMO', 'Demo Institute of Technology', 'Asia/Kolkata', 'INR',
                        '1 Example Road, Demo City (synthetic address)', 'office@college.example', '+91-80-0000-0000', ?, ?)
                """, college, s.now(), s.now());
        UUID campus = UUID.randomUUID();
        jdbc.update("insert into campuses (id, college_id, code, name, address, created_at, updated_at) values (?,?,?,?,?,?,?)",
                campus, college, "MAIN", "Main Campus", "Demo City", s.now(), s.now());

        String[][] depts = {
                {"CSE", "Computer Science and Engineering", "ACADEMIC"},
                {"ECE", "Electronics and Communication Engineering", "ACADEMIC"},
                {"MECH", "Mechanical Engineering", "ACADEMIC"},
                {"MBA", "Business Administration", "ACADEMIC"},
                {"ADMIN", "Administration Office", "ADMINISTRATIVE"},
                {"ACCTS", "Accounts", "ADMINISTRATIVE"}};
        for (String[] d : depts) {
            jdbc.update("insert into departments (id, college_id, campus_id, code, name, kind, created_at, updated_at) values (?,?,?,?,?,?,?,?)",
                    UUID.randomUUID(), college, campus, d[0], d[1], d[2], s.now(), s.now());
        }

        // Academic year that contains "today" so demo timetables and attendance are current.
        LocalDate today = s.today();
        int startYear = today.getMonthValue() >= 7 ? today.getYear() : today.getYear() - 1;
        UUID year = UUID.randomUUID();
        jdbc.update("insert into academic_years (id, name, start_date, end_date, is_current, created_at, updated_at) values (?,?,?,?,true,?,?)",
                year, startYear + "-" + String.valueOf(startYear + 1).substring(2), LocalDate.of(startYear, 7, 1),
                LocalDate.of(startYear + 1, 6, 30), s.now(), s.now());
        LocalDate oddStart = LocalDate.of(startYear, 7, 15), oddEnd = LocalDate.of(startYear, 12, 15);
        LocalDate evenStart = LocalDate.of(startYear + 1, 1, 5), evenEnd = LocalDate.of(startYear + 1, 5, 31);
        boolean oddActive = !today.isAfter(LocalDate.of(startYear, 12, 31));
        jdbc.update("insert into terms (id, academic_year_id, name, term_type, start_date, end_date, status, created_at, updated_at) values (?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID(), year, "Odd Semester " + startYear, "ODD", oddStart, oddEnd, oddActive ? "ACTIVE" : "CLOSED", s.now(), s.now());
        jdbc.update("insert into terms (id, academic_year_id, name, term_type, start_date, end_date, status, created_at, updated_at) values (?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID(), year, "Even Semester " + (startYear + 1), "EVEN", evenStart, evenEnd, oddActive ? "PLANNED" : "ACTIVE", s.now(), s.now());

        String[][] programs = {
                {"CSE", "BTECH-CSE", "B.Tech Computer Science and Engineering", "UG", "8"},
                {"ECE", "BTECH-ECE", "B.Tech Electronics and Communication", "UG", "8"},
                {"MECH", "BTECH-MECH", "B.Tech Mechanical Engineering", "UG", "8"},
                {"MBA", "MBA", "Master of Business Administration", "PG", "4"}};
        for (String[] p : programs) {
            UUID prog = UUID.randomUUID();
            jdbc.update("insert into programs (id, department_id, code, name, level, duration_terms, total_credits, created_at, updated_at) values (?,?,?,?,?,?,?,?,?)",
                    prog, s.dept(p[0]), p[1], p[2], p[3], Integer.parseInt(p[4]), p[3].equals("UG") ? 160 : 90, s.now(), s.now());
            int years = Integer.parseInt(p[4]) / 2;
            for (int i = 0; i < Math.min(years, 4); i++) {
                int sy = startYear - i;
                UUID batch = UUID.randomUUID();
                int term = i * 2 + (oddActive ? 1 : 2);
                jdbc.update("insert into batches (id, program_id, name, start_year, end_year, current_term_no, created_at, updated_at) values (?,?,?,?,?,?,?,?)",
                        batch, prog, sy + "-" + (sy + years), sy, sy + years, term, s.now(), s.now());
                for (String sec : new String[]{"A", "B"}) {
                    if (sec.equals("B") && !p[0].equals("CSE")) continue;
                    jdbc.update("insert into sections (id, batch_id, name, capacity, created_at, updated_at) values (?,?,?,?,?,?)",
                            UUID.randomUUID(), batch, sec, 60, s.now(), s.now());
                }
            }
        }

        String[][] rooms = {
                {"A101", "Lecture Hall A101", "CLASSROOM", "70", "false"}, {"A102", "Lecture Hall A102", "CLASSROOM", "70", "false"},
                {"A103", "Lecture Hall A103", "CLASSROOM", "70", "false"}, {"A104", "Lecture Hall A104", "CLASSROOM", "70", "false"},
                {"B201", "Lecture Hall B201", "CLASSROOM", "70", "false"}, {"B202", "Lecture Hall B202", "CLASSROOM", "70", "false"},
                {"LAB1", "Computing Lab 1", "LAB", "40", "true"}, {"LAB2", "Electronics Lab", "LAB", "40", "true"},
                {"LAB3", "Workshop", "LAB", "40", "true"}, {"AUD", "Main Auditorium", "AUDITORIUM", "500", "true"},
                {"SEM1", "Seminar Hall 1", "SEMINAR_HALL", "120", "true"}, {"CONF", "Conference Room", "OFFICE", "20", "true"}};
        for (String[] r : rooms) {
            jdbc.update("insert into rooms (id, campus_id, code, name, room_type, capacity, bookable, created_at, updated_at) values (?,?,?,?,?,?,?,?,?)",
                    UUID.randomUUID(), campus, r[0], r[1], r[2], Integer.parseInt(r[3]), Boolean.parseBoolean(r[4]), s.now(), s.now());
        }

        Object[][] holidays = {
                {LocalDate.of(startYear, 8, 15), "Independence Day"}, {LocalDate.of(startYear, 10, 2), "Gandhi Jayanti"},
                {LocalDate.of(startYear, 11, 1), "State Formation Day"}, {LocalDate.of(startYear, 12, 25), "Christmas"},
                {LocalDate.of(startYear + 1, 1, 26), "Republic Day"}, {LocalDate.of(startYear + 1, 5, 1), "Labour Day"}};
        for (Object[] h : holidays) {
            jdbc.update("insert into calendar_days (id, day, day_type, title, created_at, updated_at) values (?,?,?,?,?,?)",
                    UUID.randomUUID(), h[0], "HOLIDAY", h[1], s.now(), s.now());
        }

        // ---- one account per role (synthetic people)
        s.grant(s.user("admin", "Asha Admin"), "SUPER_ADMIN", null);
        s.grant(s.user("principal", "Dr. Prakash Menon"), "PRINCIPAL", null);
        UUID hodCse = s.user("hod.cse", "Dr. Kavita Sharma");
        s.grant(hodCse, "HOD", s.dept("CSE"));
        s.grant(hodCse, "FACULTY", s.dept("CSE"));
        UUID hodEce = s.user("hod.ece", "Dr. Ramesh Iyer");
        s.grant(hodEce, "HOD", s.dept("ECE"));
        s.grant(hodEce, "FACULTY", s.dept("ECE"));
        UUID hodMech = s.user("hod.mech", "Dr. Suresh Patil");
        s.grant(hodMech, "HOD", s.dept("MECH"));
        s.grant(hodMech, "FACULTY", s.dept("MECH"));
        UUID hodMba = s.user("hod.mba", "Dr. Leela Thomas");
        s.grant(hodMba, "HOD", s.dept("MBA"));
        s.grant(hodMba, "FACULTY", s.dept("MBA"));
        String[][] faculty = {
                {"anita.rao", "Anita Rao", "CSE"}, {"vikram.singh", "Vikram Singh", "CSE"}, {"meera.nair", "Meera Nair", "CSE"},
                {"arjun.das", "Arjun Das", "CSE"}, {"farah.khan", "Farah Khan", "ECE"}, {"rahul.verma", "Rahul Verma", "ECE"},
                {"deepa.kulkarni", "Deepa Kulkarni", "ECE"}, {"joseph.mathew", "Joseph Mathew", "MECH"},
                {"sneha.reddy", "Sneha Reddy", "MECH"}, {"nikhil.joshi", "Nikhil Joshi", "MBA"}};
        for (String[] f : faculty) s.grant(s.user(f[0], f[1]), "FACULTY", s.dept(f[2]));
        s.grant(s.user("hr", "Harini HR"), "HR", null);
        s.grant(s.user("office", "Omkar Office"), "OFFICE_STAFF", null);
        s.grant(s.user("accounts", "Anil Accounts"), "ACCOUNTANT", null);
        s.grant(s.user("exams", "Esha Exams"), "EXAM_OFFICER", null);
        s.grant(s.user("transport", "Tarun Transport"), "TRANSPORT_MANAGER", null);
        s.grant(s.user("driver1", "Devendra Driver"), "DRIVER", null);
        s.grant(s.user("driver2", "Dinesh Driver"), "DRIVER", null);
        s.grant(s.user("library", "Lakshmi Librarian"), "LIBRARIAN", null);
        s.grant(s.user("warden", "Waseem Warden"), "HOSTEL_WARDEN", null);
        s.grant(s.user("placement", "Pooja Placement"), "PLACEMENT_OFFICER", null);
        s.grant(s.user("resources", "Ravi Resources"), "RESOURCE_MANAGER", null);
        s.grant(s.user("quality", "Qadir Quality"), "QUALITY_COORDINATOR", null);
        s.grant(s.user("publisher", "Priya Publisher"), "CONTENT_PUBLISHER", null);
        s.grant(s.user("assistant", "Asif Assistant"), "AUTHORITY_ASSISTANT", null);
    }
}
