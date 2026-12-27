package com.portal.incident_portal;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

@Service
public class EmailService {

    @Autowired(required = false)
    private JavaMailSender mailSender;

    @Value("${spring.mail.username:}")
    private String fromEmail;

    public boolean isConfigured() {
        return mailSender != null && fromEmail != null && !fromEmail.isBlank()
                && !fromEmail.contains("YOUR_GMAIL");
    }

    public boolean sendTicketResolvedEmail(String toEmail, String reporterName,
                                           int ticketId, String title, String priority,
                                           String engineerName, String engineerEmail) {
        String subject = "[Resolved] IT Incident #" + ticketId + ": " + title;
        String engDisplay = (engineerName != null && !engineerName.isBlank()) ? engineerName : "IT Support Team";
        String engMailLine = (engineerEmail != null && !engineerEmail.isBlank())
                ? " (" + engineerEmail + ")" : "";

        String body = "Hi " + (reporterName != null ? reporterName : "there") + ",\n\n"
                + "Good news! Your IT incident has been marked as RESOLVED.\n\n"
                + "Ticket ID   : #" + ticketId + "\n"
                + "Issue       : " + title + "\n"
                + "Priority    : " + priority + "\n"
                + "Resolved By : " + engDisplay + engMailLine + "\n\n"
                + "You can view the updated ticket status and audit trail anytime on the IT Incident & SLA Portal.\n"
                + "If the issue persists, please submit a new ticket referencing #" + ticketId + ".\n\n"
                + "Regards,\nIT Incident & SLA Dispatch Portal";

        return sendEmail(toEmail, subject, body);
    }

    public boolean sendPasswordResetOtp(String toEmail, String fullName, String otp) {
        String subject = "Password Reset Code — IT Incident & SLA Portal";
        String body = "Hi " + (fullName != null ? fullName : "there") + ",\n\n"
                + "We received a request to reset your IT Incident & SLA Portal password.\n\n"
                + "Your 6-digit verification code is: " + otp + "\n\n"
                + "This code expires in 10 minutes. If you did not request a password reset, you can ignore this email.\n\n"
                + "Regards,\nIT Incident & SLA Dispatch Portal";

        return sendEmail(toEmail, subject, body);
    }

    public boolean sendEmail(String toEmail, String subject, String body) {
        if (toEmail == null || toEmail.isBlank()) {
            System.out.println("[EMAIL SKIPPED] No recipient email provided for: " + subject);
            return false;
        }

        if (!isConfigured()) {
            System.out.println("============================================================");
            System.out.println("[DEMO EMAIL LOG — SMTP not configured in application.properties]");
            System.out.println("To      : " + toEmail);
            System.out.println("Subject : " + subject);
            System.out.println("------------------------------------------------------------");
            System.out.println(body);
            System.out.println("============================================================");
            return false;
        }

        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(fromEmail);
            message.setTo(toEmail);
            message.setSubject(subject);
            message.setText(body);
            mailSender.send(message);
            System.out.println("[EMAIL SENT] To: " + toEmail + " | Subject: " + subject);
            return true;
        } catch (Exception ex) {
            System.err.println("[EMAIL ERROR] Failed to send to " + toEmail + ": " + ex.getMessage());
            System.out.println("[EMAIL FALLBACK LOG]\n" + body);
            return false;
        }
    }
}
