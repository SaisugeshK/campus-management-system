package com.college.staff;

import com.college.identity.service.MeContributor;
import com.college.reporting.SearchProvider;
import com.college.shared.security.AuthContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
public class StaffContributions implements MeContributor, SearchProvider {

    private final JdbcTemplate jdbc;

    public StaffContributions(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void contribute(UUID userId, Map<String, Object> links) {
        jdbc.query("select id, department_id, staff_type from staff where user_id = ?", rs -> {
            links.put("staffId", rs.getObject(1));
            links.put("staffDepartmentId", rs.getObject(2));
            links.put("staffType", rs.getString(3));
        }, userId);
    }

    @Override
    public List<Hit> search(AuthContext ctx, String like, String raw, int limit) {
        if (!ctx.has("staff.view")) return List.of();
        Set<UUID> scope = ctx.departmentScope("staff.view");
        return jdbc.query("""
                select s.id, s.full_name, s.employee_no, s.designation, s.department_id from staff s
                where (lower(s.full_name) like ? escape '!' or lower(s.employee_no) like ? escape '!' or lower(s.email) like ? escape '!')
                order by s.full_name limit 50
                """, (rs, i) -> new Object[]{rs.getObject(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getObject(5)}, like, like, like)
                .stream()
                .filter(r -> scope == null || scope.contains((UUID) r[4]))
                .limit(limit)
                .map(r -> new Hit("Staff", r[0].toString(), (String) r[1], r[2] + " · " + r[3], "/staff/" + r[0]))
                .toList();
    }
}
