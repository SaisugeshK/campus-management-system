package com.college.finance;

import com.college.finance.FinanceDtos.*;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.policy.PolicyService;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.shared.sequence.SequenceService;
import com.college.students.Student;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Payments (PLAN.md 6.7). Online payments start as INITIATED and become SUCCEEDED only through a signed provider
 * callback that is deduplicated by event id and verified against the provider's own record — never because the
 * browser says so. Offline payments are recorded by an accountant. Every success posts ledger entries, updates the
 * obligations it pays and issues exactly one receipt. The MOCK provider is a sandbox (production refuses to start
 * with it).
 */
@Service
@Transactional
public class PaymentService {

    static final String MOCK = "MOCK";

    private final Ledger ledger;
    private final PaymentQueries queries;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final SequenceService sequences;
    private final PolicyService policy;
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final AppProperties props;

    public PaymentService(Ledger ledger, PaymentQueries queries, CurrentUser currentUser, AuditService audit,
                          NotificationService notifications, SequenceService sequences, PolicyService policy,
                          JdbcTemplate jdbc, JsonMapper json, AppProperties props) {
        this.ledger = ledger;
        this.queries = queries;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.sequences = sequences;
        this.policy = policy;
        this.jdbc = jdbc;
        this.json = json;
        this.props = props;
    }

    // ================================================================== online (sandbox gateway)

    public InitiateResult initiate(InitiateInput in) {
        AuthContext ctx = currentUser.get();
        Student s = ledger.student(in.studentId());
        if (!ledger.canPay(ctx, s)) throw ApiException.notFound("Student");
        if (!sandboxEnabled()) throw ApiException.rule("payments_unavailable", "Online payments are not available");
        // Same key → same attempt (a double click or a retried request never creates a second payment).
        List<Map<String, Object>> existing = jdbc.queryForList("select id, student_id, provider_ref, amount, currency, status from payments where idempotency_key = ?",
                in.idempotencyKey());
        if (!existing.isEmpty()) {
            Map<String, Object> e = existing.get(0);
            if (!s.getId().equals(e.get("student_id"))) throw ApiException.conflict("idempotency_key_reused", "This key belongs to another payment");
            return new InitiateResult((UUID) e.get("id"), (String) e.get("provider_ref"), (BigDecimal) e.get("amount"), (String) e.get("currency"),
                    "/payments/sandbox/" + e.get("provider_ref"), true);
        }
        Map<UUID, BigDecimal> planned = lockPayable(s.getId(), in.obligationIds());
        BigDecimal amount = planned.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        String currency = currencyOf(planned.keySet().iterator().next());
        UUID id = UUID.randomUUID();
        String ref = "SBX-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
        try {
            jdbc.update("""
                    insert into payments (id, student_id, amount, currency, method, provider, provider_ref, idempotency_key, status,
                                          initiated_by, sandbox, created_at, updated_at)
                    values (?,?,?,?, 'ONLINE', ?, ?, ?, 'INITIATED', ?, true, now(), now())
                    """, id, s.getId(), amount, currency, MOCK, ref, in.idempotencyKey(), ctx.userId());
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw ApiException.conflict("duplicate_request", "This payment is already being processed; refresh the page");
        }
        planned.forEach((ob, amt) -> jdbc.update("insert into payment_allocations (id, payment_id, obligation_id, amount) values (?,?,?,?)",
                UUID.randomUUID(), id, ob, amt));
        audit.record("payment.initiate", "Payment", id, amount + " " + currency + " (sandbox " + ref + ")");
        return new InitiateResult(id, ref, amount, currency, "/payments/sandbox/" + ref, true);
    }

    @Transactional(readOnly = true)
    public SandboxCheckout sandboxCheckout(String ref) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> p = paymentByRef(ref);
        requirePayer(ctx, p);
        return new SandboxCheckout(ref, (BigDecimal) p.get("amount"), (String) p.get("currency"),
                jdbc.queryForObject("select full_name from students where id = ?", String.class, p.get("student_id")), (String) p.get("status"));
    }

    /**
     * Simulates the gateway: records the outcome on the gateway side, then delivers a signed callback through the same
     * code path a real provider would use.
     */
    public PaymentView sandboxComplete(String ref, String outcome) {
        AuthContext ctx = currentUser.get();
        if (!sandboxEnabled()) throw ApiException.rule("payments_unavailable", "The payment sandbox is disabled");
        Map<String, Object> p = paymentByRef(ref);
        requirePayer(ctx, p);
        if (!"INITIATED".equals(p.get("status"))) return queries.byId((UUID) p.get("id")).orElseThrow();
        jdbc.update("""
                insert into sandbox_gateway_transactions (provider_ref, amount, currency, outcome, settled_at) values (?,?,?,?, now())
                on conflict (provider_ref) do nothing
                """, ref, p.get("amount"), p.get("currency"), outcome);
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("eventId", "evt_" + UUID.randomUUID());
        event.put("providerRef", ref);
        event.put("outcome", outcome);
        event.put("amount", ((BigDecimal) p.get("amount")).toPlainString());
        String body = json.writeValueAsString(event);
        handleCallback(MOCK, body, sign(body));
        return queries.byId((UUID) p.get("id")).orElseThrow();
    }

    /**
     * Provider callback. Returns the outcome recorded for the event. Signature failures and unverifiable events are
     * recorded and never change a payment.
     */
    public String handleCallback(String provider, String body, String signature) {
        if (!MOCK.equals(provider) || !sandboxEnabled()) throw ApiException.notFound("Provider");
        Map<String, Object> event;
        try {
            event = json.readValue(body, Map.class);
        } catch (Exception e) {
            throw ApiException.badRequest("invalid_payload", "Unreadable callback");
        }
        // Signature first: an unsigned or forged callback must not even reserve its event id (that would let a forger
        // block the genuine callback as a "duplicate").
        if (signature == null || !MessageDigest.isEqual(sign(body).getBytes(StandardCharsets.UTF_8), signature.getBytes(StandardCharsets.UTF_8))) {
            audit.recordAs(null, "payment.callback_rejected", "PaymentCallback", null, "Invalid signature");
            return "REJECTED_SIGNATURE";
        }
        String eventId = String.valueOf(event.get("eventId"));
        String ref = String.valueOf(event.get("providerRef"));
        int inserted = jdbc.update("""
                insert into payment_webhook_events (id, provider, event_id, provider_ref, payload, outcome, received_at)
                values (?,?,?,?,?, 'PROCESSING', now()) on conflict (provider, event_id) do nothing
                """, UUID.randomUUID(), provider, eventId, ref, body);
        if (inserted == 0) return "DUPLICATE";
        // Verify with the provider: the gateway's own record must exist and agree on outcome and amount.
        List<Map<String, Object>> gw = jdbc.queryForList("select amount, outcome from sandbox_gateway_transactions where provider_ref = ?", ref);
        if (gw.isEmpty() || !gw.get(0).get("outcome").equals(event.get("outcome"))
                || ((BigDecimal) gw.get(0).get("amount")).compareTo(new BigDecimal(String.valueOf(event.get("amount")))) != 0) {
            return recordOutcome(provider, eventId, "REJECTED_VERIFICATION");
        }
        List<Map<String, Object>> rows = jdbc.queryForList("select id, status, amount from payments where provider_ref = ? for update", ref);
        if (rows.isEmpty()) return recordOutcome(provider, eventId, "IGNORED");
        UUID paymentId = (UUID) rows.get(0).get("id");
        String status = (String) rows.get(0).get("status");
        if ("SUCCESS".equals(event.get("outcome"))) {
            if ("SUCCEEDED".equals(status)) return recordOutcome(provider, eventId, "IGNORED");
            applySuccess(paymentId, null);
        } else {
            if (!"INITIATED".equals(status)) return recordOutcome(provider, eventId, "IGNORED");
            jdbc.update("update payments set status = 'FAILED', failure_reason = 'Declined by the payment provider', completed_at = now(), updated_at = now(), version = version + 1 where id = ?",
                    paymentId);
            audit.recordAs(null, "payment.fail", "Payment", paymentId, "Declined (" + ref + ")");
        }
        return recordOutcome(provider, eventId, "APPLIED");
    }

    // ================================================================== offline

    public PaymentView recordOffline(OfflinePaymentInput in) {
        AuthContext ctx = currentUser.require("payments.record");
        Student s = ledger.student(in.studentId());
        List<UUID> existing = jdbc.queryForList("select id from payments where idempotency_key = ?", UUID.class, in.idempotencyKey());
        if (!existing.isEmpty()) return queries.byId(existing.get(0)).orElseThrow();
        Map<UUID, BigDecimal> planned = lockPayable(s.getId(), in.obligationIds());
        String currency = currencyOf(planned.keySet().iterator().next());
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into payments (id, student_id, amount, currency, method, provider, idempotency_key, status, reference_note,
                                      initiated_by, sandbox, created_at, updated_at)
                values (?,?,?,?,?, 'OFFLINE', ?, 'INITIATED', ?, ?, false, now(), now())
                """, id, s.getId(), in.amount(), currency, in.method(), in.idempotencyKey(), in.reference(), ctx.userId());
        planned.forEach((ob, amt) -> jdbc.update("insert into payment_allocations (id, payment_id, obligation_id, amount) values (?,?,?,?)",
                UUID.randomUUID(), id, ob, amt));
        applySuccess(id, ctx.userId());
        return queries.byId(id).orElseThrow();
    }

    // ================================================================== reads

    @Transactional(readOnly = true)
    public PaymentView get(UUID id) {
        AuthContext ctx = currentUser.get();
        PaymentView p = queries.byId(id).orElseThrow(() -> ApiException.notFound("Payment"));
        ledger.requireView(ctx, ledger.student(p.studentId()));
        return p;
    }

    @Transactional(readOnly = true)
    public List<PaymentView> search(String status, LocalDate from, LocalDate to) {
        AuthContext ctx = currentUser.get();
        if (!ctx.has("fees.manage") && !ctx.has("finance.reconcile")) throw ApiException.forbidden("Not allowed");
        ZoneId zone = props.zone();
        LocalDate f = from == null ? LocalDate.now(zone).minusDays(30) : from;
        LocalDate t = to == null ? LocalDate.now(zone) : to;
        return queries.search(status == null || status.isBlank() ? null : status, f.atStartOfDay(zone).toInstant(), t.plusDays(1).atStartOfDay(zone).toInstant());
    }

    @Transactional(readOnly = true)
    public ReceiptView receipt(UUID receiptId) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> r = jdbc.queryForList("""
                select r.id, r.receipt_no, r.payment_id, r.student_id, r.amount, r.currency, r.issued_at, p.method, p.provider_ref, p.sandbox,
                       s.full_name, s.roll_no, pr.code || ' ' || b.name prog
                from receipts r join payments p on p.id = r.payment_id join students s on s.id = r.student_id
                join batches b on b.id = s.batch_id join programs pr on pr.id = b.program_id where r.id = ?
                """, receiptId).stream().findFirst().orElseThrow(() -> ApiException.notFound("Receipt"));
        ledger.requireView(ctx, ledger.student((UUID) r.get("student_id")));
        List<ReceiptLine> lines = new ArrayList<>(jdbc.query("""
                select o.description, a.amount from payment_allocations a join fee_obligations o on o.id = a.obligation_id where a.payment_id = ? order by o.due_date
                """, (rs, i) -> new ReceiptLine(rs.getString(1), rs.getBigDecimal(2)), r.get("payment_id")));
        BigDecimal allocated = lines.stream().map(ReceiptLine::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal rest = ((BigDecimal) r.get("amount")).subtract(allocated);
        if (rest.signum() > 0) lines.add(new ReceiptLine("Advance / credit on account", rest));
        String college = jdbc.queryForObject("select name from colleges order by created_at limit 1", String.class);
        return new ReceiptView((UUID) r.get("id"), (String) r.get("receipt_no"), (UUID) r.get("payment_id"), (String) r.get("full_name"),
                (String) r.get("roll_no"), (String) r.get("prog"), (BigDecimal) r.get("amount"), (String) r.get("currency"), (String) r.get("method"),
                (String) r.get("provider_ref"), ((Timestamp) r.get("issued_at")).toInstant(), lines, college, Boolean.TRUE.equals(r.get("sandbox")));
    }

    // ================================================================== reconciliation

    /** Compares one day's successful payments with the gateway's settlement records and the ledger. */
    @Transactional(readOnly = true)
    public Reconciliation reconciliation(LocalDate date) {
        currentUser.require("finance.reconcile");
        ZoneId zone = props.zone();
        Timestamp from = Timestamp.from(date.atStartOfDay(zone).toInstant());
        Timestamp to = Timestamp.from(date.plusDays(1).atStartOfDay(zone).toInstant());
        Map<String, ReconRow> rows = new LinkedHashMap<>();
        jdbc.query("""
                select p.provider_ref, p.id, s.full_name, p.method, p.amount, g.amount,
                       (select -coalesce(sum(l.amount), 0) from ledger_entries l where l.payment_id = p.id and l.entry_type = 'PAYMENT'),
                       p.reconciled, p.provider
                from payments p join students s on s.id = p.student_id left join sandbox_gateway_transactions g on g.provider_ref = p.provider_ref
                where p.status = 'SUCCEEDED' and p.completed_at >= ? and p.completed_at < ? order by p.completed_at
                """, rs -> {
            BigDecimal pay = rs.getBigDecimal(5);
            BigDecimal gw = rs.getBigDecimal(6);
            BigDecimal led = rs.getBigDecimal(7);
            boolean online = MOCK.equals(rs.getString(9));
            String status = online && gw == null ? "MISSING_AT_GATEWAY"
                    : online && gw.compareTo(pay) != 0 ? "AMOUNT_MISMATCH"
                    : led.compareTo(pay) != 0 ? "LEDGER_MISMATCH" : "MATCHED";
            String key = rs.getString(1) == null ? rs.getString(2) : rs.getString(1);
            rows.put(key, new ReconRow(rs.getString(1), (UUID) rs.getObject(2), rs.getString(3), rs.getString(4), pay, gw, led, status, rs.getBoolean(8)));
        }, from, to);
        // Gateway successes with no successful payment on our side (e.g. a lost callback).
        jdbc.query("""
                select g.provider_ref, p.id, s.full_name, g.amount, p.status from sandbox_gateway_transactions g
                left join payments p on p.provider_ref = g.provider_ref left join students s on s.id = p.student_id
                where g.outcome = 'SUCCESS' and g.settled_at >= ? and g.settled_at < ? and (p.id is null or p.status <> 'SUCCEEDED')
                """, rs -> {
            rows.put(rs.getString(1), new ReconRow(rs.getString(1), (UUID) rs.getObject(2), rs.getString(3), "ONLINE", null, rs.getBigDecimal(4),
                    BigDecimal.ZERO, "MISSING_IN_LEDGER", false));
        }, from, to);
        int matched = (int) rows.values().stream().filter(r -> "MATCHED".equals(r.status())).count();
        BigDecimal collected = rows.values().stream().filter(r -> r.paymentAmount() != null).map(ReconRow::paymentAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Reconciliation(date, matched, rows.size() - matched, collected, List.copyOf(rows.values()));
    }

    public Reconciliation markReconciled(LocalDate date) {
        AuthContext ctx = currentUser.require("finance.reconcile");
        Reconciliation r = reconciliation(date);
        List<UUID> ids = r.rows().stream().filter(x -> "MATCHED".equals(x.status()) && !x.reconciled() && x.paymentId() != null).map(ReconRow::paymentId).toList();
        for (UUID id : ids) jdbc.update("update payments set reconciled = true, reconciled_at = now(), updated_at = now() where id = ?", id);
        audit.record("payment.reconcile", "Reconciliation", date.toString(), ids.size() + " payment(s) reconciled; " + r.mismatched() + " exception(s)",
                Map.of("by", ctx.userId()));
        return reconciliation(date);
    }

    /** Unfinished online attempts expire; a late successful callback still applies (money is never lost). */
    public int expireStale() {
        int minutes = policy.getInt("finance.payment_expiry_minutes", 30);
        return jdbc.update("""
                update payments set status = 'EXPIRED', updated_at = now(), version = version + 1
                where status = 'INITIATED' and provider = 'MOCK' and created_at < ?
                """, Timestamp.from(Instant.now().minus(minutes, ChronoUnit.MINUTES)));
    }

    // ================================================================== internals

    /** Applies a successful payment exactly once: allocations, ledger, obligation totals, receipt, notification. */
    void applySuccess(UUID paymentId, UUID actor) {
        Map<String, Object> p = jdbc.queryForMap("select student_id, amount, currency, status, initiated_by from payments where id = ? for update", paymentId);
        if ("SUCCEEDED".equals(p.get("status"))) return;
        UUID studentId = (UUID) p.get("student_id");
        String currency = (String) p.get("currency");
        BigDecimal remaining = (BigDecimal) p.get("amount");
        List<Map<String, Object>> allocations = jdbc.queryForList("""
                select a.id, a.obligation_id, a.amount from payment_allocations a join fee_obligations o on o.id = a.obligation_id
                where a.payment_id = ? order by o.due_date, o.id
                """, paymentId);
        for (Map<String, Object> a : allocations) {
            UUID ob = (UUID) a.get("obligation_id");
            BigDecimal outstanding = ledger.lockOutstanding(ob);
            BigDecimal apply = ((BigDecimal) a.get("amount")).min(outstanding.max(BigDecimal.ZERO)).min(remaining);
            if (apply.signum() > 0) {
                String desc = jdbc.queryForObject("select description from fee_obligations where id = ?", String.class, ob);
                ledger.post(studentId, "PAYMENT", apply.negate(), currency, ob, paymentId, null, "Payment: " + desc, actor);
                ledger.adjust(ob, apply, BigDecimal.ZERO);
                jdbc.update("update payment_allocations set amount = ? where id = ?", apply, a.get("id"));
                remaining = remaining.subtract(apply);
            } else {
                jdbc.update("delete from payment_allocations where id = ?", a.get("id"));
            }
        }
        if (remaining.signum() > 0) {
            ledger.post(studentId, "PAYMENT", remaining.negate(), currency, null, paymentId, null, "Advance / credit on account", actor);
        }
        jdbc.update("update payments set status = 'SUCCEEDED', completed_at = now(), failure_reason = null, updated_at = now(), version = version + 1 where id = ?",
                paymentId);
        int year = LocalDate.now(props.zone()).getYear();
        String receiptNo = sequences.format("RCPT-" + year + "-", 6, sequences.next("receipt_no." + year));
        jdbc.update("insert into receipts (id, receipt_no, payment_id, student_id, amount, currency, issued_at) values (?,?,?,?,?,?, now())",
                UUID.randomUUID(), receiptNo, paymentId, studentId, p.get("amount"), currency);
        audit.recordAs(actor, "payment.succeed", "Payment", paymentId, p.get("amount") + " " + currency + ", receipt " + receiptNo);
        List<UUID> notify = new ArrayList<>(jdbc.queryForList("select user_id from students where id = ? and user_id is not null", UUID.class, studentId));
        if (p.get("initiated_by") != null && !notify.contains((UUID) p.get("initiated_by"))) notify.add((UUID) p.get("initiated_by"));
        notifications.notifyAll(notify, "fees", "Payment received: " + p.get("amount") + " " + currency, "Receipt " + receiptNo, "/fees/me");
    }

    /** Locks the selected obligations and returns what is outstanding on each. All must belong to the student. */
    private Map<UUID, BigDecimal> lockPayable(UUID studentId, List<UUID> obligationIds) {
        Map<UUID, BigDecimal> out = new LinkedHashMap<>();
        for (UUID ob : obligationIds.stream().distinct().sorted().toList()) {
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    select student_id, status, amount - paid_amount - concession_amount outstanding from fee_obligations where id = ? for update
                    """, ob);
            if (rows.isEmpty() || !studentId.equals(rows.get(0).get("student_id"))) throw ApiException.badRequest("invalid_obligation", "A selected fee does not belong to this student");
            BigDecimal outstanding = (BigDecimal) rows.get(0).get("outstanding");
            String status = (String) rows.get(0).get("status");
            if (!("OPEN".equals(status) || "PARTIAL".equals(status)) || outstanding.signum() <= 0) {
                throw ApiException.rule("nothing_outstanding", "A selected fee is already settled");
            }
            Integer inFlight = jdbc.queryForObject("""
                    select count(*) from payment_allocations a join payments p on p.id = a.payment_id
                    where a.obligation_id = ? and p.status = 'INITIATED'
                    """, Integer.class, ob);
            if (inFlight != null && inFlight > 0) {
                throw ApiException.conflict("payment_in_progress", "A payment for this fee is already in progress; finish or wait for it to expire");
            }
            out.put(ob, outstanding);
        }
        if (out.isEmpty()) throw ApiException.badRequest("no_obligations", "Select at least one fee");
        return out;
    }

    private String recordOutcome(String provider, String eventId, String outcome) {
        jdbc.update("update payment_webhook_events set outcome = ? where provider = ? and event_id = ?", outcome, provider, eventId);
        return outcome;
    }

    private Map<String, Object> paymentByRef(String ref) {
        return jdbc.queryForList("select id, student_id, amount, currency, status, initiated_by from payments where provider_ref = ?", ref)
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Payment"));
    }

    private void requirePayer(AuthContext ctx, Map<String, Object> p) {
        if (ctx.userId().equals(p.get("initiated_by"))) return;
        if (!ledger.canPay(ctx, ledger.student((UUID) p.get("student_id")))) throw ApiException.notFound("Payment");
    }

    private String currencyOf(UUID obligationId) {
        return jdbc.queryForObject("select currency from fee_obligations where id = ?", String.class, obligationId);
    }

    private boolean sandboxEnabled() {
        return "mock".equalsIgnoreCase(props.payments().provider()) && !props.isProduction();
    }

    /** HMAC-SHA256 of the raw body with the configured webhook secret, hex encoded. */
    String sign(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(props.payments().webhookSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("Cannot sign payment callback", e);
        }
    }
}
