package com.college.shared.audit;

import com.college.shared.security.CurrentUser;
import com.college.shared.web.PageResponse;
import com.college.shared.web.Paging;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/audit")
public class AuditController {

    public record AuditView(UUID id, Instant occurredAt, UUID actorId, String actorName, UUID onBehalfOf,
                            String action, String entityType, String entityId, String summary, String details,
                            String ipAddress, String correlationId) {
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final CurrentUser currentUser;

    public AuditController(NamedParameterJdbcTemplate jdbc, CurrentUser currentUser) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public PageResponse<AuditView> search(@RequestParam(required = false) String entityType,
                                          @RequestParam(required = false) String entityId,
                                          @RequestParam(required = false) UUID actorId,
                                          @RequestParam(required = false) String action,
                                          @RequestParam(required = false) Integer page,
                                          @RequestParam(required = false) Integer size) {
        currentUser.require("audit.view");
        var pageable = Paging.of(page, size, null, java.util.Set.of(), Sort.unsorted());
        String where = """
                where (cast(:et as varchar) is null or a.entity_type = :et)
                  and (cast(:eid as varchar) is null or a.entity_id = :eid)
                  and (cast(:actor as uuid) is null or a.actor_id = :actor)
                  and (cast(:action as varchar) is null or a.action like :action)
                """;
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("et", entityType).addValue("eid", entityId).addValue("actor", actorId)
                .addValue("action", action == null || action.isBlank() ? null : action + "%")
                .addValue("limit", pageable.getPageSize()).addValue("offset", pageable.getOffset());
        Long total = jdbc.queryForObject("select count(*) from audit_events a " + where, p, Long.class);
        List<AuditView> items = jdbc.query("""
                select a.*, u.display_name as actor_name from audit_events a
                left join users u on u.id = a.actor_id
                """ + where + " order by a.occurred_at desc limit :limit offset :offset", p, (rs, i) -> new AuditView(
                (UUID) rs.getObject("id"), rs.getTimestamp("occurred_at").toInstant(), (UUID) rs.getObject("actor_id"),
                rs.getString("actor_name"), (UUID) rs.getObject("on_behalf_of"), rs.getString("action"),
                rs.getString("entity_type"), rs.getString("entity_id"), rs.getString("summary"), rs.getString("details"),
                rs.getString("ip_address"), rs.getString("correlation_id")));
        long t = total == null ? 0 : total;
        int pages = (int) Math.ceil((double) t / pageable.getPageSize());
        return new PageResponse<>(items, pageable.getPageNumber(), pageable.getPageSize(), t, pages);
    }
}
