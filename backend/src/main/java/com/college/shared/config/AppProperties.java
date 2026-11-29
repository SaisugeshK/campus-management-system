package com.college.shared.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.ZoneId;
import java.util.List;

@ConfigurationProperties(prefix = "app")
public record AppProperties(
        String environment,
        String baseUrl,
        String timezone,
        String currency,
        Storage storage,
        Mail mail,
        Payments payments,
        Security security,
        Demo demo,
        Outbox outbox) {

    public record Storage(String root, long maxFileBytes, List<String> allowedExtensions) {
    }

    public record Mail(String provider, String from) {
    }

    public record Payments(String provider, String webhookSecret) {
    }

    public record Security(int loginMaxFailures, int loginWindowMinutes, int resetTokenMinutes, int invitationDays) {
    }

    public record Demo(boolean seed, String password) {
    }

    public record Outbox(long pollMs, int maxAttempts) {
    }

    public ZoneId zone() {
        return ZoneId.of(timezone);
    }

    public boolean isProduction() {
        return "prod".equalsIgnoreCase(environment);
    }

    public boolean isDemo() {
        return "demo".equalsIgnoreCase(environment);
    }
}
