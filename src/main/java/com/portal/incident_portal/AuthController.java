package com.portal.incident_portal;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class AuthController {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody Map<String, String> body) {
        String email = body.get("email");
        String password = body.get("password");

        String sql = "SELECT u.user_id, u.emp_code, u.full_name, u.email, u.role, c.department " +
                "FROM PORTAL_USERS u " +
                "JOIN COMPANY_MASTER c ON u.emp_code = c.emp_code " +
                "WHERE u.email = ? AND u.password = ? AND c.is_active IN ('Y', '1')";

        var users = jdbcTemplate.queryForList(sql, email, password);

        if (users.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body("Invalid email/password, or employee account is inactive.");
        }

        return ResponseEntity.ok(users.get(0));
    }
}