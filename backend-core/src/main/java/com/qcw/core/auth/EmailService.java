package com.qcw.core.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

@Service
public class EmailService {

    private static final Logger log = LoggerFactory.getLogger(EmailService.class);

    private final JavaMailSender mailSender;

    @Value("${qcw.security.mail.from:noreply@qcw.local}")
    private String fromAddress;

    @Value("${qcw.security.mail.verify-url-base:http://localhost:3000/verify-email}")
    private String verifyUrlBase;

    public EmailService(JavaMailSender mailSender) {
        this.mailSender = mailSender;
    }

    public void sendVerificationEmail(String toEmail, String fullName, String token) {
        String verifyLink = verifyUrlBase + "?token=" + token;
        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(fromAddress);
            message.setTo(toEmail);
            message.setSubject("Verify your Quantum Workspace account");
            message.setText(
                "Hi " + fullName + ",\n\n"
                    + "Please verify your email address using this token or link:\n"
                    + verifyLink + "\n\n"
                    + "Token: " + token + "\n\n"
                    + "This token expires in 24 hours."
            );
            mailSender.send(message);
        } catch (Exception e) {
            log.warn("Failed to send verification email to {}: {}", toEmail, e.getMessage());
        }
    }

    public void sendNewDeviceAlert(String toEmail, String fullName, String userAgent, String ipAddress) {
        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(fromAddress);
            message.setTo(toEmail);
            message.setSubject("Security Alert: New device login detected");
            message.setText(
                "Hi " + fullName + ",\n\n"
                    + "A new device just logged into your Quantum Workspace account:\n"
                    + "IP Address: " + ipAddress + "\n"
                    + "Browser/Device: " + userAgent + "\n\n"
                    + "If this was not you, revoke the device and change your password immediately."
            );
            mailSender.send(message);
        } catch (Exception e) {
            log.warn("Failed to send new-device alert to {}: {}", toEmail, e.getMessage());
        }
    }

    public void sendPasswordResetEmail(String toEmail, String fullName, String token) {
        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(fromAddress);
            message.setTo(toEmail);
            message.setSubject("Reset your Quantum Workspace password");
            message.setText(
                "Hi " + fullName + ",\n\n"
                    + "We received a request to reset your password.\n"
                    + "Reset Token: " + token + "\n\n"
                    + "This single-use token expires in 30 minutes.\n"
                    + "If you did not request this, you can safely ignore this email."
            );
            mailSender.send(message);
        } catch (Exception e) {
            log.warn("Failed to send password reset email to {}: {}", toEmail, e.getMessage());
        }
    }

    public void sendNotificationEmail(String toEmail, String subject, String body) {
        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(fromAddress);
            message.setTo(toEmail);
            message.setSubject(subject);
            message.setText(body);
            mailSender.send(message);
        } catch (Exception e) {
            log.warn("Failed to send notification email to {}: {}", toEmail, e.getMessage());
        }
    }
}
