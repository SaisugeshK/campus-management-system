package com.college.notifications;

/** Outbound email adapter. Implementations must be safe to retry (the outbox may redeliver after a crash). */
public interface MailProvider {

    String name();

    void send(String to, String subject, String body) throws Exception;

    /** Simulated providers never report real delivery. */
    boolean simulated();
}
