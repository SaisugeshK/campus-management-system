package com.college.demo;

import com.college.alumni.AlumniService;
import com.college.hostel.HostelService;
import com.college.payroll.PayrollService;
import com.college.procurement.ProcurementService;
import com.college.services.StudentServicesService;
import com.college.shared.security.AppUserDetails;
import com.college.visitors.VisitorService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Phase 5 (Track B) synthetic data through the real services: a hostel with residents, salary structures for the
 * faculty, a purchase request waiting for approval, a help-desk ticket and a found item, an expected visitor, and
 * alumni with an upcoming meet.
 */
@Component
public class OperationsServicesSeed implements DemoSeedStep {

    private final HostelService hostel;
    private final PayrollService payroll;
    private final ProcurementService procurement;
    private final StudentServicesService services;
    private final VisitorService visitors;
    private final AlumniService alumni;

    public OperationsServicesSeed(HostelService hostel, PayrollService payroll, ProcurementService procurement, StudentServicesService services,
                                  VisitorService visitors, AlumniService alumni) {
        this.hostel = hostel;
        this.payroll = payroll;
        this.procurement = procurement;
        this.services = services;
        this.visitors = visitors;
        this.alumni = alumni;
    }

    @Override
    public String name() {
        return "phase5-operations";
    }

    @Override
    public int order() {
        return 51;
    }

    @Override
    public void apply(SeedSupport s) {
        Authentication previous = SecurityContextHolder.getContext().getAuthentication();
        try {
            hostelData(s);
            payrollData(s);
            procurementData(s);
            servicesData(s);
            visitorData(s);
            alumniData(s);
        } finally {
            SecurityContextHolder.getContext().setAuthentication(previous);
        }
    }

    private void hostelData(SeedSupport s) {
        UUID warden = s.userByEmail("warden");
        HostelService.Block block = as(s, "warden", () -> hostel.saveBlock(null, new HostelService.BlockInput("Ganga Hostel", "MIXED", warden, new BigDecimal("24000.00"), true)));
        for (String room : List.of("G-101", "G-102", "G-103")) {
            as(s, "warden", () -> hostel.saveRoom(block.id(), null, new HostelService.RoomInput(room, 1, 2, "ACTIVE")));
        }
        HostelService.Block filled = as(s, "warden", () -> hostel.blocks().stream().filter(b -> b.id().equals(block.id())).findFirst().orElseThrow());
        JdbcTemplate jdbc = s.jdbc();
        UUID ishaan = jdbc.queryForObject("select id from students where email = 'ishaan.patel@college.example'", UUID.class);
        as(s, "warden", () -> hostel.allocate(new HostelService.AllocateInput(filled.rooms().get(0).id(), ishaan, null, true)));
    }

    private void payrollData(SeedSupport s) {
        JdbcTemplate jdbc = s.jdbc();
        List<UUID> staff = jdbc.queryForList("select id from staff where status = 'ACTIVE' and staff_type = 'TEACHING' order by employee_no limit 8", UUID.class);
        LocalDate from = LocalDate.now().withDayOfMonth(1).minusMonths(6);
        int i = 0;
        for (UUID st : staff) {
            BigDecimal basic = new BigDecimal(55000 + 2500 * (i++ % 4));
            as(s, "hr", () -> payroll.saveStructure(new PayrollService.StructureInput(st, from, basic, basic.multiply(new BigDecimal("0.40")),
                    basic.multiply(new BigDecimal("0.10")), new BigDecimal("2500"), new BigDecimal("12"), new BigDecimal("200"), new BigDecimal("5"))));
        }
    }

    private void procurementData(SeedSupport s) {
        as(s, "resources", () -> procurement.saveVendor(null, new ProcurementService.VendorInput("Example Computers Pvt Ltd", "29ABCDE1234F1Z5", "Ramesh",
                "sales@computers.example.com", "+91 90000 33333", true)));
        as(s, "resources", () -> procurement.saveVendor(null, new ProcurementService.VendorInput("City Stationers", null, "Lata", null, "+91 90000 44444", true)));
        as(s, "arjun.das", () -> procurement.raise(new ProcurementService.RequestInput("Computing lab upgrade",
                "Six machines in the computing lab fail to boot; students share machines in practicals.", null, List.of(
                new ProcurementService.ItemInput("Desktop computer (i5, 16 GB)", new BigDecimal("6"), "nos", new BigDecimal("48000"), "ASSET"),
                new ProcurementService.ItemInput("Network patch cable 2 m", new BigDecimal("12"), "nos", new BigDecimal("120"), "CONSUMABLE")))));
    }

    private void servicesData(SeedSupport s) {
        as(s, "tanvi.joshi", () -> services.raiseTicket(new StudentServicesService.TicketInput("IT", "NORMAL", "Cannot sign in to lab computer 14",
                "The lab PC says my account is locked.")));
        as(s, "office", () -> services.reportLostFound(new StudentServicesService.LostFoundInput("FOUND", "Blue water bottle with stickers", "Library reading room",
                LocalDate.now().minusDays(1))));
    }

    private void visitorData(SeedSupport s) {
        as(s, "meera.nair", () -> visitors.register(new VisitorService.VisitorInput("Dr. Suresh Iyer", "+91 90000 55555", "Guest lecture on numerical methods",
                null, Instant.now().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS))));
    }

    private void alumniData(SeedSupport s) {
        JdbcTemplate jdbc = s.jdbc();
        UUID program = jdbc.queryForObject("select id from programs where code = 'BTECH-CSE'", UUID.class);
        AlumniService.Profile p = as(s, "placement", () -> alumni.addManual(new AlumniService.ManualProfileInput("Kavya Menon", "kavya.menon@alumni.example.org",
                LocalDate.now().getYear() - 3, program)));
        jdbc.update("""
                update alumni_profiles set current_org = 'Example Software Labs', job_title = 'Senior Engineer', city = 'Bengaluru',
                  consent_directory = true, consent_contact = true, mentor_available = true where id = ?
                """, p.id());
        as(s, "placement", () -> alumni.createEvent(new AlumniService.EventInput("Alumni meet 2026", "Campus tour, talks by alumni, dinner.",
                "Main auditorium", Instant.now().plus(40, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS))));
    }

    private <T> T as(SeedSupport s, String login, Supplier<T> action) {
        UUID user = s.userByEmail(login);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new AppUserDetails(user, login + "@" + SeedSupport.DOMAIN, null, true), null, List.of()));
        return action.get();
    }
}
