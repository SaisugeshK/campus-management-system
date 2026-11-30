package com.college.identity.service;

import com.college.identity.domain.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates the first administrator of a new installation (production loads no demo accounts). When
 * {@code APP_BOOTSTRAP_ADMIN_EMAIL} is set and no Super Admin exists yet, an invited Super Admin account is created
 * for that address and an invitation email is sent; the person sets their own password from the link. Once any
 * Super Admin exists this does nothing, so the variable can stay set without creating more administrators.
 */
@Component
@Order(10)
public class AdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final JdbcTemplate jdbc;
    private final UserAdminService userAdmin;
    private final TransactionTemplate tx;
    private final String email;

    public AdminBootstrap(JdbcTemplate jdbc, UserAdminService userAdmin, TransactionTemplate tx,
                         @Value("${app.bootstrap.admin-email:}") String email) {
        this.jdbc = jdbc;
        this.userAdmin = userAdmin;
        this.tx = tx;
        this.email = email;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (email != null && !email.isBlank()) bootstrap(email);
    }

    /** Returns true when an administrator was created. */
    public boolean bootstrap(String address) {
        Boolean created = tx.execute(status -> {
            Integer admins = jdbc.queryForObject("""
                    select count(*) from user_roles ur join roles r on r.id = ur.role_id join users u on u.id = ur.user_id
                    where r.code = 'SUPER_ADMIN' and ur.revoked_at is null and u.status in ('ACTIVE', 'INVITED')
                    """, Integer.class);
            if (admins != null && admins > 0) return false;
            User u = userAdmin.createInvitedAccount(address.trim(), "Administrator", null, "SUPER_ADMIN", null, true);
            log.warn("Created the first administrator account {} and sent an invitation. Remove APP_BOOTSTRAP_ADMIN_EMAIL once they have signed in.",
                    u.getEmail());
            return true;
        });
        return Boolean.TRUE.equals(created);
    }
}
