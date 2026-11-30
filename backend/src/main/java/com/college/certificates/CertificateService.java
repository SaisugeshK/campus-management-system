package com.college.certificates;

import com.college.approvals.ApprovalEffectHandler;
import com.college.approvals.ApprovalService;
import com.college.approvals.domain.ApprovalRequest;
import com.college.exams.AcademicRecord;
import com.college.finance.FinanceStatus;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.shared.sequence.SequenceService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Bonafide, transcript and transfer certificates (PLAN.md 6.9). Students request; certificate staff issue bonafide
 * certificates and transcripts directly; transfer certificates first pass the TRANSFER_CERTIFICATE approval route and
 * need fees settled. Each certificate keeps a snapshot of what it certifies, a unique serial number and a
 * verification code; the public verification endpoint shows only minimal data. Revocation is recorded, not deleted.
 */
@Service
@Transactional
public class CertificateService {

    static final String TC_REQUEST = "TRANSFER_CERTIFICATE";
    static final String SUBJECT = "CertificateRequest";
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    public record RequestInput(@NotBlank @Pattern(regexp = "BONAFIDE|TRANSCRIPT|TRANSFER") String certType,
                               @NotBlank @Size(max = 500) String purpose, @Min(1) @Max(5) Integer copies) {
    }

    public record DecisionInput(@Size(max = 1000) String note) {
    }

    public record RevokeInput(@NotBlank @Size(max = 1000) String reason) {
    }

    public record RequestView(UUID id, UUID studentId, String studentName, String rollNo, String certType, String purpose, int copies,
                              String status, String decisionNote, Instant createdAt, Instant decidedAt, UUID approvalRequestId,
                              UUID certificateId, String serialNo, boolean canIssue, boolean canReject, boolean canCancel,
                              BigDecimal outstandingFees) {
    }

    public record CertificateView(UUID id, String certType, String serialNo, String verificationCode, String status, Instant issuedAt,
                                  String issuedByName, Instant revokedAt, String revokeReason, JsonNode content, boolean canRevoke) {
    }

    public record Verification(String serialNo, String certType, String status, String studentName, String program,
                               LocalDate issuedOn, LocalDate revokedOn) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final ApprovalService approvals;
    private final AcademicRecord record;
    private final FinanceStatus finance;
    private final SequenceService sequences;
    private final AuditService audit;
    private final NotificationService notifications;
    private final JsonMapper json;
    private final AppProperties props;
    private final com.college.shared.security.RateLimiter rateLimiter;

    public CertificateService(JdbcTemplate jdbc, CurrentUser currentUser, @Lazy ApprovalService approvals, AcademicRecord record,
                              FinanceStatus finance, SequenceService sequences, AuditService audit,
                              NotificationService notifications, JsonMapper json, AppProperties props,
                              com.college.shared.security.RateLimiter rateLimiter) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.approvals = approvals;
        this.record = record;
        this.finance = finance;
        this.sequences = sequences;
        this.audit = audit;
        this.notifications = notifications;
        this.json = json;
        this.props = props;
        this.rateLimiter = rateLimiter;
    }

    // ================================================================== student

    public RequestView request(RequestInput in) {
        AuthContext ctx = currentUser.require("certificates.request");
        UUID studentId = jdbc.queryForList("select id from students where user_id = ?", UUID.class, ctx.userId()).stream().findFirst()
                .orElseThrow(() -> ApiException.forbidden("Only students can request these certificates"));
        if ("TRANSCRIPT".equals(in.certType()) && record.transcript(studentId).isEmpty()) {
            throw ApiException.rule("no_results", "There are no published results to put on a transcript yet");
        }
        Integer open = jdbc.queryForObject("""
                select count(*) from certificate_requests where student_id = ? and cert_type = ? and status in ('SUBMITTED','IN_APPROVAL','APPROVED')
                """, Integer.class, studentId, in.certType());
        if (open != null && open > 0) throw ApiException.conflict("already_requested", "You already have an open request for this certificate");
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into certificate_requests (id, student_id, cert_type, purpose, copies, requested_by, created_at, updated_at)
                values (?,?,?,?,?,?, now(), now())
                """, id, studentId, in.certType(), in.purpose().trim(), in.copies() == null ? 1 : in.copies(), ctx.userId());
        if ("TRANSFER".equals(in.certType())) {
            ApprovalRequest ar = approvals.submitForSubject(TC_REQUEST, "Transfer certificate: " + studentName(studentId), departmentOf(studentId),
                    null, Map.of("description", in.purpose().trim()), SUBJECT, id);
            jdbc.update("update certificate_requests set status = 'IN_APPROVAL', approval_request_id = ? where id = ? and status = 'SUBMITTED'", ar.getId(), id);
        } else {
            notifications.notifyRole("OFFICE_STAFF", null, "certificate", "Certificate requested: " + label(in.certType()), studentName(studentId), "/certificates/requests");
        }
        audit.record("certificate.request", SUBJECT, id, in.certType());
        return view(ctx, id);
    }

    @Transactional(readOnly = true)
    public List<RequestView> mine() {
        AuthContext ctx = currentUser.get();
        return jdbc.queryForList("""
                select r.id from certificate_requests r join students s on s.id = r.student_id where s.user_id = ? order by r.created_at desc
                """, UUID.class, ctx.userId()).stream().map(id -> view(ctx, id)).toList();
    }

    public RequestView cancel(UUID id) {
        AuthContext ctx = currentUser.get();
        RequestView r = lockedView(ctx, id);
        if (!r.canCancel()) throw ApiException.rule("cannot_cancel", "This request can no longer be cancelled");
        if (r.approvalRequestId() != null && "IN_APPROVAL".equals(r.status())) approvals.cancelForSubject(r.approvalRequestId(), "Withdrawn by the student");
        jdbc.update("update certificate_requests set status = 'CANCELLED', updated_at = now(), version = version + 1 where id = ?", id);
        audit.record("certificate.cancel", SUBJECT, id, r.certType());
        return view(ctx, id);
    }

    // ================================================================== office

    @Transactional(readOnly = true)
    public List<RequestView> queue(String status) {
        AuthContext ctx = currentUser.require("certificates.issue");
        return jdbc.queryForList("""
                select id from certificate_requests where (cast(? as varchar) is null and status in ('SUBMITTED','IN_APPROVAL','APPROVED')) or status = ?
                order by created_at limit 300
                """, UUID.class, status, status).stream().map(id -> view(ctx, id)).toList();
    }

    public RequestView reject(UUID id, DecisionInput in) {
        AuthContext ctx = currentUser.require("certificates.issue");
        RequestView r = lockedView(ctx, id);
        if (!r.canReject()) throw ApiException.rule("invalid_state", "Only submitted or approved requests can be rejected here");
        if (in.note() == null || in.note().isBlank()) throw ApiException.badRequest("note_required", "Tell the student why");
        decide(id, "REJECTED", in.note(), ctx.userId());
        notifyStudent(r.studentId(), label(r.certType()) + " request rejected", in.note());
        return view(ctx, id);
    }

    /** Issues the certificate: a serial number, a verification code and a snapshot of what it certifies. */
    public RequestView issue(UUID id) {
        AuthContext ctx = currentUser.require("certificates.issue");
        RequestView r = lockedView(ctx, id);
        if (!r.canIssue()) {
            throw ApiException.rule("invalid_state", "TRANSFER".equals(r.certType()) && "IN_APPROVAL".equals(r.status())
                    ? "The transfer certificate is still waiting for approval" : "This request cannot be issued");
        }
        if ("TRANSFER".equals(r.certType())) {
            BigDecimal due = finance.outstanding(r.studentId());
            if (due != null && due.signum() > 0) throw ApiException.rule("dues_outstanding", "Fees of " + due + " are outstanding; settle them before issuing a transfer certificate");
        }
        int year = LocalDate.now(props.zone()).getYear();
        String prefix = switch (r.certType()) {
            case "BONAFIDE" -> "BON";
            case "TRANSCRIPT" -> "TRN";
            default -> "TC";
        } + "-" + year;
        String serial = sequences.format(prefix, 5, sequences.next("certificate:" + prefix));
        UUID certId = UUID.randomUUID();
        jdbc.update("""
                insert into certificates (id, request_id, student_id, cert_type, serial_no, verification_code, content, issued_by, issued_at)
                values (?,?,?,?,?,?,?,?, now())
                """, certId, id, r.studentId(), r.certType(), serial, newCode(), json.writeValueAsString(snapshot(r)), ctx.userId());
        if (!"APPROVED".equals(r.status())) decide(id, "APPROVED", null, ctx.userId());
        jdbc.update("update certificate_requests set status = 'ISSUED', updated_at = now(), version = version + 1 where id = ?", id);
        audit.record("certificate.issue", "Certificate", certId, serial);
        notifyStudent(r.studentId(), label(r.certType()) + " issued: " + serial, "You can view and print it from My certificates");
        return view(ctx, id);
    }

    public CertificateView revoke(UUID certificateId, RevokeInput in) {
        AuthContext ctx = currentUser.require("certificates.issue");
        int n = jdbc.update("""
                update certificates set status = 'REVOKED', revoked_by = ?, revoked_at = now(), revoke_reason = ? where id = ? and status = 'VALID'
                """, ctx.userId(), in.reason().trim(), certificateId);
        if (n == 0) throw ApiException.conflict("not_valid", "The certificate does not exist or is already revoked");
        audit.record("certificate.revoke", "Certificate", certificateId, in.reason());
        UUID student = jdbc.queryForObject("select student_id from certificates where id = ?", UUID.class, certificateId);
        notifyStudent(student, "A certificate was revoked", in.reason());
        return certificate(certificateId);
    }

    // ================================================================== viewing and verification

    @Transactional(readOnly = true)
    public CertificateView certificate(UUID id) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> c = jdbc.queryForList("""
                select c.*, u.display_name issuer, s.user_id student_user from certificates c join users u on u.id = c.issued_by
                join students s on s.id = c.student_id where c.id = ?
                """, id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Certificate"));
        boolean issuer = ctx.has("certificates.issue");
        if (!issuer && !ctx.isUser((UUID) c.get("student_user"))) throw ApiException.notFound("Certificate");
        return new CertificateView(id, (String) c.get("cert_type"), (String) c.get("serial_no"), (String) c.get("verification_code"),
                (String) c.get("status"), ts(c.get("issued_at")), (String) c.get("issuer"), ts(c.get("revoked_at")), (String) c.get("revoke_reason"),
                json.readTree((String) c.get("content")), issuer && "VALID".equals(c.get("status")));
    }

    /** Public: confirms a certificate exists and whether it is valid, with minimal personal data. */
    @Transactional(readOnly = true)
    public Verification verify(String code, String ip) {
        rateLimiter.hit("certificate-verify:" + ip, 30, java.time.Duration.ofMinutes(15));
        if (code == null || !code.matches("[A-Z0-9-]{6,20}")) throw ApiException.notFound("Certificate");
        return jdbc.query("""
                select c.serial_no, c.cert_type, c.status, s.full_name, p.name, c.issued_at, c.revoked_at from certificates c
                join students s on s.id = c.student_id join programs p on p.id = s.program_id where c.verification_code = ?
                """, (rs, i) -> new Verification(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                date(rs.getTimestamp(6)), date(rs.getTimestamp(7))), code.replace("-", "").toUpperCase()).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Certificate"));
    }

    /** Certificates of a student, for their record (student, staff who may see the record, certificate staff). */
    @Transactional(readOnly = true)
    public List<RequestView> forStudent(UUID studentId) {
        AuthContext ctx = currentUser.get();
        boolean allowed = ctx.has("certificates.issue") || jdbc.queryForList("select user_id from students where id = ?", UUID.class, studentId)
                .stream().anyMatch(ctx::isUser);
        if (!allowed) throw ApiException.notFound("Student");
        return jdbc.queryForList("select id from certificate_requests where student_id = ? order by created_at desc", UUID.class, studentId)
                .stream().map(id -> view(ctx, id)).toList();
    }

    // ================================================================== approval effect

    void onDecision(UUID requestId, String outcome) {
        String status = switch (outcome) {
            case "APPROVED" -> "APPROVED";
            case "REJECTED" -> "REJECTED";
            case "CANCELLED", "RETURNED" -> "CANCELLED";
            default -> null;
        };
        if (status == null) return;
        int n = jdbc.update("""
                update certificate_requests set status = ?, decided_at = now(), updated_at = now(), version = version + 1
                where id = ? and status = 'IN_APPROVAL'
                """, status, requestId);
        if (n == 0) return;
        UUID student = jdbc.queryForObject("select student_id from certificate_requests where id = ?", UUID.class, requestId);
        notifyStudent(student, "Transfer certificate " + status.toLowerCase(), "APPROVED".equals(status) ? "The office will issue it" : null);
        if ("APPROVED".equals(status)) {
            notifications.notifyRole("OFFICE_STAFF", null, "certificate", "Transfer certificate approved, ready to issue", studentName(student), "/certificates/requests");
        }
    }

    // ================================================================== helpers

    private Map<String, Object> snapshot(RequestView r) {
        Map<String, Object> m = new LinkedHashMap<>();
        jdbc.query("""
                select s.full_name, s.roll_no, s.admission_no, s.admission_date, s.status, s.current_term_no, p.name program, b.name batch,
                       d.name department, (select name from colleges limit 1) college
                from students s join programs p on p.id = s.program_id join batches b on b.id = s.batch_id join departments d on d.id = p.department_id
                where s.id = ?
                """, rs -> {
            m.put("college", rs.getString("college"));
            m.put("studentName", rs.getString("full_name"));
            m.put("rollNo", rs.getString("roll_no"));
            m.put("admissionNo", rs.getString("admission_no"));
            m.put("admissionDate", String.valueOf(rs.getObject("admission_date", LocalDate.class)));
            m.put("program", rs.getString("program"));
            m.put("batch", rs.getString("batch"));
            m.put("department", rs.getString("department"));
            m.put("currentSemester", rs.getInt("current_term_no"));
            m.put("studentStatus", rs.getString("status"));
        }, r.studentId());
        m.put("purpose", r.purpose());
        m.put("issuedOn", LocalDate.now(props.zone()).toString());
        if ("TRANSCRIPT".equals(r.certType())) {
            AcademicRecord.Standing st = record.standing(r.studentId());
            m.put("cgpa", st.cgpa());
            m.put("earnedCredits", st.earnedCredits());
            m.put("lines", record.transcript(r.studentId()));
        }
        if ("TRANSFER".equals(r.certType())) {
            m.put("leavingDate", LocalDate.now(props.zone()).toString());
            m.put("duesCleared", true);
            m.put("conduct", "Good");
        }
        return m;
    }

    private void decide(UUID id, String status, String note, UUID by) {
        jdbc.update("""
                update certificate_requests set status = ?, decision_note = ?, decided_by = ?, decided_at = now(), updated_at = now(), version = version + 1
                where id = ?
                """, status, note == null || note.isBlank() ? null : note.trim(), by, id);
        audit.record("certificate.decide", SUBJECT, id, status);
    }

    private RequestView lockedView(AuthContext ctx, UUID id) {
        if (jdbc.queryForList("select id from certificate_requests where id = ? for update", UUID.class, id).isEmpty()) throw ApiException.notFound("Request");
        return view(ctx, id);
    }

    private RequestView view(AuthContext ctx, UUID id) {
        Map<String, Object> r = jdbc.queryForList("""
                select r.*, s.full_name, s.roll_no, s.user_id student_user, c.id cert_id, c.serial_no from certificate_requests r
                join students s on s.id = r.student_id left join certificates c on c.request_id = r.id where r.id = ?
                """, id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Request"));
        boolean issuer = ctx.has("certificates.issue");
        boolean owner = ctx.isUser((UUID) r.get("student_user"));
        if (!issuer && !owner) throw ApiException.notFound("Request");
        String status = (String) r.get("status");
        String type = (String) r.get("cert_type");
        boolean issuable = "APPROVED".equals(status) || ("SUBMITTED".equals(status) && !"TRANSFER".equals(type));
        UUID student = (UUID) r.get("student_id");
        return new RequestView(id, student, (String) r.get("full_name"), (String) r.get("roll_no"), type, (String) r.get("purpose"),
                (Integer) r.get("copies"), status, (String) r.get("decision_note"), ts(r.get("created_at")), ts(r.get("decided_at")),
                (UUID) r.get("approval_request_id"), (UUID) r.get("cert_id"), (String) r.get("serial_no"),
                issuer && issuable, issuer && ("SUBMITTED".equals(status) || "APPROVED".equals(status)),
                owner && ("SUBMITTED".equals(status) || "IN_APPROVAL".equals(status)),
                issuer && "TRANSFER".equals(type) ? finance.outstanding(student) : null);
    }

    private void notifyStudent(UUID studentId, String title, String body) {
        jdbc.queryForList("select user_id from students where id = ? and user_id is not null", UUID.class, studentId)
                .forEach(u -> notifications.notify(u, "certificate", title, body, "/certificates"));
    }

    private String studentName(UUID studentId) {
        return jdbc.queryForObject("select full_name || ' (' || roll_no || ')' from students where id = ?", String.class, studentId);
    }

    private UUID departmentOf(UUID studentId) {
        return jdbc.queryForObject("select p.department_id from students s join programs p on p.id = s.program_id where s.id = ?", UUID.class, studentId);
    }

    private static String newCode() {
        StringBuilder b = new StringBuilder(10);
        for (int i = 0; i < 10; i++) b.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
        return b.toString();
    }

    static String label(String type) {
        return switch (type) {
            case "BONAFIDE" -> "Bonafide certificate";
            case "TRANSCRIPT" -> "Transcript";
            default -> "Transfer certificate";
        };
    }

    private static Instant ts(Object o) {
        if (o == null) return null;
        if (o instanceof java.sql.Timestamp t) return t.toInstant();
        if (o instanceof java.time.OffsetDateTime d) return d.toInstant();
        return (Instant) o;
    }

    private LocalDate date(java.sql.Timestamp t) {
        return t == null ? null : t.toInstant().atZone(props.zone()).toLocalDate();
    }

    /** TRANSFER_CERTIFICATE route outcome → request status. */
    @Component
    public static class TransferCertificateApproval implements ApprovalEffectHandler {
        private final CertificateService service;

        public TransferCertificateApproval(@Lazy CertificateService service) {
            this.service = service;
        }

        @Override
        public String requestType() {
            return TC_REQUEST;
        }

        @Override
        public void onApproved(ApprovalRequest r) {
            apply(r, "APPROVED");
        }

        @Override
        public void onRejected(ApprovalRequest r) {
            apply(r, "REJECTED");
        }

        @Override
        public void onReturned(ApprovalRequest r) {
            apply(r, "RETURNED");
        }

        @Override
        public void onCancelled(ApprovalRequest r) {
            apply(r, "CANCELLED");
        }

        private void apply(ApprovalRequest r, String outcome) {
            if (SUBJECT.equals(r.getSubjectType()) && r.getSubjectId() != null) service.onDecision(r.getSubjectId(), outcome);
        }
    }
}
