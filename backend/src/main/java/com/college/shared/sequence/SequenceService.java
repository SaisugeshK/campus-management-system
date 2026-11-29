package com.college.shared.sequence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Human-readable counters (admission numbers, receipts, certificate serials). The row lock taken by the upsert
 * serializes concurrent callers; uniqueness of the final identifier is still guaranteed by table constraints.
 */
@Service
public class SequenceService {

    private final JdbcTemplate jdbc;

    public SequenceService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public long next(String name) {
        Long v = jdbc.queryForObject("""
                insert into number_sequences (name, next_value) values (?, 2)
                on conflict (name) do update set next_value = number_sequences.next_value + 1
                returning next_value - 1
                """, Long.class, name);
        return v == null ? 1 : v;
    }

    /** e.g. format("ADM-2026", 5, n) gives ADM-2026-00042. */
    public String format(String prefix, int width, long n) {
        return prefix + "-" + String.format("%0" + width + "d", n);
    }
}
