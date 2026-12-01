package com.college.demo;

import com.college.activities.ActivityService;
import com.college.library.LibraryService;
import com.college.resources.ResourceService;
import com.college.shared.security.AppUserDetails;
import com.college.transport.TransportService;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Phase 4 (Track B) synthetic data through the real services: bookable halls and equipment with an approved and a
 * pending booking, a small library catalogue with a loan and a reservation, a bus route with a driver and riders
 * (route fees charged through fees), and a club with an upcoming event.
 */
@Component
public class OperationsSeed implements DemoSeedStep {

    private final ResourceService resources;
    private final LibraryService library;
    private final TransportService transport;
    private final ActivityService activities;

    public OperationsSeed(ResourceService resources, LibraryService library, TransportService transport, ActivityService activities) {
        this.resources = resources;
        this.library = library;
        this.transport = transport;
        this.activities = activities;
    }

    @Override
    public String name() {
        return "phase4-operations";
    }

    @Override
    public int order() {
        return 50;
    }

    @Override
    public void apply(SeedSupport s) {
        Authentication previous = SecurityContextHolder.getContext().getAuthentication();
        try {
            resourceData(s);
            libraryData(s);
            transportData(s);
            activityData(s);
        } finally {
            SecurityContextHolder.getContext().setAuthentication(previous);
        }
    }

    private void resourceData(SeedSupport s) {
        ResourceService.Resource hall = as(s, "resources", () -> resources.saveResource(null, new ResourceService.ResourceInput("AUD-MAIN",
                "Main auditorium", "AUDITORIUM", null, null, 400, true, 6, "Stage, sound system and projector", true)));
        as(s, "resources", () -> resources.saveResource(null, new ResourceService.ResourceInput("SEM-CSE", "CSE seminar hall", "SEMINAR_HALL", null,
                s.dept("CSE"), 80, false, 4, null, true)));
        as(s, "resources", () -> resources.saveResource(null, new ResourceService.ResourceInput("PROJ-01", "Portable projector 1", "EQUIPMENT", null,
                null, null, false, 8, null, true)));
        Instant next = Instant.now().plus(9, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
        as(s, "meera.nair", () -> resources.book(new ResourceService.BookingInput(hall.id(), "TechFest opening ceremony", "Opening talks and prize announcements",
                next, next.plus(3, ChronoUnit.HOURS), 300)));
    }

    private void libraryData(SeedSupport s) {
        String[][] books = {
                {"9780131103627", "The C Programming Language", "Brian W. Kernighan, Dennis M. Ritchie", "Programming", "3"},
                {"9780262033848", "Introduction to Algorithms", "Thomas H. Cormen et al.", "Algorithms", "2"},
                {"9780134685991", "Effective Java", "Joshua Bloch", "Programming", "1"},
                {"9780070634244", "Engineering Mathematics", "B. S. Grewal", "Mathematics", "4"},
        };
        UUID single = null;
        for (String[] b : books) {
            LibraryService.Title t = as(s, "library", () -> library.saveTitle(null, new LibraryService.TitleInput(b[0], b[1], b[2], null, null, b[3])));
            as(s, "library", () -> library.addCopies(t.id(), new LibraryService.CopiesInput(Integer.parseInt(b[4]), "Stack " + b[3].charAt(0), "LIB")));
            if ("1".equals(b[4])) single = t.id();
        }
        UUID onlyCopy = single;
        String accession = s.jdbc().queryForObject("select accession_no from library_copies where title_id = ? limit 1", String.class, onlyCopy);
        as(s, "library", () -> library.issue(new LibraryService.IssueInput(accession, s.userByEmail("tanvi.joshi"))));
        as(s, "aarav.kumar", () -> library.reserve(onlyCopy));
    }

    private void transportData(SeedSupport s) {
        TransportService.Vehicle bus = as(s, "transport", () -> transport.saveVehicle(null, new TransportService.VehicleInput("KA 01 AB 1234", "BUS",
                "Tata Starbus", 40, "ACTIVE", LocalDate.now().plusDays(20), LocalDate.now().plusMonths(8), LocalDate.now().plusMonths(10), LocalDate.now().plusMonths(2))));
        TransportService.Driver driver = as(s, "transport", () -> transport.saveDriver(new TransportService.DriverInput(s.userByEmail("driver1"),
                "KA-DL-2019-0001", LocalDate.now().plusYears(2), "+91 90000 22222")));
        TransportService.Route route = as(s, "transport", () -> transport.saveRoute(null, new TransportService.RouteInput("R1", "City centre via market",
                bus.id(), driver.id(), new BigDecimal("6500.00"), true, List.of(
                new TransportService.StopInput("Central bus stand", LocalTime.of(7, 30), LocalTime.of(17, 15), null, null),
                new TransportService.StopInput("Market square", LocalTime.of(7, 45), LocalTime.of(17, 0), null, null),
                new TransportService.StopInput("College gate", LocalTime.of(8, 15), LocalTime.of(16, 30), null, null)))));
        for (String login : List.of("tanvi.joshi", "aarav.kumar")) {
            as(s, "transport", () -> transport.allocate(new TransportService.AllocateInput(route.id(), route.stops().get(0).id(), s.userByEmail(login), null, true)));
        }
    }

    private void activityData(SeedSupport s) {
        ActivityService.Club club = as(s, "hod.cse", () -> activities.saveClub(null, new ActivityService.ClubInput("Robotics club", "CLUB",
                "Build and race small robots; weekly sessions on Fridays.", s.userByEmail("anita.rao"), 40, true)));
        as(s, "hod.cse", () -> activities.saveClub(null, new ActivityService.ClubInput("Cricket team", "SPORT", "College cricket squad and nets practice.",
                null, 25, true)));
        Instant start = Instant.now().plus(12, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
        ActivityService.Event ev = as(s, "anita.rao", () -> activities.saveEvent(null, new ActivityService.EventInput(club.id(), "Line follower contest",
                "COMPETITION", "Teams of up to three; robots provided.", "Robotics lab", start, start.plus(3, ChronoUnit.HOURS), 30,
                start.minus(1, ChronoUnit.DAYS))));
        as(s, "tanvi.joshi", () -> activities.join(club.id()));
        as(s, "tanvi.joshi", () -> activities.register(ev.id()));
    }

    private <T> T as(SeedSupport s, String login, Supplier<T> action) {
        UUID user = s.userByEmail(login);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new AppUserDetails(user, login + "@" + SeedSupport.DOMAIN, null, true), null, List.of()));
        return action.get();
    }
}
