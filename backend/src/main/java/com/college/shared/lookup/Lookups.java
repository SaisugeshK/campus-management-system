package com.college.shared.lookup;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Batched id → display-name lookups used to build response DTOs without N+1 queries. */
@Component
public class Lookups {

    private final NamedParameterJdbcTemplate jdbc;

    public Lookups(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private Map<UUID, String> map(String sql, Collection<UUID> ids) {
        Set<UUID> clean = ids == null ? Set.of() : ids.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, String> out = new HashMap<>();
        if (clean.isEmpty()) return out;
        jdbc.query(sql, new MapSqlParameterSource("ids", clean), rs -> {
            out.put((UUID) rs.getObject(1), rs.getString(2));
        });
        return out;
    }

    public Map<UUID, String> users(Collection<UUID> ids) {
        return map("select id, display_name from users where id in (:ids)", ids);
    }

    public Map<UUID, String> staff(Collection<UUID> ids) {
        return map("select id, full_name from staff where id in (:ids)", ids);
    }

    public Map<UUID, String> students(Collection<UUID> ids) {
        return map("select id, full_name || ' (' || roll_no || ')' from students where id in (:ids)", ids);
    }

    public Map<UUID, String> departments(Collection<UUID> ids) {
        return map("select id, name from departments where id in (:ids)", ids);
    }

    public Map<UUID, String> rooms(Collection<UUID> ids) {
        return map("select id, code from rooms where id in (:ids)", ids);
    }

    public Map<UUID, String> subjects(Collection<UUID> ids) {
        return map("select id, code || ' ' || name from subjects where id in (:ids)", ids);
    }

    public Map<UUID, String> programs(Collection<UUID> ids) {
        return map("select id, code from programs where id in (:ids)", ids);
    }

    public Map<UUID, String> batches(Collection<UUID> ids) {
        return map("select b.id, p.code || ' ' || b.name from batches b join programs p on p.id = b.program_id where b.id in (:ids)", ids);
    }

    /** e.g. "BTECH-CSE 2025-2029 · A". */
    public Map<UUID, String> sections(Collection<UUID> ids) {
        return map("""
                select s.id, p.code || ' ' || b.name || ' · ' || s.name from sections s
                join batches b on b.id = s.batch_id join programs p on p.id = b.program_id where s.id in (:ids)
                """, ids);
    }

    /** Offering label: subject code and section. */
    public Map<UUID, String> offerings(Collection<UUID> ids) {
        return map("""
                select o.id, sub.code || ' ' || sub.name || ' — ' || p.code || ' ' || b.name || ' · ' || s.name
                from course_offerings o join subjects sub on sub.id = o.subject_id
                join sections s on s.id = o.section_id join batches b on b.id = s.batch_id
                join programs p on p.id = b.program_id where o.id in (:ids)
                """, ids);
    }

    public Map<UUID, String> slots(Collection<UUID> ids) {
        return map("select id, name || ' ' || to_char(start_time, 'HH24:MI') || '-' || to_char(end_time, 'HH24:MI') from time_slots where id in (:ids)", ids);
    }

    /** Department that owns a section (section → batch → program → department). */
    public Map<UUID, UUID> sectionDepartments(Collection<UUID> sectionIds) {
        Set<UUID> clean = sectionIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, UUID> out = new HashMap<>();
        if (clean.isEmpty()) return out;
        jdbc.query("""
                select s.id, p.department_id from sections s join batches b on b.id = s.batch_id
                join programs p on p.id = b.program_id where s.id in (:ids)
                """, new MapSqlParameterSource("ids", clean), rs -> {
            out.put((UUID) rs.getObject(1), (UUID) rs.getObject(2));
        });
        return out;
    }
}
