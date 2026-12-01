package com.college.shared.config;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Refuses to start a production deployment with demo shortcuts: seed data, mock payments, mail capture,
 * the development database password or the demo webhook secret (PLAN.md section 12).
 */
@Component
public class ProductionSafetyGuard implements InitializingBean {

    private final AppProperties props;
    private final Environment env;

    public ProductionSafetyGuard(AppProperties props, Environment env) {
        this.props = props;
        this.env = env;
    }

    @Override
    public void afterPropertiesSet() {
        if (!props.isProduction()) {
            return;
        }
        List<String> problems = new ArrayList<>();
        if (props.demo().seed()) problems.add("demo seed data is enabled");
        if ("mock".equalsIgnoreCase(props.payments().provider())) problems.add("mock payment provider is enabled");
        if ("capture".equalsIgnoreCase(props.mail().provider())) problems.add("mail capture provider is enabled");
        if ("campus_app_dev".equals(env.getProperty("spring.datasource.password"))) problems.add("development database password in use");
        String secret = props.payments().webhookSecret();
        if (secret == null || secret.isBlank() || secret.startsWith("demo")) problems.add("payment webhook secret is missing or a demo value");
        if (props.baseUrl() == null || !props.baseUrl().startsWith("https://")) problems.add("APP_BASE_URL must be https in production");
        if (env.getProperty("app.security.login-ip-limit", Integer.class, 60) > 60) {
            problems.add("app.security.login-ip-limit is raised (load-test setting); production keeps the default of 60");
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Unsafe production configuration: " + String.join("; ", problems));
        }
    }
}
