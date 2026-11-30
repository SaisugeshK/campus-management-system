package com.college.procurement;

import com.college.approvals.ApprovalEffectHandler;
import com.college.approvals.ApprovalService;
import com.college.approvals.domain.ApprovalRequest;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.shared.sequence.SequenceService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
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
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Procurement and assets (PLAN.md 6.9). Request, approval, order, receipt and payment are separate steps done by
 * different people: a requester raises a purchase request (PURCHASE approval route, thresholds by amount); procurement
 * records vendor quotes and issues one purchase order for an approved request; receipts are recorded against the
 * order (consumables go into stock, assets get tags); finance records payment only for received goods and never
 * more than the order value.
 */
@Service
@Transactional
public class ProcurementService {

    static final String REQUEST_TYPE = "PURCHASE";
    static final String SUBJECT = "PurchaseRequest";

    public record VendorInput(@NotBlank @Size(max = 200) String name, @Size(max = 20) String gstin, @Size(max = 200) String contact,
                              @Email @Size(max = 254) String email, @Size(max = 32) String phone, Boolean active) {
    }

    public record Vendor(UUID id, String name, String gstin, String contact, String email, String phone, boolean active) {
    }

    public record ItemInput(@NotBlank @Size(max = 300) String description, @NotNull @DecimalMin("0.01") BigDecimal quantity, @Size(max = 20) String unit,
                            @NotNull @DecimalMin("0") BigDecimal estUnitPrice, @NotBlank @Pattern(regexp = "CONSUMABLE|ASSET") String itemType) {
    }

    public record RequestInput(@NotBlank @Size(max = 300) String title, @NotBlank @Size(max = 2000) String justification, UUID departmentId,
                               @NotEmpty @Size(max = 50) List<@Valid ItemInput> items) {
    }

    public record Item(UUID id, int seq, String description, BigDecimal quantity, String unit, BigDecimal estUnitPrice, String itemType, BigDecimal receivedQty) {
    }

    public record Quote(UUID id, UUID vendorId, String vendorName, BigDecimal amount, LocalDate validUntil, String notes) {
    }

    public record Order(UUID id, String poNo, UUID vendorId, String vendorName, BigDecimal amount, String status, BigDecimal paidAmount, Instant issuedAt) {
    }

    public record Request(UUID id, String requestNo, String title, String justification, UUID departmentId, String departmentName, UUID requestedBy,
                          String requestedByName, BigDecimal totalEstimate, String status, UUID approvalRequestId, Instant createdAt, List<Item> items,
                          List<Quote> quotes, Order order, boolean canManage) {
    }

    public record QuoteInput(@NotNull UUID vendorId, @NotNull @DecimalMin("0.01") BigDecimal amount, LocalDate validUntil, @Size(max = 1000) String notes) {
    }

    public record OrderInput(@NotNull UUID quoteId) {
    }

    public record ReceiptLine(@NotNull UUID itemId, @NotNull @DecimalMin("0.01") BigDecimal quantity) {
    }

    public record ReceiptInput(@NotNull LocalDate receivedOn, @NotEmpty List<@Valid ReceiptLine> lines, @Size(max = 1000) String notes,
                               @Size(max = 200) String assetLocation) {
    }

    public record PaymentInput(@NotNull @DecimalMin("0.01") BigDecimal amount, @NotNull LocalDate paidOn, @NotBlank @Size(max = 100) String reference) {
    }

    public record StockItem(UUID id, String name, String unit, BigDecimal quantity, BigDecimal reorderLevel, boolean low) {
    }

    public record IssueStockInput(@NotNull @DecimalMin("0.01") BigDecimal quantity, @NotBlank @Size(max = 200) String reference) {
    }

    public record Asset(UUID id, String tag, String name, String category, String departmentName, String location, String custodianName,
                        LocalDate purchaseDate, BigDecimal cost, String status) {
    }

    public record AssetEventInput(@NotBlank @Pattern(regexp = "MOVED|REPAIR|RETURNED|DISPOSED") String kind, @Size(max = 1000) String note,
                                  @Size(max = 200) String location, @DecimalMin("0") BigDecimal cost) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final ApprovalService approvals;
    private final SequenceService sequences;
    private final AuditService audit;
    private final NotificationService notifications;
    private final AppProperties props;

    public ProcurementService(JdbcTemplate jdbc, CurrentUser currentUser, @Lazy ApprovalService approvals, SequenceService sequences, AuditService audit,
                              NotificationService notifications, AppProperties props) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.approvals = approvals;
        this.sequences = sequences;
        this.audit = audit;
        this.notifications = notifications;
        this.props = props;
    }

    // ================================================================== vendors

    @Transactional(readOnly = true)
    public List<Vendor> vendors() {
        currentUser.require("procurement.manage");
        return jdbc.query("select * from vendors order by name", (rs, i) -> new Vendor(rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getString("gstin"), rs.getString("contact"), rs.getString("email"), rs.getString("phone"), rs.getBoolean("active")));
    }

    public Vendor saveVendor(UUID id, VendorInput in) {
        currentUser.require("procurement.manage");
        try {
            if (id == null) {
                id = UUID.randomUUID();
                jdbc.update("insert into vendors (id, name, gstin, contact, email, phone, active, created_at) values (?,?,?,?,?,?,?, now())",
                        id, in.name().trim(), blank(in.gstin()), blank(in.contact()), blank(in.email()), blank(in.phone()), in.active() == null || in.active());
            } else if (jdbc.update("update vendors set name = ?, gstin = ?, contact = ?, email = ?, phone = ?, active = ? where id = ?",
                    in.name().trim(), blank(in.gstin()), blank(in.contact()), blank(in.email()), blank(in.phone()), in.active() == null || in.active(), id) == 0) {
                throw ApiException.notFound("Vendor");
            }
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("duplicate_vendor", "A vendor with this name already exists");
        }
        audit.record("procurement.vendor_save", "Vendor", id, in.name());
        UUID found = id;
        return vendors().stream().filter(v -> v.id().equals(found)).findFirst().orElseThrow();
    }

    // ================================================================== requests

    public Request raise(RequestInput in) {
        AuthContext ctx = currentUser.require("procurement.request");
        UUID dept = in.departmentId() != null ? in.departmentId()
                : jdbc.queryForList("select department_id from staff where user_id = ?", UUID.class, ctx.userId()).stream().findFirst().orElse(null);
        BigDecimal total = BigDecimal.ZERO;
        for (ItemInput it : in.items()) total = total.add(it.quantity().multiply(it.estUnitPrice()));
        total = total.setScale(2, RoundingMode.HALF_UP);
        UUID id = UUID.randomUUID();
        String no = sequences.format("PR-" + LocalDate.now(props.zone()).getYear(), 5, sequences.next("purchase_request." + LocalDate.now(props.zone()).getYear()));
        jdbc.update("""
                insert into purchase_requests (id, request_no, title, justification, department_id, requested_by, total_estimate, created_at, updated_at)
                values (?,?,?,?,?,?,?, now(), now())
                """, id, no, in.title().trim(), in.justification().trim(), dept, ctx.userId(), total);
        int seq = 1;
        for (ItemInput it : in.items()) {
            jdbc.update("""
                    insert into purchase_request_items (id, request_id, seq, description, quantity, unit, est_unit_price, item_type) values (?,?,?,?,?,?,?,?)
                    """, UUID.randomUUID(), id, seq++, it.description().trim(), it.quantity(), it.unit() == null || it.unit().isBlank() ? "nos" : it.unit().trim(),
                    it.estUnitPrice(), it.itemType());
        }
        ApprovalRequest ar = approvals.submitForSubject(REQUEST_TYPE, no + ": " + in.title().trim(), dept, total,
                Map.of("description", in.justification().trim()), SUBJECT, id);
        jdbc.update("update purchase_requests set approval_request_id = ? where id = ?", ar.getId(), id);
        audit.record("procurement.request", SUBJECT, id, no + " " + total);
        return request(ctx, id);
    }

    @Transactional(readOnly = true)
    public List<Request> list(String status) {
        AuthContext ctx = currentUser.get();
        boolean manager = ctx.has("procurement.manage") || ctx.has("expenses.manage");
        if (!manager && !ctx.has("procurement.request")) throw ApiException.forbidden("No access to purchasing");
        return jdbc.queryForList("""
                select id from purchase_requests where (? or requested_by = ?) and (cast(? as varchar) is null or status = ?) order by created_at desc limit 300
                """, UUID.class, manager, ctx.userId(), status, status).stream().map(id -> request(ctx, id)).toList();
    }

    @Transactional(readOnly = true)
    public Request detail(UUID id) {
        AuthContext ctx = currentUser.get();
        Request r = request(ctx, id);
        if (!r.canManage() && !ctx.isUser(r.requestedBy()) && !ctx.has("expenses.manage")) throw ApiException.notFound("Purchase request");
        return r;
    }

    public Request cancel(UUID id) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> r = lock(id);
        if (!ctx.isUser((UUID) r.get("requested_by")) && !ctx.has("procurement.manage")) throw ApiException.forbidden("Only the requester can cancel");
        if (!List.of("IN_APPROVAL", "RETURNED", "APPROVED").contains((String) r.get("status"))) throw ApiException.rule("cannot_cancel", "Ordered requests cannot be cancelled here");
        if (r.get("approval_request_id") != null && !"APPROVED".equals(r.get("status"))) approvals.cancelForSubject((UUID) r.get("approval_request_id"), "Purchase request cancelled");
        jdbc.update("update purchase_requests set status = 'CANCELLED', updated_at = now(), version = version + 1 where id = ?", id);
        audit.record("procurement.cancel", SUBJECT, id, null);
        return request(ctx, id);
    }

    void onDecision(UUID id, String outcome) {
        String status = switch (outcome) {
            case "APPROVED" -> "APPROVED";
            case "REJECTED" -> "REJECTED";
            case "RETURNED" -> "RETURNED";
            case "CANCELLED", "REVOKED" -> "CANCELLED";
            default -> null;
        };
        if (status == null) return;
        if (jdbc.update("update purchase_requests set status = ?, updated_at = now(), version = version + 1 where id = ? and status in ('IN_APPROVAL','RETURNED','APPROVED')",
                status, id) == 0) return;
        Map<String, Object> r = jdbc.queryForMap("select requested_by, request_no from purchase_requests where id = ?", id);
        notifications.notify((UUID) r.get("requested_by"), "procurement", r.get("request_no") + " " + status.toLowerCase(), null, "/procurement/" + id);
        if ("APPROVED".equals(status)) notifications.notifyRole("RESOURCE_MANAGER", null, "procurement", "Approved for ordering: " + r.get("request_no"), null, "/procurement/" + id);
    }

    // ================================================================== quotes, orders, receipts, payments

    public Request addQuote(UUID requestId, QuoteInput in) {
        AuthContext ctx = currentUser.require("procurement.manage");
        Map<String, Object> r = lock(requestId);
        if (!List.of("IN_APPROVAL", "APPROVED", "RETURNED").contains((String) r.get("status"))) throw ApiException.rule("closed", "Quotes can be added until the order is issued");
        try {
            jdbc.update("insert into vendor_quotes (id, request_id, vendor_id, amount, valid_until, notes, created_at) values (?,?,?,?,?,?, now())",
                    UUID.randomUUID(), requestId, in.vendorId(), in.amount(), in.validUntil(), blank(in.notes()));
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("duplicate_quote", "This vendor has already quoted");
        }
        audit.record("procurement.quote", SUBJECT, requestId, String.valueOf(in.amount()));
        return request(ctx, requestId);
    }

    /** Issues the order on an approved request. An order above the approved estimate needs a new request. */
    public Request issueOrder(UUID requestId, OrderInput in) {
        AuthContext ctx = currentUser.require("procurement.manage");
        Map<String, Object> r = lock(requestId);
        if (!"APPROVED".equals(r.get("status"))) throw ApiException.rule("not_approved", "The purchase request is not approved");
        if (ctx.isUser((UUID) r.get("requested_by"))) throw ApiException.rule("separation", "The requester cannot issue the order for their own request");
        Map<String, Object> q = jdbc.queryForList("select * from vendor_quotes where id = ? and request_id = ?", in.quoteId(), requestId).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Quote"));
        if (q.get("valid_until") != null && ((java.sql.Date) q.get("valid_until")).toLocalDate().isBefore(LocalDate.now(props.zone()))) {
            throw ApiException.rule("quote_expired", "The quote has expired");
        }
        BigDecimal amount = (BigDecimal) q.get("amount");
        if (amount.compareTo((BigDecimal) r.get("total_estimate")) > 0) {
            throw ApiException.rule("over_approved", "The quote is above the approved amount (" + r.get("total_estimate") + "); raise a new request for the difference");
        }
        String po = sequences.format("PO-" + LocalDate.now(props.zone()).getYear(), 5, sequences.next("purchase_order." + LocalDate.now(props.zone()).getYear()));
        jdbc.update("insert into purchase_orders (id, po_no, request_id, vendor_id, quote_id, amount, issued_by, issued_at) values (?,?,?,?,?,?,?, now())",
                UUID.randomUUID(), po, requestId, q.get("vendor_id"), in.quoteId(), amount, ctx.userId());
        jdbc.update("update purchase_requests set status = 'ORDERED', updated_at = now(), version = version + 1 where id = ?", requestId);
        audit.record("procurement.order", SUBJECT, requestId, po + " " + amount);
        return request(ctx, requestId);
    }

    /** Records goods received. Consumables are added to stock; each asset unit gets a tag. */
    public Request receive(UUID requestId, ReceiptInput in) {
        AuthContext ctx = currentUser.require("procurement.manage");
        Map<String, Object> r = lock(requestId);
        Map<String, Object> po = jdbc.queryForList("select * from purchase_orders where request_id = ? for update", requestId).stream().findFirst()
                .orElseThrow(() -> ApiException.rule("no_order", "No purchase order has been issued"));
        if (List.of("RECEIVED", "CANCELLED").contains((String) po.get("status"))) throw ApiException.conflict("closed", "The order is already " + ((String) po.get("status")).toLowerCase());
        UUID receipt = UUID.randomUUID();
        jdbc.update("insert into goods_receipts (id, po_id, received_on, notes, received_by, created_at) values (?,?,?,?,?, now())",
                receipt, po.get("id"), in.receivedOn(), blank(in.notes()), ctx.userId());
        for (ReceiptLine line : in.lines()) {
            Map<String, Object> item = jdbc.queryForList("select * from purchase_request_items where id = ? and request_id = ? for update", line.itemId(), requestId)
                    .stream().findFirst().orElseThrow(() -> ApiException.badRequest("unknown_item", "An item does not belong to this request"));
            BigDecimal remaining = ((BigDecimal) item.get("quantity")).subtract((BigDecimal) item.get("received_qty"));
            if (line.quantity().compareTo(remaining) > 0) throw ApiException.rule("over_receipt", "More received than ordered for " + item.get("description"));
            jdbc.update("insert into goods_receipt_lines (receipt_id, item_id, quantity) values (?,?,?)", receipt, line.itemId(), line.quantity());
            jdbc.update("update purchase_request_items set received_qty = received_qty + ? where id = ?", line.quantity(), line.itemId());
            if ("ASSET".equals(item.get("item_type"))) {
                if (line.quantity().stripTrailingZeros().scale() > 0) throw ApiException.badRequest("whole_units", "Assets are received in whole units");
                BigDecimal unit = (BigDecimal) item.get("est_unit_price");
                for (int i = 0; i < line.quantity().intValue(); i++) {
                    String tag = sequences.format("AST-" + in.receivedOn().getYear(), 5, sequences.next("asset_tag." + in.receivedOn().getYear()));
                    UUID asset = UUID.randomUUID();
                    jdbc.update("""
                            insert into assets (id, tag, name, department_id, location, purchase_date, cost, po_id, status, created_at, updated_at)
                            values (?,?,?,?,?,?,?,?, 'IN_STORE', now(), now())
                            """, asset, tag, item.get("description"), r.get("department_id"), blank(in.assetLocation()), in.receivedOn(), unit, po.get("id"));
                    jdbc.update("insert into asset_events (id, asset_id, kind, note, created_by, created_at) values (?,?, 'ACQUIRED', ?, ?, now())",
                            UUID.randomUUID(), asset, "Received on " + po.get("po_no"), ctx.userId());
                }
            } else {
                String name = (String) item.get("description");
                UUID stock = jdbc.queryForList("select id from stock_items where lower(name) = lower(?)", UUID.class, name).stream().findFirst().orElse(null);
                if (stock == null) {
                    stock = UUID.randomUUID();
                    jdbc.update("insert into stock_items (id, name, unit, created_at, updated_at) values (?,?,?, now(), now())", stock, name, item.get("unit"));
                }
                moveStock(stock, line.quantity(), "RECEIPT", (String) po.get("po_no"), ctx.userId());
            }
        }
        Integer open = jdbc.queryForObject("select count(*) from purchase_request_items where request_id = ? and received_qty < quantity", Integer.class, requestId);
        boolean complete = open == null || open == 0;
        jdbc.update("update purchase_orders set status = ? where id = ?", complete ? "RECEIVED" : "PARTIALLY_RECEIVED", po.get("id"));
        if (complete) jdbc.update("update purchase_requests set status = 'RECEIVED', updated_at = now(), version = version + 1 where id = ?", requestId);
        audit.record("procurement.receive", SUBJECT, requestId, (String) po.get("po_no"));
        return request(ctx, requestId);
    }

    /** Finance pays the vendor: only after goods arrive, never beyond the order value, never by the person who ordered. */
    public Request pay(UUID requestId, PaymentInput in) {
        AuthContext ctx = currentUser.require("expenses.manage");
        Map<String, Object> po = jdbc.queryForList("select * from purchase_orders where request_id = ? for update", requestId).stream().findFirst()
                .orElseThrow(() -> ApiException.rule("no_order", "No purchase order has been issued"));
        if ("ISSUED".equals(po.get("status"))) throw ApiException.rule("not_received", "Record the goods receipt before paying");
        if (ctx.isUser((UUID) po.get("issued_by"))) throw ApiException.rule("separation", "The person who issued the order cannot record its payment");
        BigDecimal after = ((BigDecimal) po.get("paid_amount")).add(in.amount());
        if (after.compareTo((BigDecimal) po.get("amount")) > 0) throw ApiException.rule("overpayment", "Payment would exceed the order value of " + po.get("amount"));
        jdbc.update("insert into vendor_payments (id, po_id, amount, paid_on, reference, recorded_by, created_at) values (?,?,?,?,?,?, now())",
                UUID.randomUUID(), po.get("id"), in.amount(), in.paidOn(), in.reference().trim(), ctx.userId());
        jdbc.update("update purchase_orders set paid_amount = paid_amount + ? where id = ?", in.amount(), po.get("id"));
        audit.record("procurement.pay", "PurchaseOrder", po.get("id"), in.amount() + " " + in.reference());
        return request(ctx, requestId);
    }

    // ================================================================== stock and assets

    @Transactional(readOnly = true)
    public List<StockItem> stock() {
        currentUser.require("assets.manage");
        return jdbc.query("select * from stock_items order by name", (rs, i) -> new StockItem(rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getString("unit"), rs.getBigDecimal("quantity"), rs.getBigDecimal("reorder_level"),
                rs.getBigDecimal("quantity").compareTo(rs.getBigDecimal("reorder_level")) <= 0));
    }

    public StockItem issueStock(UUID itemId, IssueStockInput in) {
        AuthContext ctx = currentUser.require("assets.manage");
        BigDecimal qty = jdbc.queryForList("select quantity from stock_items where id = ? for update", BigDecimal.class, itemId).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Stock item"));
        if (in.quantity().compareTo(qty) > 0) throw ApiException.rule("insufficient_stock", "Only " + qty + " in stock");
        moveStock(itemId, in.quantity().negate(), "ISSUE", in.reference().trim(), ctx.userId());
        return stock().stream().filter(s -> s.id().equals(itemId)).findFirst().orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<Asset> assets(String status) {
        currentUser.require("assets.manage");
        return jdbc.query("""
                select a.*, d.name dept, u.display_name custodian from assets a left join departments d on d.id = a.department_id
                left join users u on u.id = a.custodian_user_id where (cast(? as varchar) is null or a.status = ?) order by a.tag limit 1000
                """, (rs, i) -> new Asset(rs.getObject("id", UUID.class), rs.getString("tag"), rs.getString("name"), rs.getString("category"),
                rs.getString("dept"), rs.getString("location"), rs.getString("custodian"), rs.getObject("purchase_date", LocalDate.class),
                rs.getBigDecimal("cost"), rs.getString("status")), status, status);
    }

    public Asset assetEvent(UUID assetId, AssetEventInput in) {
        AuthContext ctx = currentUser.require("assets.manage");
        String status = jdbc.queryForList("select status from assets where id = ? for update", String.class, assetId).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Asset"));
        if ("DISPOSED".equals(status)) throw ApiException.rule("disposed", "The asset has been disposed of");
        String next = switch (in.kind()) {
            case "REPAIR" -> "IN_REPAIR";
            case "DISPOSED" -> "DISPOSED";
            default -> "IN_USE";
        };
        if ("DISPOSED".equals(in.kind()) && (in.note() == null || in.note().isBlank())) throw ApiException.badRequest("note_required", "Record why and how it was disposed of");
        jdbc.update("update assets set status = ?, location = coalesce(?, location), updated_at = now() where id = ?", next, blank(in.location()), assetId);
        jdbc.update("insert into asset_events (id, asset_id, kind, note, cost, created_by, created_at) values (?,?,?,?,?,?, now())",
                UUID.randomUUID(), assetId, in.kind(), blank(in.note()), in.cost(), ctx.userId());
        audit.record("asset." + in.kind().toLowerCase(), "Asset", assetId, in.note());
        return assets(null).stream().filter(a -> a.id().equals(assetId)).findFirst().orElseThrow();
    }

    // ================================================================== helpers

    private void moveStock(UUID itemId, BigDecimal qty, String reason, String ref, UUID by) {
        jdbc.update("update stock_items set quantity = quantity + ?, updated_at = now() where id = ?", qty, itemId);
        jdbc.update("insert into stock_movements (id, item_id, quantity, reason, reference, created_by, created_at) values (?,?,?,?,?,?, now())",
                UUID.randomUUID(), itemId, qty, reason, ref, by);
    }

    private Map<String, Object> lock(UUID id) {
        return jdbc.queryForList("select * from purchase_requests where id = ? for update", id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Purchase request"));
    }

    private Request request(AuthContext ctx, UUID id) {
        Map<String, Object> r = jdbc.queryForList("""
                select r.*, d.name dept, u.display_name requester from purchase_requests r left join departments d on d.id = r.department_id
                join users u on u.id = r.requested_by where r.id = ?
                """, id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Purchase request"));
        List<Item> items = jdbc.query("select * from purchase_request_items where request_id = ? order by seq", (rs, i) -> new Item(rs.getObject("id", UUID.class),
                rs.getInt("seq"), rs.getString("description"), rs.getBigDecimal("quantity"), rs.getString("unit"), rs.getBigDecimal("est_unit_price"),
                rs.getString("item_type"), rs.getBigDecimal("received_qty")), id);
        boolean manager = ctx.has("procurement.manage");
        List<Quote> quotes = manager || ctx.has("expenses.manage") ? jdbc.query("""
                select q.*, v.name from vendor_quotes q join vendors v on v.id = q.vendor_id where q.request_id = ? order by q.amount
                """, (rs, i) -> new Quote(rs.getObject("id", UUID.class), rs.getObject("vendor_id", UUID.class), rs.getString("name"), rs.getBigDecimal("amount"),
                rs.getObject("valid_until", LocalDate.class), rs.getString("notes")), id) : new ArrayList<>();
        Order order = jdbc.query("""
                select o.*, v.name from purchase_orders o join vendors v on v.id = o.vendor_id where o.request_id = ?
                """, (rs, i) -> new Order(rs.getObject("id", UUID.class), rs.getString("po_no"), rs.getObject("vendor_id", UUID.class), rs.getString("name"),
                rs.getBigDecimal("amount"), rs.getString("status"), rs.getBigDecimal("paid_amount"), rs.getTimestamp("issued_at").toInstant()), id)
                .stream().findFirst().orElse(null);
        return new Request(id, (String) r.get("request_no"), (String) r.get("title"), (String) r.get("justification"), (UUID) r.get("department_id"),
                (String) r.get("dept"), (UUID) r.get("requested_by"), (String) r.get("requester"), (BigDecimal) r.get("total_estimate"), (String) r.get("status"),
                (UUID) r.get("approval_request_id"), ((java.sql.Timestamp) r.get("created_at")).toInstant(), items, quotes, order, manager);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** PURCHASE route outcome → request status. */
    @Component
    public static class PurchaseApproval implements ApprovalEffectHandler {
        private final ProcurementService service;

        public PurchaseApproval(@Lazy ProcurementService service) {
            this.service = service;
        }

        @Override
        public String requestType() {
            return REQUEST_TYPE;
        }

        /** Generic purchase approvals (no purchase request) stay possible through the request form API. */
        @Override
        public boolean ownsCreation() {
            return false;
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

        @Override
        public void onRevoked(ApprovalRequest r) {
            apply(r, "REVOKED");
        }

        private void apply(ApprovalRequest r, String outcome) {
            if (SUBJECT.equals(r.getSubjectType()) && r.getSubjectId() != null) service.onDecision(r.getSubjectId(), outcome);
        }
    }
}
