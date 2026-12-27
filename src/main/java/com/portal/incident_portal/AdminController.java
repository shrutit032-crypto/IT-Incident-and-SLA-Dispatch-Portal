package com.portal.incident_portal;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/admin")
@CrossOrigin(origins = "*")
public class AdminController {

    private static final Set<String> ALLOWED_ROLES = Set.of("EMPLOYEE", "ENGINEER", "ADMIN");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 1. LIST ALL EMPLOYEES FROM COMPANY_MASTER (LEFT JOIN PORTAL_USERS)
    @GetMapping("/members")
    public Object getAllMembers() {
        String sql = "SELECT c.emp_code, c.full_name, c.email, c.department, c.is_active, " +
                "u.user_id, u.role " +
                "FROM COMPANY_MASTER c " +
                "LEFT JOIN PORTAL_USERS u ON c.emp_code = u.emp_code " +
                "ORDER BY c.emp_code ASC";
        return jdbcTemplate.queryForList(sql);
    }

    // 2. ADD A NEW EMPLOYEE TO COMPANY_MASTER (AND OPTIONALLY PORTAL_USERS)
    @PostMapping("/members")
    @Transactional
    public ResponseEntity<?> addMember(@RequestBody Map<String, Object> body) {
        String empCode = str(body.get("empCode")).toUpperCase();
        String fullName = str(body.get("fullName"));
        String email = str(body.get("email")).toLowerCase();
        String department = str(body.get("department"));
        String role = str(body.get("role")).toUpperCase();
        String password = body.get("password") == null ? "" : String.valueOf(body.get("password"));
        boolean createLogin = body.get("createLogin") == null || Boolean.parseBoolean(String.valueOf(body.get("createLogin")));

        if (empCode.isBlank() || fullName.isBlank() || email.isBlank() || department.isBlank()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("message", "Employee Code, Full Name, Email, and Department are required."));
        }

        if (createLogin) {
            if (!ALLOWED_ROLES.contains(role)) {
                return ResponseEntity.badRequest()
                        .body(Map.of("message", "Role must be EMPLOYEE, ENGINEER, or ADMIN."));
            }
            if (password.length() < 6) {
                return ResponseEntity.badRequest()
                        .body(Map.of("message", "Temporary password must be at least 6 characters."));
            }
        }

        try {
            jdbcTemplate.update(
                    "INSERT INTO COMPANY_MASTER (emp_code, full_name, email, department, is_active) VALUES (?, ?, ?, ?, 'Y')",
                    empCode, fullName, email, department
            );

            if (createLogin) {
                jdbcTemplate.update(
                        "INSERT INTO PORTAL_USERS (emp_code, full_name, email, password, role) VALUES (?, ?, ?, ?, ?)",
                        empCode, fullName, email, password, role
                );
            }

            String msg = createLogin
                    ? "Added " + fullName + " (" + empCode + ") to COMPANY_MASTER and created " + role + " portal login."
                    : "Added " + fullName + " (" + empCode + ") to COMPANY_MASTER (no portal login yet).";
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("message", msg));
        } catch (DuplicateKeyException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "Employee code '" + empCode + "' or email '" + email + "' already exists."));
        } catch (DataAccessException ex) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("message", "Database error: " + ex.getMostSpecificCause().getMessage()));
        }
    }

    // 3. CREATE PORTAL LOGIN FOR AN EXISTING COMPANY_MASTER EMPLOYEE
    @PostMapping("/members/{empCode}/portal-login")
    public ResponseEntity<?> createPortalLogin(@PathVariable String empCode, @RequestBody Map<String, String> body) {
        String code = empCode.trim().toUpperCase();
        String role = str(body.get("role")).toUpperCase();
        String password = body.get("password") == null ? "" : body.get("password");

        if (!ALLOWED_ROLES.contains(role)) {
            return ResponseEntity.badRequest().body(Map.of("message", "Role must be EMPLOYEE, ENGINEER, or ADMIN."));
        }
        if (password.length() < 6) {
            return ResponseEntity.badRequest().body(Map.of("message", "Password must be at least 6 characters."));
        }

        var rows = jdbcTemplate.queryForList(
                "SELECT emp_code, full_name, email FROM COMPANY_MASTER WHERE UPPER(emp_code) = ?", code);
        if (rows.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("message", "Employee " + code + " not found in COMPANY_MASTER."));
        }

        Map<String, Object> emp = rows.get(0);
        try {
            jdbcTemplate.update(
                    "INSERT INTO PORTAL_USERS (emp_code, full_name, email, password, role) VALUES (?, ?, ?, ?, ?)",
                    emp.get("EMP_CODE"), emp.get("FULL_NAME"), emp.get("EMAIL"), password, role
            );
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("message", "Portal login created for " + emp.get("FULL_NAME") + " as " + role + "."));
        } catch (DuplicateKeyException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "This employee already has a portal login."));
        } catch (DataAccessException ex) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("message", "Database error: " + ex.getMostSpecificCause().getMessage()));
        }
    }

    // 4. ACTIVATE / DEACTIVATE AN EMPLOYEE IN COMPANY_MASTER
    @PutMapping("/members/{empCode}/status")
    public ResponseEntity<?> updateMemberStatus(@PathVariable String empCode, @RequestParam String active) {
        String flag = "Y".equalsIgnoreCase(active) || "1".equals(active) ? "Y" : "N";
        int updated = jdbcTemplate.update(
                "UPDATE COMPANY_MASTER SET is_active = ? WHERE UPPER(emp_code) = UPPER(?)",
                flag, empCode.trim()
        );
        if (updated == 0) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("message", "Employee " + empCode + " not found."));
        }
        String label = "Y".equals(flag) ? "ACTIVATED" : "DEACTIVATED";
        return ResponseEntity.ok(Map.of("message", "Employee " + empCode.toUpperCase() + " " + label + "."));
    }

    private String str(Object obj) {
        return obj == null ? "" : String.valueOf(obj).trim();
    }
}
