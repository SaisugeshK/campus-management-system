package com.college.notifications;

import com.college.shared.config.AppProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

@Configuration
public class MailProviders {

    /** Demo/test: stores messages in captured_emails, viewable in the developer mailbox. Nothing leaves the machine. */
    @Bean
    @ConditionalOnProperty(name = "app.mail.provider", havingValue = "capture", matchIfMissing = true)
    MailProvider captureMailProvider(JdbcTemplate jdbc) {
        return new MailProvider() {
            @Override
            public String name() {
                return "capture";
            }

            @Override
            public void send(String to, String subject, String body) {
                jdbc.update("insert into captured_emails (id, to_address, subject, body, created_at) values (?,?,?,?,?)",
                        UUID.randomUUID(), to, subject, body, Timestamp.from(Instant.now()));
            }

            @Override
            public boolean simulated() {
                return true;
            }
        };
    }

    /** SMTP (local Mailpit in staging, verified transactional provider in production). */
    @Bean
    @ConditionalOnProperty(name = "app.mail.provider", havingValue = "smtp")
    MailProvider smtpMailProvider(JavaMailSender sender, AppProperties props) {
        return new MailProvider() {
            @Override
            public String name() {
                return "smtp";
            }

            @Override
            public void send(String to, String subject, String body) {
                SimpleMailMessage msg = new SimpleMailMessage();
                msg.setFrom(props.mail().from());
                msg.setTo(to);
                msg.setSubject(subject);
                msg.setText(body);
                sender.send(msg);
            }

            @Override
            public boolean simulated() {
                return false;
            }
        };
    }
}
