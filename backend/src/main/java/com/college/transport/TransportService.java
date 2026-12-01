package com.college.transport;

import com.college.finance.ModuleCharges;
import com.college.notifications.NotificationService;
import com.college.reporting.Dashboard;
import com.college.reporting.DashboardContributor;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.policy.PolicyService;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Transport (PLAN.md 6.9): vehicles with document expiry dates, drivers, routes with stops, allocations limited by the
 * vehicle's seats (route row lock; one active allocation per person), the route fee charged to students through fees,
 * daily trips started and completed by the driver, and positions — simulated in the demo and labelled as such.
 * Expiry warnings only say a document is due; they never imply a vehicle is roadworthy.
 */
@Service
@Transactional
public class TransportService {

    public record VehicleInput(@NotBlank @Size(max = 20) String regNo, @NotBlank @Pattern(regexp = "BUS|MINIBUS|VAN|CAR") String kind,
                               @Size(max = 100) String makeModel, @NotNull @Min(1) Integer capacity,
                               @NotBlank @Pattern(regexp = "ACTIVE|MAINTENANCE|RETIRED") String status, LocalDate insuranceExpiry,
                               LocalDate fitnessExpiry, LocalDate permitExpiry, LocalDate pollutionExpiry) {
    }

    public record Vehicle(UUID id, String regNo, String kind, String makeModel, int capacity, String status, LocalDate insuranceExpiry,
                          LocalDate fitnessExpiry, LocalDate permitExpiry, LocalDate pollutionExpiry, List<String> warnings,
                          LocalDate lastService, LocalDate nextServiceDue) {
    }

    public record DriverInput(@NotNull UUID userId, @NotBlank @Size(max = 40) String licenceNo, @NotNull LocalDate licenceExpiry, @Size(max = 32) String phone) {
    }

    public record Driver(UUID id, UUID userId, String name, String licenceNo, LocalDate licenceExpiry, String phone, boolean active, List<String> warnings) {
    }

    public record StopInput(@NotBlank @Size(max = 200) String name, LocalTime pickupTime, LocalTime dropTime,
                            @DecimalMin("-90") @DecimalMax("90") BigDecimal latitude, @DecimalMin("-180") @DecimalMax("180") BigDecimal longitude) {
    }

    public record RouteInput(@NotBlank @Size(max = 20) String code, @NotBlank @Size(max = 200) String name, UUID vehicleId, UUID driverId,
                             @DecimalMin("0") BigDecimal feeAmount, Boolean active, @NotNull List<@Valid StopInput> stops) {
    }

    public record Stop(UUID id, int seq, String name, LocalTime pickupTime, LocalTime dropTime, BigDecimal latitude, BigDecimal longitude, int riders) {
    }

    public record Route(UUID id, String code, String name, UUID vehicleId, String vehicleRegNo, int seats, UUID driverId, String driverName,
                        String driverPhone, BigDecimal feeAmount, boolean active, int allocated, List<Stop> stops) {
    }

    public record AllocateInput(@NotNull UUID routeId, @NotNull UUID stopId, @NotNull UUID userId, LocalDate fromDate, Boolean chargeFee) {
    }

    public record Allocation(UUID id, UUID routeId, String routeCode, String routeName, UUID stopId, String stopName, LocalTime pickupTime,
                             LocalTime dropTime, UUID userId, String name, String rollNo, LocalDate fromDate, LocalDate toDate, String status,
                             UUID feeObligationId) {
    }

    public record Trip(UUID id, UUID routeId, String routeCode, String routeName, LocalDate tripDate, String direction, String status,
                       Instant startedAt, Instant completedAt, Position lastPosition) {
    }

    public record Position(BigDecimal latitude, BigDecimal longitude, boolean simulated, Instant recordedAt) {
    }

    public record PositionInput(@NotNull @DecimalMin("-90") @DecimalMax("90") BigDecimal latitude,
                                @NotNull @DecimalMin("-180") @DecimalMax("180") BigDecimal longitude) {
    }

    public record MaintenanceInput(@NotNull LocalDate serviceDate, @NotBlank @Pattern(regexp = "SERVICE|REPAIR|INSPECTION|TYRES|OTHER") String kind,
                                   @Size(max = 1000) String description, @DecimalMin("0") BigDecimal cost, LocalDate nextDue) {
    }

    public record Maintenance(UUID id, LocalDate serviceDate, String kind, String description, BigDecimal cost, LocalDate nextDue) {
    }

    public record MyTransport(Allocation allocation, Route route, Trip todayPickup, Trip todayDrop) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final PolicyService policy;
    private final ModuleCharges charges;
    private final AuditService audit;
    private final NotificationService notifications;
    private final AppProperties props;

    public TransportService(JdbcTemplate jdbc, CurrentUser currentUser, PolicyService policy, ModuleCharges charges, AuditService audit,
                            NotificationService notifications, AppProperties props) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.policy = policy;
        this.charges = charges;
        this.audit = audit;
        this.notifications = notifications;
        this.props = props;
    }

    // ================================================================== fleet

    @Transactional(readOnly = true)
    public List<Vehicle> vehicles() {
        currentUser.require("transport.manage");
        return jdbc.queryForList("select id from vehicles order by reg_no", UUID.class).stream().map(this::vehicle).toList();
    }

    public Vehicle saveVehicle(UUID id, VehicleInput in) {
        currentUser.require("transport.manage");
        String reg = in.regNo().trim().toUpperCase().replaceAll("\\s+", " ");
        try {
            if (id == null) {
                id = UUID.randomUUID();
                jdbc.update("""
                        insert into vehicles (id, reg_no, kind, make_model, capacity, status, insurance_expiry, fitness_expiry, permit_expiry, pollution_expiry,
                          created_at, updated_at) values (?,?,?,?,?,?,?,?,?,?, now(), now())
                        """, id, reg, in.kind(), blank(in.makeModel()), in.capacity(), in.status(), in.insuranceExpiry(), in.fitnessExpiry(),
                        in.permitExpiry(), in.pollutionExpiry());
            } else {
                Integer allocated = jdbc.queryForObject("""
                        select count(*) from transport_allocations a join transport_routes r on r.id = a.route_id where r.vehicle_id = ? and a.status = 'ACTIVE'
                        """, Integer.class, id);
                if (allocated != null && allocated > in.capacity()) throw ApiException.rule("below_allocations", allocated + " people are allocated to this vehicle's route");
                if (jdbc.update("""
                        update vehicles set reg_no = ?, kind = ?, make_model = ?, capacity = ?, status = ?, insurance_expiry = ?, fitness_expiry = ?,
                          permit_expiry = ?, pollution_expiry = ?, updated_at = now(), version = version + 1 where id = ?
                        """, reg, in.kind(), blank(in.makeModel()), in.capacity(), in.status(), in.insuranceExpiry(), in.fitnessExpiry(),
                        in.permitExpiry(), in.pollutionExpiry(), id) == 0) throw ApiException.notFound("Vehicle");
            }
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("duplicate_vehicle", "A vehicle with this registration already exists");
        }
        audit.record("transport.vehicle_save", "Vehicle", id, reg);
        return vehicle(id);
    }

    public Vehicle addMaintenance(UUID vehicleId, MaintenanceInput in) {
        AuthContext ctx = currentUser.require("transport.manage");
        vehicle(vehicleId);
        if (in.nextDue() != null && in.nextDue().isBefore(in.serviceDate())) throw ApiException.badRequest("invalid_dates", "The next due date is before the service date");
        jdbc.update("""
                insert into vehicle_maintenance (id, vehicle_id, service_date, kind, description, cost, next_due, recorded_by, created_at)
                values (?,?,?,?,?,?,?,?, now())
                """, UUID.randomUUID(), vehicleId, in.serviceDate(), in.kind(), blank(in.description()), in.cost(), in.nextDue(), ctx.userId());
        audit.record("transport.maintenance", "Vehicle", vehicleId, in.kind() + " " + in.serviceDate());
        return vehicle(vehicleId);
    }

    @Transactional(readOnly = true)
    public List<Maintenance> maintenance(UUID vehicleId) {
        currentUser.require("transport.manage");
        return jdbc.query("select * from vehicle_maintenance where vehicle_id = ? order by service_date desc", (rs, i) -> new Maintenance(
                rs.getObject("id", UUID.class), rs.getObject("service_date", LocalDate.class), rs.getString("kind"), rs.getString("description"),
                rs.getBigDecimal("cost"), rs.getObject("next_due", LocalDate.class)), vehicleId);
    }

    @Transactional(readOnly = true)
    public List<Driver> drivers() {
        currentUser.require("transport.manage");
        return jdbc.query("""
                select d.*, u.display_name from transport_drivers d join users u on u.id = d.user_id order by u.display_name
                """, (rs, i) -> driver(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("display_name"),
                rs.getString("licence_no"), rs.getObject("licence_expiry", LocalDate.class), rs.getString("phone"), rs.getBoolean("active")));
    }

    public Driver saveDriver(DriverInput in) {
        currentUser.require("transport.manage");
        Integer isDriver = jdbc.queryForObject("""
                select count(*) from user_roles ur join roles r on r.id = ur.role_id where ur.user_id = ? and r.code = 'DRIVER' and ur.revoked_at is null
                """, Integer.class, in.userId());
        if (isDriver == null || isDriver == 0) throw ApiException.rule("not_a_driver", "Give this person the Driver role first");
        UUID id = jdbc.queryForList("select id from transport_drivers where user_id = ?", UUID.class, in.userId()).stream().findFirst().orElse(null);
        try {
            if (id == null) {
                id = UUID.randomUUID();
                jdbc.update("insert into transport_drivers (id, user_id, licence_no, licence_expiry, phone, created_at) values (?,?,?,?,?, now())",
                        id, in.userId(), in.licenceNo().trim().toUpperCase(), in.licenceExpiry(), blank(in.phone()));
            } else {
                jdbc.update("update transport_drivers set licence_no = ?, licence_expiry = ?, phone = ? where id = ?",
                        in.licenceNo().trim().toUpperCase(), in.licenceExpiry(), blank(in.phone()), id);
            }
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("duplicate_licence", "This licence number belongs to another driver");
        }
        audit.record("transport.driver_save", "TransportDriver", id, in.licenceNo());
        UUID found = id;
        return drivers().stream().filter(d -> d.id().equals(found)).findFirst().orElseThrow();
    }

    // ================================================================== routes

    @Transactional(readOnly = true)
    public List<Route> routes() {
        currentUser.require("transport.view");
        return jdbc.queryForList("select id from transport_routes order by code", UUID.class).stream().map(this::route).toList();
    }

    @Transactional(readOnly = true)
    public Route routeDetail(UUID id) {
        currentUser.require("transport.view");
        return route(id);
    }

    /** Creates or updates a route; stops can be changed only while nobody is allocated to a stop being removed. */
    public Route saveRoute(UUID id, RouteInput in) {
        currentUser.require("transport.manage");
        if (in.stops().isEmpty()) throw ApiException.badRequest("stops_required", "A route needs at least one stop");
        try {
            if (id == null) {
                id = UUID.randomUUID();
                jdbc.update("""
                        insert into transport_routes (id, code, name, vehicle_id, driver_id, fee_amount, active, created_at, updated_at) values (?,?,?,?,?,?,?, now(), now())
                        """, id, in.code().trim().toUpperCase(), in.name().trim(), in.vehicleId(), in.driverId(), in.feeAmount(), in.active() == null || in.active());
            } else {
                jdbc.query("select id from transport_routes where id = ? for update", rs -> {
                }, id);
                Integer allocated = jdbc.queryForObject("select count(*) from transport_allocations where route_id = ? and status = 'ACTIVE'", Integer.class, id);
                if (in.vehicleId() != null && allocated != null) {
                    Integer seats = jdbc.queryForObject("select capacity from vehicles where id = ?", Integer.class, in.vehicleId());
                    if (seats != null && allocated > seats) throw ApiException.rule("over_capacity", allocated + " people are allocated; the vehicle has " + seats + " seats");
                }
                if (jdbc.update("""
                        update transport_routes set code = ?, name = ?, vehicle_id = ?, driver_id = ?, fee_amount = ?, active = ?, updated_at = now(), version = version + 1 where id = ?
                        """, in.code().trim().toUpperCase(), in.name().trim(), in.vehicleId(), in.driverId(), in.feeAmount(), in.active() == null || in.active(), id) == 0) {
                    throw ApiException.notFound("Route");
                }
            }
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("duplicate_route", "A route with this code already exists");
        }
        List<UUID> existing = jdbc.queryForList("select id from route_stops where route_id = ? order by seq", UUID.class, id);
        // Keep stop ids by position so allocations stay attached; refuse to drop stops that have riders.
        for (int i = in.stops().size(); i < existing.size(); i++) {
            Integer riders = jdbc.queryForObject("select count(*) from transport_allocations where stop_id = ? and status = 'ACTIVE'", Integer.class, existing.get(i));
            if (riders != null && riders > 0) throw ApiException.rule("stop_in_use", "A stop being removed still has riders allocated");
            jdbc.update("delete from route_stops where id = ?", existing.get(i));
        }
        jdbc.update("update route_stops set seq = seq + 1000 where route_id = ?", id);
        for (int i = 0; i < in.stops().size(); i++) {
            StopInput s = in.stops().get(i);
            if (i < existing.size()) {
                jdbc.update("update route_stops set seq = ?, name = ?, pickup_time = ?, drop_time = ?, latitude = ?, longitude = ? where id = ?",
                        i + 1, s.name().trim(), s.pickupTime(), s.dropTime(), s.latitude(), s.longitude(), existing.get(i));
            } else {
                jdbc.update("insert into route_stops (id, route_id, seq, name, pickup_time, drop_time, latitude, longitude) values (?,?,?,?,?,?,?,?)",
                        UUID.randomUUID(), id, i + 1, s.name().trim(), s.pickupTime(), s.dropTime(), s.latitude(), s.longitude());
            }
        }
        audit.record("transport.route_save", "TransportRoute", id, in.code());
        return route(id);
    }

    // ================================================================== allocations

    /** Allocates a seat. The route row is locked so concurrent allocations cannot exceed the vehicle's seats. */
    public Allocation allocate(AllocateInput in) {
        AuthContext ctx = currentUser.require("transport.manage");
        Map<String, Object> route = jdbc.queryForList("select * from transport_routes where id = ? for update", in.routeId()).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Route"));
        if (!Boolean.TRUE.equals(route.get("active"))) throw ApiException.rule("route_inactive", "The route is not active");
        if (route.get("vehicle_id") == null) throw ApiException.rule("no_vehicle", "Assign a vehicle to the route first");
        Integer stopOk = jdbc.queryForObject("select count(*) from route_stops where id = ? and route_id = ?", Integer.class, in.stopId(), in.routeId());
        if (stopOk == null || stopOk == 0) throw ApiException.badRequest("stop_mismatch", "The stop is not on this route");
        int seats = jdbc.queryForObject("select capacity from vehicles where id = ?", Integer.class, route.get("vehicle_id"));
        Integer taken = jdbc.queryForObject("select count(*) from transport_allocations where route_id = ? and status = 'ACTIVE'", Integer.class, in.routeId());
        if (taken != null && taken >= seats) throw ApiException.rule("route_full", "The route is full (" + seats + " seats)");
        Map<String, Object> user = jdbc.queryForList("select display_name, status from users where id = ?", in.userId()).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Person"));
        if (!"ACTIVE".equals(user.get("status")) && !"INVITED".equals(user.get("status"))) throw ApiException.rule("inactive", "This account is not active");
        UUID student = jdbc.queryForList("select id from students where user_id = ? and status = 'ACTIVE'", UUID.class, in.userId()).stream().findFirst().orElse(null);
        LocalDate from = in.fromDate() == null ? today() : in.fromDate();
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("""
                    insert into transport_allocations (id, route_id, stop_id, user_id, student_id, from_date, status, allocated_by, created_at)
                    values (?,?,?,?,?,?, 'ACTIVE', ?, now())
                    """, id, in.routeId(), in.stopId(), in.userId(), student, from, ctx.userId());
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("already_allocated", user.get("display_name") + " already has a transport allocation; end it first");
        }
        BigDecimal fee = (BigDecimal) route.get("fee_amount");
        if (student != null && fee != null && fee.signum() > 0 && !Boolean.FALSE.equals(in.chargeFee())) {
            UUID obligation = charges.charge(student, "TRANSPORT", "Transport fee: route " + route.get("code"), fee, from.plusDays(15), ctx.userId());
            jdbc.update("update transport_allocations set fee_obligation_id = ? where id = ?", obligation, id);
        }
        audit.record("transport.allocate", "TransportAllocation", id, route.get("code") + " " + user.get("display_name"));
        notifications.notify(in.userId(), "transport", "Transport allocated: route " + route.get("code"), null, "/transport/me");
        return allocation(id);
    }

    /** Ends an allocation (history kept). An unpaid route fee is cancelled; a paid one is left for a refund decision. */
    public Allocation endAllocation(UUID id, LocalDate toDate) {
        AuthContext ctx = currentUser.require("transport.manage");
        Map<String, Object> a = jdbc.queryForList("select * from transport_allocations where id = ? for update", id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Allocation"));
        if (!"ACTIVE".equals(a.get("status"))) throw ApiException.conflict("ended", "The allocation has already ended");
        jdbc.update("update transport_allocations set status = 'ENDED', to_date = ? where id = ?", toDate == null ? today() : toDate, id);
        if (a.get("fee_obligation_id") != null) charges.cancelIfUnpaid((UUID) a.get("fee_obligation_id"), "Transport allocation ended", ctx.userId());
        audit.record("transport.allocation_end", "TransportAllocation", id, null);
        return allocation(id);
    }

    @Transactional(readOnly = true)
    public List<Allocation> allocations(UUID routeId) {
        currentUser.require("transport.manage");
        return jdbc.queryForList("""
                select a.id from transport_allocations a join users u on u.id = a.user_id where a.status = 'ACTIVE' and (cast(? as uuid) is null or a.route_id = ?)
                order by a.route_id, u.display_name
                """, UUID.class, routeId, routeId).stream().map(this::allocation).toList();
    }

    @Transactional(readOnly = true)
    public MyTransport mine() {
        AuthContext ctx = currentUser.get();
        UUID id = jdbc.queryForList("select id from transport_allocations where user_id = ? and status = 'ACTIVE'", UUID.class, ctx.userId()).stream()
                .findFirst().orElse(null);
        if (id == null) return new MyTransport(null, null, null, null);
        Allocation a = allocation(id);
        Route r = route(a.routeId());
        return new MyTransport(a, r, trip(a.routeId(), today(), "PICKUP"), trip(a.routeId(), today(), "DROP"));
    }

    // ================================================================== trips

    /** The signed-in driver's routes and today's trips. */
    @Transactional(readOnly = true)
    public List<Trip> driverToday() {
        AuthContext ctx = currentUser.require("transport.drive");
        List<Trip> out = new ArrayList<>();
        for (UUID route : jdbc.queryForList("""
                select r.id from transport_routes r join transport_drivers d on d.id = r.driver_id where d.user_id = ? and r.active order by r.code
                """, UUID.class, ctx.userId())) {
            for (String dir : List.of("PICKUP", "DROP")) {
                Trip t = trip(route, today(), dir);
                out.add(t != null ? t : new Trip(null, route, null, null, today(), dir, "NOT_STARTED", null, null, null));
            }
        }
        return out.stream().map(t -> t.routeCode() == null ? withRoute(t) : t).toList();
    }

    public Trip startTrip(UUID routeId, String direction) {
        AuthContext ctx = currentUser.require("transport.drive");
        UUID driver = myDriver(ctx, routeId);
        if (!List.of("PICKUP", "DROP").contains(direction)) throw ApiException.badRequest("invalid_direction", "Use PICKUP or DROP");
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("""
                    insert into transport_trips (id, route_id, trip_date, direction, status, driver_id, started_at) values (?,?,?,?, 'STARTED', ?, now())
                    """, id, routeId, today(), direction, driver);
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("trip_exists", "Today's " + direction.toLowerCase() + " trip has already been started");
        }
        audit.record("transport.trip_start", "TransportTrip", id, direction);
        return trip(routeId, today(), direction);
    }

    public Trip completeTrip(UUID tripId) {
        AuthContext ctx = currentUser.require("transport.drive");
        Map<String, Object> t = jdbc.queryForList("select * from transport_trips where id = ? for update", tripId).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Trip"));
        myDriver(ctx, (UUID) t.get("route_id"));
        if (!"STARTED".equals(t.get("status"))) throw ApiException.conflict("not_started", "The trip is not in progress");
        jdbc.update("update transport_trips set status = 'COMPLETED', completed_at = now() where id = ?", tripId);
        audit.record("transport.trip_complete", "TransportTrip", tripId, null);
        return trip((UUID) t.get("route_id"), ((java.sql.Date) t.get("trip_date")).toLocalDate(), (String) t.get("direction"));
    }

    /**
     * Records a position for a trip in progress. {@code simulated} positions come from the demo simulator and are
     * always shown as simulated; real tracker integrations call this with {@code simulated = false}.
     */
    public Position recordPosition(UUID tripId, PositionInput in, boolean simulated) {
        AuthContext ctx = currentUser.require("transport.drive");
        Map<String, Object> t = jdbc.queryForList("select * from transport_trips where id = ?", tripId).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Trip"));
        myDriver(ctx, (UUID) t.get("route_id"));
        if (!"STARTED".equals(t.get("status"))) throw ApiException.conflict("not_started", "The trip is not in progress");
        jdbc.update("insert into trip_positions (id, trip_id, latitude, longitude, simulated, recorded_at) values (?,?,?,?,?, now())",
                UUID.randomUUID(), tripId, in.latitude(), in.longitude(), simulated);
        return lastPosition(tripId);
    }

    // ================================================================== helpers

    private UUID myDriver(AuthContext ctx, UUID routeId) {
        return jdbc.queryForList("""
                select d.id from transport_routes r join transport_drivers d on d.id = r.driver_id where r.id = ? and d.user_id = ? and d.active
                """, UUID.class, routeId, ctx.userId()).stream().findFirst().orElseThrow(() -> ApiException.forbidden("You do not drive this route"));
    }

    private Vehicle vehicle(UUID id) {
        Map<String, Object> v = jdbc.queryForList("select * from vehicles where id = ?", id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Vehicle"));
        LocalDate last = jdbc.queryForObject("select max(service_date) from vehicle_maintenance where vehicle_id = ?", LocalDate.class, id);
        LocalDate next = jdbc.queryForObject("select max(next_due) from vehicle_maintenance where vehicle_id = ?", LocalDate.class, id);
        List<String> warnings = new ArrayList<>();
        expiry(warnings, "Insurance", day(v.get("insurance_expiry")));
        expiry(warnings, "Fitness certificate", day(v.get("fitness_expiry")));
        expiry(warnings, "Permit", day(v.get("permit_expiry")));
        expiry(warnings, "Pollution certificate", day(v.get("pollution_expiry")));
        if (next != null && !next.isAfter(today())) warnings.add("Service due since " + next);
        return new Vehicle(id, (String) v.get("reg_no"), (String) v.get("kind"), (String) v.get("make_model"), (Integer) v.get("capacity"),
                (String) v.get("status"), day(v.get("insurance_expiry")), day(v.get("fitness_expiry")), day(v.get("permit_expiry")),
                day(v.get("pollution_expiry")), warnings, last, next);
    }

    private Driver driver(UUID id, UUID userId, String name, String licence, LocalDate expiry, String phone, boolean active) {
        List<String> w = new ArrayList<>();
        expiry(w, "Driving licence", expiry);
        return new Driver(id, userId, name, licence, expiry, phone, active, w);
    }

    /** "Expires in N days" / "Expired on …": a reminder to renew the document, not a roadworthiness statement. */
    private void expiry(List<String> warnings, String what, LocalDate date) {
        if (date == null) {
            warnings.add(what + ": no expiry date recorded");
            return;
        }
        int warnDays = policy.getInt("transport.expiry_warning_days", 30);
        if (date.isBefore(today())) warnings.add(what + " expired on " + date);
        else if (!date.isAfter(today().plusDays(warnDays))) warnings.add(what + " expires on " + date);
    }

    private Route route(UUID id) {
        Map<String, Object> r = jdbc.queryForList("""
                select r.*, v.reg_no, v.capacity, u.display_name driver_name, d.phone driver_phone,
                  (select count(*) from transport_allocations a where a.route_id = r.id and a.status = 'ACTIVE') allocated
                from transport_routes r left join vehicles v on v.id = r.vehicle_id left join transport_drivers d on d.id = r.driver_id
                left join users u on u.id = d.user_id where r.id = ?
                """, id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Route"));
        List<Stop> stops = jdbc.query("""
                select s.*, (select count(*) from transport_allocations a where a.stop_id = s.id and a.status = 'ACTIVE') riders
                from route_stops s where s.route_id = ? order by s.seq
                """, (rs, i) -> new Stop(rs.getObject("id", UUID.class), rs.getInt("seq"), rs.getString("name"), rs.getObject("pickup_time", LocalTime.class),
                rs.getObject("drop_time", LocalTime.class), rs.getBigDecimal("latitude"), rs.getBigDecimal("longitude"), rs.getInt("riders")), id);
        return new Route(id, (String) r.get("code"), (String) r.get("name"), (UUID) r.get("vehicle_id"), (String) r.get("reg_no"),
                r.get("capacity") == null ? 0 : (Integer) r.get("capacity"), (UUID) r.get("driver_id"), (String) r.get("driver_name"),
                (String) r.get("driver_phone"), (BigDecimal) r.get("fee_amount"), (Boolean) r.get("active"), ((Number) r.get("allocated")).intValue(), stops);
    }

    private Allocation allocation(UUID id) {
        return jdbc.query("""
                select a.*, r.code, r.name route_name, s.name stop_name, s.pickup_time, s.drop_time, u.display_name, st.roll_no
                from transport_allocations a join transport_routes r on r.id = a.route_id join route_stops s on s.id = a.stop_id
                join users u on u.id = a.user_id left join students st on st.id = a.student_id where a.id = ?
                """, (rs, i) -> new Allocation(id, rs.getObject("route_id", UUID.class), rs.getString("code"), rs.getString("route_name"),
                rs.getObject("stop_id", UUID.class), rs.getString("stop_name"), rs.getObject("pickup_time", LocalTime.class),
                rs.getObject("drop_time", LocalTime.class), rs.getObject("user_id", UUID.class), rs.getString("display_name"), rs.getString("roll_no"),
                rs.getObject("from_date", LocalDate.class), rs.getObject("to_date", LocalDate.class), rs.getString("status"),
                rs.getObject("fee_obligation_id", UUID.class)), id).get(0);
    }

    private Trip trip(UUID routeId, LocalDate date, String direction) {
        return jdbc.query("""
                select t.*, r.code, r.name from transport_trips t join transport_routes r on r.id = t.route_id
                where t.route_id = ? and t.trip_date = ? and t.direction = ?
                """, (rs, i) -> new Trip(rs.getObject("id", UUID.class), routeId, rs.getString("code"), rs.getString("name"), date, direction,
                rs.getString("status"), rs.getTimestamp("started_at") == null ? null : rs.getTimestamp("started_at").toInstant(),
                rs.getTimestamp("completed_at") == null ? null : rs.getTimestamp("completed_at").toInstant(),
                lastPosition(rs.getObject("id", UUID.class))), routeId, date, direction).stream().findFirst().orElse(null);
    }

    private Trip withRoute(Trip t) {
        Map<String, Object> r = jdbc.queryForMap("select code, name from transport_routes where id = ?", t.routeId());
        return new Trip(t.id(), t.routeId(), (String) r.get("code"), (String) r.get("name"), t.tripDate(), t.direction(), t.status(),
                t.startedAt(), t.completedAt(), t.lastPosition());
    }

    private Position lastPosition(UUID tripId) {
        return jdbc.query("select * from trip_positions where trip_id = ? order by recorded_at desc limit 1", (rs, i) -> new Position(
                rs.getBigDecimal("latitude"), rs.getBigDecimal("longitude"), rs.getBoolean("simulated"), rs.getTimestamp("recorded_at").toInstant()), tripId)
                .stream().findFirst().orElse(null);
    }

    List<String> fleetWarnings() {
        List<String> out = new ArrayList<>();
        for (Vehicle v : jdbc.queryForList("select id from vehicles where status <> 'RETIRED'", UUID.class).stream().map(this::vehicle).toList()) {
            v.warnings().stream().filter(w -> !w.contains("no expiry date")).forEach(w -> out.add(v.regNo() + ": " + w));
        }
        for (Driver d : jdbc.query("select d.*, u.display_name from transport_drivers d join users u on u.id = d.user_id where d.active",
                (rs, i) -> driver(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("display_name"),
                        rs.getString("licence_no"), rs.getObject("licence_expiry", LocalDate.class), rs.getString("phone"), true))) {
            d.warnings().forEach(w -> out.add(d.name() + ": " + w));
        }
        return out;
    }

    private LocalDate today() {
        return LocalDate.now(props.zone());
    }

    private static LocalDate day(Object o) {
        return o == null ? null : o instanceof java.sql.Date d ? d.toLocalDate() : (LocalDate) o;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Dashboard: document expiry reminders for transport managers. */
    @Component
    public static class TransportDashboard implements DashboardContributor {
        private final TransportService service;

        public TransportDashboard(@Lazy TransportService service) {
            this.service = service;
        }

        @Override
        public void contribute(AuthContext ctx, Dashboard d) {
            if (!ctx.has("transport.manage")) return;
            List<String> w = service.fleetWarnings();
            if (!w.isEmpty()) d.alertTile("transport-documents", "Transport documents due", w.size(), "Renewal reminders", "/transport", true);
        }
    }
}
