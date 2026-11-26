package com.stocksync.stocksync.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
public class VerificationMailer {

    private static final Logger log = LoggerFactory.getLogger(VerificationMailer.class);

    private final ObjectProvider<JavaMailSender> mailSender;
    private final String appUrl;
    private final String from;

    public VerificationMailer(ObjectProvider<JavaMailSender> mailSender,
                              @Value("${stocksync.app-url}") String appUrl,
                              @Value("${stocksync.mail.from}") String from) {
        this.mailSender = mailSender;
        this.appUrl = appUrl;
        this.from = from;
    }

    /** Sending is best effort: a failure is logged and the user can ask for another email. */
    public void send(String to, String token) {
        String link = appUrl + "/?verify=" + token;
        JavaMailSender sender = mailSender.getIfAvailable();
        if (sender == null) {
            // Without spring.mail.host (tests, or a bare local run) there is nowhere to send it.
            log.warn("No mail server configured; verification link for {}: {}", to, link);
            return;
        }

        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject("Verify your StockSync email");
        message.setText("""
                Welcome to StockSync.

                Open this link to verify your email address. It expires in 24 hours.

                %s

                If you didn't sign up, you can ignore this email.
                """.formatted(link));
        try {
            sender.send(message);
        } catch (MailException e) {
            log.warn("Could not send verification email to {}", to, e);
        }
    }
}
