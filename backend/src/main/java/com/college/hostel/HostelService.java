package com.college.hostel;

import com.college.finance.ModuleCharges;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Hostel (PLAN.md 6.9): blocks and rooms, allocations limited by each room's beds (room row lock; one active
 * allocation per student; the block's gender is respected), the hostel fee charged through fees and cancelled when
 * unpaid at check-out, and maintenance reports from residents.
 */
@Service
@Transactional
public class HostelService {

    public record BlockInput(@NotBlank @Size(max = 100) String name, @NotBlank @Pattern(regexp = "MALE|FEMALE|MIXED") String gender,
                             UUID wardenUserId, @DecimalMin("0") BigDecimal feeAmount, Boolean active) {
    }

    public record RoomInput(@NotBlank @Size(max = 20) String roomNo, Integer floor, @NotNull @Min(1) Integer capacity,
                            @NotBlank @Pattern(regexp = "ACTIVE|MAINTENANCE|CLOSED") String status) {
    }

    public record Room(UUID id, String roomNo, Integer floor, int capacity, int occupied, String status, List<String> residents) {
    }

    public record Block(UUID id, String name, String gender, UUID wardenUserId, String wardenName, BigDecimal feeAmount, boolean active,
                        int beds, int occupied, List<Room> rooms) {
    }

    public record AllocateInput(@NotNull UUID roomId, @NotNull UUID studentId, LocalDate fromDate, Boolean chargeFee) {
    }

    public record Allocation(UUID id, UUID studentId, String studentName, String rollNo, UUID roomId, String roomNo, String blockName,
                             LocalDate fromDate, LocalDate toDate, String status, UUID feeObligationId) {
    }

    public record MaintenanceInput(@NotBlank @Size(max = 2000) String description) {
    }

    public record MaintenanceUpdate(@NotBlank @Pattern(regexp = "IN_PROGRESS|RESOLVED") String status, @Size(max = 1000) String resolution) {
    }

    public record Maintenance(UUID id, UUID roomId, String roomNo, String blockName, String reportedBy, String description, String status,
                              String resolution, Instant createdAt, Instant resolvedAt) {
    }

    public record MyHostel(Allocation allocation, List<String> roommates, String wardenName, List<Maintenance> requests) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final ModuleCharges charges;
    private final AuditService audit;
    private final NotificationService notifications;
    private final AppProperties props;

    public HostelService(JdbcTemplate jdbc, CurrentUser currentUser, ModuleCharges charges, AuditService audit, NotificationService notifications,
                         AppProperties props) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.charges = charges;
        this.audit = audit;
        this.notifications = notifications;
        this.props = props;
    }

    // ================================================================== blocks and rooms

    @Transactional(readOnly = true)
    public List<Block> blocks() {
        currentUser.require("hostel.manage");
        return jdbc.queryForList("select id from hostel_blocks order by name", UUID.class).stream().map(this::block).toList();
    }

    public Block saveBlock(UUID id, BlockInput in) {
        currentUser.require("hostel.manage");
        try {
            if (id == null) {
                id = UUID.randomUUID();
                jdbc.update("insert into hostel_blocks (id, name, gender, warden_user_id, fee_amount, active, created_at) values (?,?,?,?,?,?, now())",
                        id, in.name().trim(), in.gender(), in.wardenUserId(), in.feeAmount(), in.active() == null || in.active());
            } else if (jdbc.update("update hostel_blocks set name = ?, gender = ?, warden_user_id = ?, fee_amount = ?, active = ? where id = ?",
                    in.name().trim(), in.gender(), in.wardenUserId(), in.feeAmount(), in.active() == null || in.active(), id) == 0) {
                throw ApiException.notFound("Block");
            }
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("duplicate_block", "A block with this name already exists");
        }
        audit.record("hostel.block_save", "HostelBlock", id, in.name());
        return block(id);
    }

    public Block saveRoom(UUID blockId, UUID roomId, RoomInput in) {
        currentUser.require("hostel.manage");
        block(blockId);
        try {
            if (roomId == null) {
                jdbc.update("insert into hostel_rooms (id, block_id, room_no, floor, capacity, status, created_at) values (?,?,?,?,?,?, now())",
                        UUID.randomUUID(), blockId, in.roomNo().trim().toUpperCase(), in.floor(), in.capacity(), in.status());
            } else {
                jdbc.query("select id from hostel_rooms where id = ? for update", rs -> {
                }, roomId);
                Integer occupied = jdbc.queryForObject("select count(*) from hostel_allocations where room_id = ? and status = 'ACTIVE'", Integer.class, roomId);
                if (occupied != null && occupied > in.capacity()) throw ApiException.rule("below_occupancy", occupied + " students live in this room");
                if (jdbc.update("update hostel_rooms set room_no = ?, floor = ?, capacity = ?, status = ? where id = ? and block_id = ?",
                        in.roomNo().trim().toUpperCase(), in.floor(), in.capacity(), in.status(), roomId, blockId) == 0) throw ApiException.notFound("Room");
            }
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("duplicate_room", "This room number already exists in the block");
        }
        audit.record("hostel.room_save", "HostelBlock", blockId, in.roomNo());
        return block(blockId);
    }

    // ================================================================== allocations

    /** Allocates a bed. The room row is locked so two wardens cannot fill the same last bed. */
    public Allocation allocate(AllocateInput in) {
        AuthContext ctx = currentUser.require("hostel.manage");
        Map<String, Object> room = jdbc.queryForList("""
                select r.*, b.gender, b.name block_name, b.fee_amount, b.active block_active from hostel_rooms r join hostel_blocks b on b.id = r.block_id
                where r.id = ? for update of r
                """, in.roomId()).stream().findFirst().orElseThrow(() -> ApiException.notFound("Room"));
        if (!"ACTIVE".equals(room.get("status")) || !Boolean.TRUE.equals(room.get("block_active"))) throw ApiException.rule("room_unavailable", "The room is not open for allocation");
        Integer occupied = jdbc.queryForObject("select count(*) from hostel_allocations where room_id = ? and status = 'ACTIVE'", Integer.class, in.roomId());
        if (occupied != null && occupied >= (Integer) room.get("capacity")) throw ApiException.rule("room_full", "Room " + room.get("room_no") + " is full");
        Map<String, Object> st = jdbc.queryForList("select full_name, gender, status, user_id from students where id = ?", in.studentId()).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Student"));
        if (!"ACTIVE".equals(st.get("status"))) throw ApiException.rule("inactive", "The student is not active");
        String gender = (String) room.get("gender");
        if (!"MIXED".equals(gender) && st.get("gender") != null && !gender.equalsIgnoreCase((String) st.get("gender"))) {
            throw ApiException.rule("gender_mismatch", room.get("block_name") + " is a " + gender.toLowerCase() + " block");
        }
        LocalDate from = in.fromDate() == null ? today() : in.fromDate();
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("""
                    insert into hostel_allocations (id, room_id, student_id, from_date, status, allocated_by, created_at) values (?,?,?,?, 'ACTIVE', ?, now())
                    """, id, in.roomId(), in.studentId(), from, ctx.userId());
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("already_allocated", st.get("full_name") + " already has a hostel room; check out first");
        }
        BigDecimal fee = (BigDecimal) room.get("fee_amount");
        if (fee != null && fee.signum() > 0 && !Boolean.FALSE.equals(in.chargeFee())) {
            UUID ob = charges.charge(in.studentId(), "HOSTEL", "Hostel fee: " + room.get("block_name") + " " + room.get("room_no"), fee, from.plusDays(15), ctx.userId());
            jdbc.update("update hostel_allocations set fee_obligation_id = ? where id = ?", ob, id);
        }
        audit.record("hostel.allocate", "HostelAllocation", id, room.get("block_name") + " " + room.get("room_no") + " " + st.get("full_name"));
        if (st.get("user_id") != null) notifications.notify((UUID) st.get("user_id"), "hostel", "Hostel room allocated: " + room.get("block_name") + " " + room.get("room_no"), null, "/hostel/me");
        return allocation(id);
    }

    public Allocation checkOut(UUID allocationId, LocalDate toDate) {
        AuthContext ctx = currentUser.require("hostel.manage");
        Map<String, Object> a = jdbc.queryForList("select * from hostel_allocations where id = ? for update", allocationId).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Allocation"));
        if (!"ACTIVE".equals(a.get("status"))) throw ApiException.conflict("ended", "The student has already checked out");
        jdbc.update("update hostel_allocations set status = 'ENDED', to_date = ? where id = ?", toDate == null ? today() : toDate, allocationId);
        if (a.get("fee_obligation_id") != null) charges.cancelIfUnpaid((UUID) a.get("fee_obligation_id"), "Hostel check-out", ctx.userId());
        audit.record("hostel.check_out", "HostelAllocation", allocationId, null);
        return allocation(allocationId);
    }

    @Transactional(readOnly = true)
    public List<Allocation> allocations(UUID blockId) {
        currentUser.require("hostel.manage");
        return jdbc.queryForList("""
                select a.id from hostel_allocations a join hostel_rooms r on r.id = a.room_id join students s on s.id = a.student_id
                where a.status = 'ACTIVE' and (cast(? as uuid) is null or r.block_id = ?) order by r.room_no, s.full_name
                """, UUID.class, blockId, blockId).stream().map(this::allocation).toList();
    }

    @Transactional(readOnly = true)
    public MyHostel mine() {
        AuthContext ctx = currentUser.get();
        UUID id = jdbc.queryForList("""
                select a.id from hostel_allocations a join students s on s.id = a.student_id where s.user_id = ? and a.status = 'ACTIVE'
                """, UUID.class, ctx.userId()).stream().findFirst().orElse(null);
        if (id == null) return new MyHostel(null, List.of(), null, List.of());
        Allocation a = allocation(id);
        List<String> mates = jdbc.queryForList("""
                select s.full_name from hostel_allocations x join students s on s.id = x.student_id where x.room_id = ? and x.status = 'ACTIVE' and x.id <> ?
                order by s.full_name
                """, String.class, a.roomId(), id);
        String warden = jdbc.queryForList("""
                select u.display_name from hostel_rooms r join hostel_blocks b on b.id = r.block_id join users u on u.id = b.warden_user_id where r.id = ?
                """, String.class, a.roomId()).stream().findFirst().orElse(null);
        List<Maintenance> reqs = jdbc.query(maintenanceSql() + " where m.reported_by = ? order by m.created_at desc limit 20", (rs, i) -> maintenance(rs), ctx.userId());
        return new MyHostel(a, mates, warden, reqs);
    }

    /** True when the user is a student with an active hostel allocation (used by visitor rules). */
    public boolean isResident(UUID userId) {
        Integer n = jdbc.queryForObject("""
                select count(*) from hostel_allocations a join students s on s.id = a.student_id where s.user_id = ? and a.status = 'ACTIVE'
                """, Integer.class, userId);
        return n != null && n > 0;
    }

    // ================================================================== maintenance

    public Maintenance report(MaintenanceInput in) {
        AuthContext ctx = currentUser.get();
        UUID room = jdbc.queryForList("""
                select a.room_id from hostel_allocations a join students s on s.id = a.student_id where s.user_id = ? and a.status = 'ACTIVE'
                """, UUID.class, ctx.userId()).stream().findFirst().orElseThrow(() -> ApiException.forbidden("Only residents can report room problems"));
        UUID id = UUID.randomUUID();
        jdbc.update("insert into hostel_maintenance (id, room_id, reported_by, description, created_at) values (?,?,?,?, now())", id, room, ctx.userId(), in.description().trim());
        jdbc.queryForList("""
                select b.warden_user_id from hostel_rooms r join hostel_blocks b on b.id = r.block_id where r.id = ? and b.warden_user_id is not null
                """, UUID.class, room).forEach(w -> notifications.notify(w, "hostel", "Room problem reported", in.description(), "/hostel"));
        audit.record("hostel.maintenance_report", "HostelMaintenance", id, null);
        return jdbc.query(maintenanceSql() + " where m.id = ?", (rs, i) -> maintenance(rs), id).get(0);
    }

    @Transactional(readOnly = true)
    public List<Maintenance> maintenanceList(boolean openOnly) {
        currentUser.require("hostel.manage");
        return jdbc.query(maintenanceSql() + " where (not ? or m.status <> 'RESOLVED') order by m.created_at desc limit 300", (rs, i) -> maintenance(rs), openOnly);
    }

    public Maintenance updateMaintenance(UUID id, MaintenanceUpdate in) {
        currentUser.require("hostel.manage");
        if (jdbc.update("""
                update hostel_maintenance set status = ?, resolution = coalesce(?, resolution), resolved_at = case when ? = 'RESOLVED' then now() else null end
                where id = ? and status <> 'RESOLVED'
                """, in.status(), blank(in.resolution()), in.status(), id) == 0) throw ApiException.conflict("closed", "The request is already resolved or does not exist");
        Maintenance m = jdbc.query(maintenanceSql() + " where m.id = ?", (rs, i) -> maintenance(rs), id).get(0);
        jdbc.queryForList("select reported_by from hostel_maintenance where id = ?", UUID.class, id).forEach(u ->
                notifications.notify(u, "hostel", "Room request " + in.status().toLowerCase().replace('_', ' '), in.resolution(), "/hostel/me"));
        audit.record("hostel.maintenance_update", "HostelMaintenance", id, in.status());
        return m;
    }

    // ================================================================== helpers

    private Block block(UUID id) {
        Map<String, Object> b = jdbc.queryForList("""
                select b.*, u.display_name warden from hostel_blocks b left join users u on u.id = b.warden_user_id where b.id = ?
                """, id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Block"));
        List<Room> rooms = jdbc.query("select * from hostel_rooms where block_id = ? order by floor nulls first, room_no", (rs, i) -> {
            UUID rid = rs.getObject("id", UUID.class);
            List<String> residents = jdbc.queryForList("""
                    select s.full_name from hostel_allocations a join students s on s.id = a.student_id where a.room_id = ? and a.status = 'ACTIVE' order by s.full_name
                    """, String.class, rid);
            return new Room(rid, rs.getString("room_no"), (Integer) rs.getObject("floor"), rs.getInt("capacity"), residents.size(), rs.getString("status"), residents);
        }, id);
        return new Block(id, (String) b.get("name"), (String) b.get("gender"), (UUID) b.get("warden_user_id"), (String) b.get("warden"),
                (BigDecimal) b.get("fee_amount"), (Boolean) b.get("active"), rooms.stream().filter(r -> "ACTIVE".equals(r.status())).mapToInt(Room::capacity).sum(),
                rooms.stream().mapToInt(Room::occupied).sum(), rooms);
    }

    private Allocation allocation(UUID id) {
        return jdbc.query("""
                select a.*, s.full_name, s.roll_no, r.room_no, b.name block_name from hostel_allocations a join students s on s.id = a.student_id
                join hostel_rooms r on r.id = a.room_id join hostel_blocks b on b.id = r.block_id where a.id = ?
                """, (rs, i) -> new Allocation(id, rs.getObject("student_id", UUID.class), rs.getString("full_name"), rs.getString("roll_no"),
                rs.getObject("room_id", UUID.class), rs.getString("room_no"), rs.getString("block_name"), rs.getObject("from_date", LocalDate.class),
                rs.getObject("to_date", LocalDate.class), rs.getString("status"), rs.getObject("fee_obligation_id", UUID.class)), id).get(0);
    }

    private static String maintenanceSql() {
        return """
                select m.*, r.room_no, b.name block_name, u.display_name reporter from hostel_maintenance m join hostel_rooms r on r.id = m.room_id
                join hostel_blocks b on b.id = r.block_id join users u on u.id = m.reported_by
                """;
    }

    private static Maintenance maintenance(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Maintenance(rs.getObject("id", UUID.class), rs.getObject("room_id", UUID.class), rs.getString("room_no"), rs.getString("block_name"),
                rs.getString("reporter"), rs.getString("description"), rs.getString("status"), rs.getString("resolution"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("resolved_at") == null ? null : rs.getTimestamp("resolved_at").toInstant());
    }

    private LocalDate today() {
        return LocalDate.now(props.zone());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
