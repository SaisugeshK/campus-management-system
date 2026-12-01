package com.college.library;

import com.college.finance.ModuleCharges;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.policy.PolicyService;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Library (PLAN.md 6.9): catalogue of titles and physical copies, loans (at most one open loan per copy — database
 * constraint), renewals, a reservation queue that holds returned copies for the next reader, and overdue fines.
 * Students' fines are charged through fees (fee head LIBRARY_FINE); staff fines are recorded on the loan.
 */
@Service
@Transactional
public class LibraryService {

    public record TitleInput(@Size(max = 20) String isbn, @NotBlank @Size(max = 400) String title, @Size(max = 400) String authors,
                             @Size(max = 200) String publisher, @Min(1400) @Max(2100) Integer pubYear, @Size(max = 200) String subject) {
    }

    public record CopiesInput(@NotNull @Min(1) @Max(50) Integer count, @Size(max = 100) String location, @Size(max = 20) String accessionPrefix) {
    }

    public record IssueInput(@NotBlank String accessionNo, @NotNull UUID borrowerId) {
    }

    public record ReturnInput(@NotBlank String accessionNo, boolean lost) {
    }

    public record Copy(UUID id, String accessionNo, String location, String status, LocalDate dueOn, String borrowerName) {
    }

    public record Title(UUID id, String isbn, String title, String authors, String publisher, Integer pubYear, String subject, int copies,
                        int available, int waiting, String myReservation, List<Copy> copyList) {
    }

    public record Loan(UUID id, UUID copyId, String accessionNo, UUID titleId, String title, UUID borrowerId, String borrowerName,
                       Instant issuedAt, LocalDate dueOn, Instant returnedAt, int renewals, boolean overdue, long daysOverdue,
                       BigDecimal fineAmount, boolean lost, boolean canRenew) {
    }

    public record Reservation(UUID id, UUID titleId, String title, String status, LocalDate readyUntil, int position, Instant createdAt) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final PolicyService policy;
    private final ModuleCharges charges;
    private final AuditService audit;
    private final NotificationService notifications;
    private final AppProperties props;

    public LibraryService(JdbcTemplate jdbc, CurrentUser currentUser, PolicyService policy, ModuleCharges charges, AuditService audit,
                          NotificationService notifications, AppProperties props) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.policy = policy;
        this.charges = charges;
        this.audit = audit;
        this.notifications = notifications;
        this.props = props;
    }

    // ================================================================== catalogue

    @Transactional(readOnly = true)
    public List<Title> search(String q) {
        AuthContext ctx = requireReader();
        String like = q == null || q.isBlank() ? null : "%" + q.trim().toLowerCase() + "%";
        return jdbc.queryForList("""
                select id from library_titles where cast(? as varchar) is null or lower(title) like ? or lower(coalesce(authors,'')) like ?
                  or isbn = ? or lower(coalesce(subject,'')) like ? order by title limit 200
                """, UUID.class, like, like, like, q == null ? null : q.trim(), like).stream().map(id -> title(ctx, id, false)).toList();
    }

    @Transactional(readOnly = true)
    public Title titleDetail(UUID id) {
        AuthContext ctx = requireReader();
        return title(ctx, id, ctx.has("library.manage"));
    }

    public Title saveTitle(UUID id, TitleInput in) {
        AuthContext ctx = currentUser.require("library.manage");
        try {
            if (id == null) {
                id = UUID.randomUUID();
                jdbc.update("""
                        insert into library_titles (id, isbn, title, authors, publisher, pub_year, subject, created_at, updated_at)
                        values (?,?,?,?,?,?,?, now(), now())
                        """, id, blank(in.isbn()), in.title().trim(), blank(in.authors()), blank(in.publisher()), in.pubYear(), blank(in.subject()));
            } else if (jdbc.update("""
                    update library_titles set isbn = ?, title = ?, authors = ?, publisher = ?, pub_year = ?, subject = ?, updated_at = now() where id = ?
                    """, blank(in.isbn()), in.title().trim(), blank(in.authors()), blank(in.publisher()), in.pubYear(), blank(in.subject()), id) == 0) {
                throw ApiException.notFound("Title");
            }
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("duplicate_isbn", "A title with this ISBN is already in the catalogue");
        }
        audit.record("library.title_save", "LibraryTitle", id, in.title());
        return title(ctx, id, true);
    }

    /** Adds physical copies with consecutive accession numbers (e.g. LIB-00042). */
    public Title addCopies(UUID titleId, CopiesInput in) {
        AuthContext ctx = currentUser.require("library.manage");
        if (jdbc.queryForList("select id from library_titles where id = ?", UUID.class, titleId).isEmpty()) throw ApiException.notFound("Title");
        String prefix = in.accessionPrefix() == null || in.accessionPrefix().isBlank() ? "LIB" : in.accessionPrefix().trim().toUpperCase();
        for (int i = 0; i < in.count(); i++) {
            long n = jdbc.queryForObject("""
                    insert into number_sequences (name, next_value) values (?, 2)
                    on conflict (name) do update set next_value = number_sequences.next_value + 1 returning next_value - 1
                    """, Long.class, "library.accession." + prefix);
            jdbc.update("insert into library_copies (id, title_id, accession_no, location, created_at, updated_at) values (?,?,?,?, now(), now())",
                    UUID.randomUUID(), titleId, prefix + "-" + String.format("%05d", n), blank(in.location()));
        }
        audit.record("library.copies_add", "LibraryTitle", titleId, in.count() + " copies");
        promoteQueue(titleId);
        return title(ctx, titleId, true);
    }

    // ================================================================== loans

    /** Issues a copy to a borrower. Limits per policy; a copy held for someone else can only go to that reader. */
    public Loan issue(IssueInput in) {
        AuthContext ctx = currentUser.require("library.manage");
        Map<String, Object> copy = lockCopy(in.accessionNo());
        UUID copyId = (UUID) copy.get("id");
        UUID titleId = (UUID) copy.get("title_id");
        String status = (String) copy.get("status");
        if (!"AVAILABLE".equals(status) && !"ON_HOLD".equals(status)) throw ApiException.conflict("copy_unavailable", "This copy is " + status.toLowerCase().replace('_', ' '));
        if ("ON_HOLD".equals(status)) {
            UUID heldFor = jdbc.queryForList("select user_id from library_reservations where copy_id = ? and status = 'READY'", UUID.class, copyId)
                    .stream().findFirst().orElse(null);
            if (heldFor != null && !heldFor.equals(in.borrowerId())) throw ApiException.conflict("on_hold", "This copy is held for another reader");
        }
        Borrower b = borrower(in.borrowerId());
        Integer open = jdbc.queryForObject("select count(*) from library_loans where borrower_id = ? and returned_at is null", Integer.class, in.borrowerId());
        int limit = policy.getInt(b.student() ? "library.student_loan_limit" : "library.staff_loan_limit", b.student() ? 3 : 6);
        if (open != null && open >= limit) throw ApiException.rule("loan_limit", b.name() + " already has " + open + " book(s); the limit is " + limit);
        Integer overdue = jdbc.queryForObject("select count(*) from library_loans where borrower_id = ? and returned_at is null and due_on < ?",
                Integer.class, in.borrowerId(), today());
        if (overdue != null && overdue > 0) throw ApiException.rule("has_overdue", b.name() + " has an overdue book; return it first");
        int days = policy.getInt(b.student() ? "library.student_loan_days" : "library.staff_loan_days", b.student() ? 14 : 30);
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("""
                    insert into library_loans (id, copy_id, borrower_id, issued_at, due_on, issued_by) values (?,?,?, now(), ?, ?)
                    """, id, copyId, in.borrowerId(), today().plusDays(days), ctx.userId());
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("copy_on_loan", "This copy is already on loan");
        }
        jdbc.update("update library_copies set status = 'ON_LOAN', updated_at = now(), version = version + 1 where id = ?", copyId);
        jdbc.update("update library_reservations set status = 'FULFILLED', updated_at = now() where title_id = ? and user_id = ? and status in ('WAITING','READY')",
                titleId, in.borrowerId());
        audit.record("library.issue", "LibraryLoan", id, in.accessionNo() + " to " + b.name());
        return loan(ctx, id);
    }

    /** Returns a copy (or records it lost). Overdue days are fined; the copy goes to the next reader in the queue. */
    public Loan returnCopy(ReturnInput in) {
        AuthContext ctx = currentUser.require("library.manage");
        Map<String, Object> copy = lockCopy(in.accessionNo());
        UUID copyId = (UUID) copy.get("id");
        Map<String, Object> loan = jdbc.queryForList("select * from library_loans where copy_id = ? and returned_at is null for update", copyId)
                .stream().findFirst().orElseThrow(() -> ApiException.conflict("not_on_loan", "This copy is not on loan"));
        UUID loanId = (UUID) loan.get("id");
        LocalDate due = ((java.sql.Date) loan.get("due_on")).toLocalDate();
        long late = Math.max(0, ChronoUnit.DAYS.between(due, today()));
        BigDecimal fine = policy.getDecimal("library.fine_per_day", "2.00").multiply(BigDecimal.valueOf(late));
        UUID borrowerId = (UUID) loan.get("borrower_id");
        UUID obligation = null;
        if (fine.signum() > 0) {
            UUID student = jdbc.queryForList("select id from students where user_id = ?", UUID.class, borrowerId).stream().findFirst().orElse(null);
            String title = jdbc.queryForObject("select title from library_titles where id = ?", String.class, copy.get("title_id"));
            if (student != null) {
                obligation = charges.charge(student, "LIBRARY_FINE", "Library fine: " + title + " (" + late + " day(s) late)", fine, today().plusDays(14), ctx.userId());
            }
        }
        jdbc.update("""
                update library_loans set returned_at = now(), returned_to = ?, fine_amount = ?, fine_obligation_id = ?, lost = ?, version = version + 1 where id = ?
                """, ctx.userId(), fine, obligation, in.lost(), loanId);
        if (in.lost()) {
            jdbc.update("update library_copies set status = 'LOST', updated_at = now(), version = version + 1 where id = ?", copyId);
        } else {
            jdbc.update("update library_copies set status = 'AVAILABLE', updated_at = now(), version = version + 1 where id = ?", copyId);
            promoteQueue((UUID) copy.get("title_id"));
        }
        audit.record(in.lost() ? "library.lost" : "library.return", "LibraryLoan", loanId, in.accessionNo() + (fine.signum() > 0 ? " fine " + fine : ""));
        return loan(ctx, loanId);
    }

    /** The borrower (or library staff) renews: not when overdue, not past the limit, not while someone is waiting. */
    public Loan renew(UUID loanId) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> l = jdbc.queryForList("""
                select l.*, c.title_id from library_loans l join library_copies c on c.id = l.copy_id where l.id = ? for update of l
                """, loanId).stream().findFirst().orElseThrow(() -> ApiException.notFound("Loan"));
        UUID borrowerId = (UUID) l.get("borrower_id");
        if (!ctx.isUser(borrowerId) && !ctx.has("library.manage")) throw ApiException.notFound("Loan");
        if (l.get("returned_at") != null) throw ApiException.conflict("returned", "The book has been returned");
        LocalDate due = ((java.sql.Date) l.get("due_on")).toLocalDate();
        if (due.isBefore(today())) throw ApiException.rule("overdue", "Overdue books cannot be renewed; return it to the library");
        int max = policy.getInt("library.max_renewals", 2);
        if ((Integer) l.get("renewals") >= max) throw ApiException.rule("renewal_limit", "This loan has been renewed " + max + " times already");
        Integer waiting = jdbc.queryForObject("select count(*) from library_reservations where title_id = ? and status = 'WAITING' and user_id <> ?",
                Integer.class, l.get("title_id"), borrowerId);
        if (waiting != null && waiting > 0) throw ApiException.rule("reserved", "Another reader is waiting for this book");
        Borrower b = borrower(borrowerId);
        int days = policy.getInt(b.student() ? "library.student_loan_days" : "library.staff_loan_days", b.student() ? 14 : 30);
        jdbc.update("update library_loans set due_on = ?, renewals = renewals + 1, version = version + 1 where id = ?", today().plusDays(days), loanId);
        audit.record("library.renew", "LibraryLoan", loanId, null);
        return loan(ctx, loanId);
    }

    @Transactional(readOnly = true)
    public List<Loan> myLoans() {
        AuthContext ctx = currentUser.get();
        return jdbc.queryForList("select id from library_loans where borrower_id = ? order by returned_at nulls first, issued_at desc limit 100",
                UUID.class, ctx.userId()).stream().map(id -> loan(ctx, id)).toList();
    }

    @Transactional(readOnly = true)
    public List<Loan> loans(boolean overdueOnly, UUID borrowerId) {
        AuthContext ctx = currentUser.require("library.manage");
        return jdbc.queryForList("""
                select id from library_loans where returned_at is null and (not ? or due_on < ?) and (cast(? as uuid) is null or borrower_id = ?)
                order by due_on limit 500
                """, UUID.class, overdueOnly, today(), borrowerId, borrowerId).stream().map(id -> loan(ctx, id)).toList();
    }

    // ================================================================== reservations

    public Reservation reserve(UUID titleId) {
        AuthContext ctx = requireReader();
        Title t = title(ctx, titleId, false);
        if (t.copies() == 0) throw ApiException.rule("no_copies", "The library has no copies of this title");
        Integer onLoan = jdbc.queryForObject("""
                select count(*) from library_loans l join library_copies c on c.id = l.copy_id where c.title_id = ? and l.borrower_id = ? and l.returned_at is null
                """, Integer.class, titleId, ctx.userId());
        if (onLoan != null && onLoan > 0) throw ApiException.rule("already_borrowed", "You already have this book");
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("insert into library_reservations (id, title_id, user_id, status, created_at, updated_at) values (?,?,?, 'WAITING', now(), now())",
                    id, titleId, ctx.userId());
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("already_reserved", "You have already reserved this book");
        }
        audit.record("library.reserve", "LibraryTitle", titleId, null);
        promoteQueue(titleId);
        return myReservations().stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow();
    }

    public void cancelReservation(UUID id) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> r = jdbc.queryForList("select * from library_reservations where id = ? for update", id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Reservation"));
        if (!ctx.isUser((UUID) r.get("user_id")) && !ctx.has("library.manage")) throw ApiException.notFound("Reservation");
        if (!List.of("WAITING", "READY").contains((String) r.get("status"))) throw ApiException.conflict("not_open", "The reservation is closed");
        jdbc.update("update library_reservations set status = 'CANCELLED', updated_at = now() where id = ?", id);
        if (r.get("copy_id") != null) {
            jdbc.update("update library_copies set status = 'AVAILABLE', updated_at = now() where id = ? and status = 'ON_HOLD'", r.get("copy_id"));
        }
        promoteQueue((UUID) r.get("title_id"));
    }

    @Transactional(readOnly = true)
    public List<Reservation> myReservations() {
        AuthContext ctx = currentUser.get();
        return jdbc.query("""
                select r.*, t.title, (select count(*) from library_reservations o where o.title_id = r.title_id and o.status = 'WAITING' and o.created_at <= r.created_at) pos
                from library_reservations r join library_titles t on t.id = r.title_id where r.user_id = ? and r.status in ('WAITING','READY')
                order by r.created_at
                """, (rs, i) -> new Reservation(rs.getObject("id", UUID.class), rs.getObject("title_id", UUID.class), rs.getString("title"),
                rs.getString("status"), rs.getObject("ready_until", LocalDate.class), "READY".equals(rs.getString("status")) ? 0 : rs.getInt("pos"),
                rs.getTimestamp("created_at").toInstant()), ctx.userId());
    }

    /** Puts available copies on hold for the oldest waiting reservations, and tells those readers. */
    void promoteQueue(UUID titleId) {
        while (true) {
            UUID reservation = jdbc.queryForList("""
                    select id from library_reservations where title_id = ? and status = 'WAITING' order by created_at limit 1 for update skip locked
                    """, UUID.class, titleId).stream().findFirst().orElse(null);
            if (reservation == null) return;
            UUID copy = jdbc.queryForList("""
                    select id from library_copies where title_id = ? and status = 'AVAILABLE' order by accession_no limit 1 for update skip locked
                    """, UUID.class, titleId).stream().findFirst().orElse(null);
            if (copy == null) return;
            LocalDate until = today().plusDays(policy.getInt("library.hold_days", 3));
            jdbc.update("update library_copies set status = 'ON_HOLD', updated_at = now() where id = ?", copy);
            jdbc.update("update library_reservations set status = 'READY', copy_id = ?, ready_until = ?, updated_at = now() where id = ?", copy, until, reservation);
            Map<String, Object> r = jdbc.queryForMap("""
                    select r.user_id, t.title from library_reservations r join library_titles t on t.id = r.title_id where r.id = ?
                    """, reservation);
            notifications.notify((UUID) r.get("user_id"), "library", "Ready to collect: " + r.get("title"), "Held for you until " + until, "/library");
        }
    }

    /** Expires holds that were not collected and passes the copy on. */
    @Scheduled(cron = "0 30 1 * * *")
    public int expireHolds() {
        List<Map<String, Object>> expired = jdbc.queryForList("""
                select id, title_id, copy_id from library_reservations where status = 'READY' and ready_until < ? for update skip locked
                """, today());
        for (Map<String, Object> r : expired) {
            jdbc.update("update library_reservations set status = 'EXPIRED', updated_at = now() where id = ?", r.get("id"));
            jdbc.update("update library_copies set status = 'AVAILABLE', updated_at = now() where id = ? and status = 'ON_HOLD'", r.get("copy_id"));
            promoteQueue((UUID) r.get("title_id"));
        }
        return expired.size();
    }

    // ================================================================== helpers

    private record Borrower(boolean student, String name) {
    }

    private Borrower borrower(UUID userId) {
        Map<String, Object> u = jdbc.queryForList("select display_name, status from users where id = ?", userId).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Borrower"));
        if (!"ACTIVE".equals(u.get("status"))) throw ApiException.rule("inactive_borrower", "This account is not active");
        Integer perm = jdbc.queryForObject("""
                select count(*) from user_roles ur join role_permissions rp on rp.role_id = ur.role_id
                where ur.user_id = ? and rp.permission_key = 'library.borrow' and ur.revoked_at is null
                  and ur.valid_from <= current_date and (ur.valid_to is null or ur.valid_to >= current_date)
                """, Integer.class, userId);
        if (perm == null || perm == 0) throw ApiException.rule("not_a_member", "This person is not a library member");
        boolean student = !jdbc.queryForList("select id from students where user_id = ? and status = 'ACTIVE'", UUID.class, userId).isEmpty();
        return new Borrower(student, (String) u.get("display_name"));
    }

    private AuthContext requireReader() {
        AuthContext ctx = currentUser.get();
        if (!ctx.has("library.borrow") && !ctx.has("library.manage")) throw ApiException.forbidden("Library access is for members");
        return ctx;
    }

    private Map<String, Object> lockCopy(String accessionNo) {
        return jdbc.queryForList("select * from library_copies where accession_no = ? for update", accessionNo.trim().toUpperCase()).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Copy " + accessionNo));
    }

    private Title title(AuthContext ctx, UUID id, boolean withCopies) {
        Map<String, Object> t = jdbc.queryForList("""
                select t.*, (select count(*) from library_copies c where c.title_id = t.id and c.status not in ('LOST','WITHDRAWN')) copies,
                  (select count(*) from library_copies c where c.title_id = t.id and c.status = 'AVAILABLE') available,
                  (select count(*) from library_reservations r where r.title_id = t.id and r.status = 'WAITING') waiting,
                  (select r.status from library_reservations r where r.title_id = t.id and r.user_id = ? and r.status in ('WAITING','READY') limit 1) mine
                from library_titles t where t.id = ?
                """, ctx.userId(), id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Title"));
        List<Copy> list = withCopies ? jdbc.query("""
                select c.id, c.accession_no, c.location, c.status, l.due_on, u.display_name from library_copies c
                left join library_loans l on l.copy_id = c.id and l.returned_at is null left join users u on u.id = l.borrower_id
                where c.title_id = ? order by c.accession_no
                """, (rs, i) -> new Copy(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getObject(5, LocalDate.class), rs.getString(6)), id) : List.of();
        return new Title(id, (String) t.get("isbn"), (String) t.get("title"), (String) t.get("authors"), (String) t.get("publisher"),
                (Integer) t.get("pub_year"), (String) t.get("subject"), ((Number) t.get("copies")).intValue(), ((Number) t.get("available")).intValue(),
                ((Number) t.get("waiting")).intValue(), (String) t.get("mine"), list);
    }

    private Loan loan(AuthContext ctx, UUID id) {
        return jdbc.query("""
                select l.*, c.accession_no, c.title_id, t.title, u.display_name from library_loans l join library_copies c on c.id = l.copy_id
                join library_titles t on t.id = c.title_id join users u on u.id = l.borrower_id where l.id = ?
                """, (rs, i) -> mapLoan(ctx, rs), id).get(0);
    }

    private Loan mapLoan(AuthContext ctx, ResultSet rs) throws SQLException {
        LocalDate due = rs.getObject("due_on", LocalDate.class);
        boolean open = rs.getTimestamp("returned_at") == null;
        long overdueDays = open ? Math.max(0, ChronoUnit.DAYS.between(due, today())) : 0;
        int max = policy.getInt("library.max_renewals", 2);
        return new Loan(rs.getObject("id", UUID.class), rs.getObject("copy_id", UUID.class), rs.getString("accession_no"),
                rs.getObject("title_id", UUID.class), rs.getString("title"), rs.getObject("borrower_id", UUID.class), rs.getString("display_name"),
                rs.getTimestamp("issued_at").toInstant(), due, open ? null : rs.getTimestamp("returned_at").toInstant(), rs.getInt("renewals"),
                overdueDays > 0, overdueDays, open ? policy.getDecimal("library.fine_per_day", "2.00").multiply(BigDecimal.valueOf(overdueDays)) : rs.getBigDecimal("fine_amount"),
                rs.getBoolean("lost"), open && overdueDays == 0 && rs.getInt("renewals") < max);
    }

    private LocalDate today() {
        return LocalDate.now(props.zone());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
