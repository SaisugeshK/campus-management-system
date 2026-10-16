package com.college.demo;

import com.college.shared.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * Loads synthetic demo data when {@code app.demo.seed=true}. Never runs in production
 * (also enforced by ProductionSafetyGuard). Each step commits independently and is skipped once applied.
 */
@Component
@ConditionalOnProperty(name = "app.demo.seed", havingValue = "true")
public class DemoDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

    private final List<DemoSeedStep> steps;
    private final SeedSupport seed;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final AppProperties props;

    public DemoDataSeeder(List<DemoSeedStep> steps, SeedSupport seed, JdbcTemplate jdbc, TransactionTemplate tx,
                          AppProperties props) {
        this.steps = steps;
        this.seed = seed;
        this.jdbc = jdbc;
        this.tx = tx;
        this.props = props;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (props.isProduction()) {
            throw new IllegalStateException("Demo seed data must never be loaded in production");
        }
        for (DemoSeedStep step : steps.stream().sorted(Comparator.comparingInt(DemoSeedStep::order)).toList()) {
            Integer done = jdbc.queryForObject("select count(*) from demo_seed_steps where step = ?", Integer.class, step.name());
            if (done != null && done > 0) continue;
            tx.executeWithoutResult(status -> {
                step.apply(seed);
                jdbc.update("insert into demo_seed_steps (step, applied_at) values (?, ?)", step.name(), Timestamp.from(Instant.now()));
            });
            log.info("Demo seed step applied: {}", step.name());
        }
    }
}
