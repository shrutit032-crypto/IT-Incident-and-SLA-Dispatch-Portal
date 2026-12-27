package com.portal.incident_portal;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class AuthController {

    private static final long OTP_TTL_MILLIS = 10 * 60 * 1000L; // 10 minutes
    private static final int MAX_OTP_ATTEMPTS = 5;

    private static class OtpEntry {
        final String otp;
        final long expiresAt;
        int attempts;

        OtpEntry(String otp, long expiresAt) {
            this.otp = otp;
            this.expiresAt = expiresAt;
            this.attempts = 0;
        }
    }

    private final ConcurrentHashMap<String, OtpEntry> otpStore = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EmailService emailService;

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody Map<String, String> body) {
        String email = body.get("email") == null ? "" : body.get("email").trim();
        String password = body.get("password") == null ? "" : body.get("password");

        String sql = "SELECT u.user_id, u.emp_code, u.full_name, u.email, u.role, c.department " +
                "FROM PORTAL_USERS u " +
                "JOIN COMPANY_MASTER c ON u.emp_code = c.emp_code " +
                "WHERE LOWER(u.email) = LOWER(?) AND u.password = ? AND c.is_active IN ('Y', '1')";

        var users = jdbcTemplate.queryForList(sql, email, password);

        if (users.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body("Invalid email/password, or employee account is inactive.");
        }

        return ResponseEntity.ok(users.get(0));
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<?> forgotPassword(@RequestBody Map<String, String> body) {
        String email = body.get("email") == null ? "" : body.get("email").trim().toLowerCase();
        if (email.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Please enter your company email."));
        }

        String sql = "SELECT u.user_id, u.full_name, u.email " +
                "FROM PORTAL_USERS u " +
                "JOIN COMPANY_MASTER c ON u.emp_code = c.emp_code " +
                "WHERE LOWER(u.email) = LOWER(?) AND c.is_active IN ('Y', '1')";
        var users = jdbcTemplate.queryForList(sql, email);

        if (users.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("message", "No active portal account found for that email address."));
        }

        Map<String, Object> user = users.get(0);
        String fullName = String.valueOf(user.get("FULL_NAME"));
        String actualEmail = String.valueOf(user.get("EMAIL"));

        String otp = String.format("%06d", random.nextInt(1_000_000));
        otpStore.put(email, new OtpEntry(otp, System.currentTimeMillis() + OTP_TTL_MILLIS));

        boolean emailed = emailService.sendPasswordResetOtp(actualEmail, fullName, otp);

        if (emailed) {
            return ResponseEntity.ok(Map.of(
                    "emailSent", true,
                    "message", "A 6-digit reset code was sent to " + actualEmail + ". It expires in 10 minutes."
            ));
        } else {
            return ResponseEntity.ok(Map.of(
                    "emailSent", false,
                    "message", "SMTP is not configured yet — for local testing, check your IntelliJ Run console for the 6-digit OTP code."
            ));
        }
    }

    @PostMapping("/reset-password")
    public ResponseEntity<?> resetPassword(@RequestBody Map<String, String> body) {
        String email = body.get("email") == null ? "" : body.get("email").trim().toLowerCase();
        String otp = body.get("otp") == null ? "" : body.get("otp").trim();
        String newPassword = body.get("newPassword") == null ? "" : body.get("newPassword");

        if (email.isBlank() || otp.isBlank() || newPassword.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Email, reset code, and new password are required."));
        }
        if (newPassword.length() < 6) {
            return ResponseEntity.badRequest().body(Map.of("message", "New password must be at least 6 characters."));
        }

        OtpEntry entry = otpStore.get(email);
        if (entry == null) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("message", "No active reset code found for this email. Please request a new code."));
        }
        if (System.currentTimeMillis() > entry.expiresAt) {
            otpStore.remove(email);
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("message", "Reset code has expired. Please request a new code."));
        }
        if (entry.attempts >= MAX_OTP_ATTEMPTS) {
            otpStore.remove(email);
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(Map.of("message", "Too many invalid attempts. Please request a new reset code."));
        }
        if (!entry.otp.equals(otp)) {
            entry.attempts++;
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("message", "Invalid reset code. (" + (MAX_OTP_ATTEMPTS - entry.attempts) + " attempts left)"));
        }

        int updated = jdbcTemplate.update(
                "UPDATE PORTAL_USERS SET password = ? WHERE LOWER(email) = LOWER(?)",
                newPassword, email
        );
        otpStore.remove(email);

        if (updated == 0) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("message", "Account could not be updated."));
        }

        return ResponseEntity.ok(Map.of("message", "Password updated successfully! You can now sign in."));
    }
}
