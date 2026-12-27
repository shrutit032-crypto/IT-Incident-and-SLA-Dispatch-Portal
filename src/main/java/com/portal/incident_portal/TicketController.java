package com.portal.incident_portal;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/tickets")
@CrossOrigin(origins = "*")
public class TicketController {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EmailService emailService;

    // 1. VIEW ALL TICKETS (with live SLA status check + reporter & assignee names + emails)
    @GetMapping
    public Object getAllTickets() {
        String sql = "SELECT t.*, " +
                "CASE " +
                "    WHEN t.status NOT IN ('RESOLVED', 'CLOSED') AND SYSTIMESTAMP > t.sla_due_at THEN 'BREACHED' " +
                "    ELSE 'ON_TIME' " +
                "END AS sla_status, " +
                "creator.full_name AS reporter_name, " +
                "creator.email AS reporter_email, " +
                "cm.department AS reporter_dept, " +
                "assignee.full_name AS assignee_name, " +
                "assignee.email AS assignee_email " +
                "FROM TICKETS t " +
                "JOIN PORTAL_USERS creator ON t.created_by = creator.user_id " +
                "JOIN COMPANY_MASTER cm ON creator.emp_code = cm.emp_code " +
                "LEFT JOIN PORTAL_USERS assignee ON t.assigned_to = assignee.user_id " +
                "ORDER BY t.ticket_id DESC";
        return jdbcTemplate.queryForList(sql);
    }

    // 2. CREATE A NEW TICKET (auto-calculates SLA deadline)
    @PostMapping
    public Object createTicket(@RequestBody TicketRequest req) {
        // Step A: Look up resolution_hours from SLA_POLICIES for this priority
        String slaSql = "SELECT resolution_hours FROM SLA_POLICIES WHERE priority = ?";
        Integer hours = jdbcTemplate.queryForObject(slaSql, Integer.class, req.priority);

        // Step B: Insert the ticket and calculate sla_due_at in Oracle SQL
        String insertSql = "INSERT INTO TICKETS (title, description, priority, created_by, sla_due_at) " +
                "VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP + NUMTODSINTERVAL(?, 'HOUR'))";
        jdbcTemplate.update(insertSql, req.title, req.description, req.priority, req.createdBy, hours);

        return "Ticket created successfully! SLA deadline set to " + hours + " hours from now.";
    }

    // 3. ATOMIC TICKET CLAIMING (with 409 Conflict protection + Audit Log)
    @PutMapping("/{id}/claim")
    @Transactional
    public Object claimTicket(@PathVariable int id, @RequestParam int engineerId) {
        String updateSql = "UPDATE TICKETS SET status = 'IN_PROGRESS', assigned_to = ? " +
                "WHERE ticket_id = ? AND status = 'OPEN'";
        int rowsUpdated = jdbcTemplate.update(updateSql, engineerId, id);

        if (rowsUpdated == 0) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body("409 Conflict: Ticket #" + id + " is already claimed or does not exist.");
        }

        String historySql = "INSERT INTO TICKET_HISTORY (ticket_id, old_status, new_status, changed_by) " +
                "VALUES (?, 'OPEN', 'IN_PROGRESS', ?)";
        jdbcTemplate.update(historySql, id, engineerId);

        String engName = "Engineer #" + engineerId;
        try {
            var rows = jdbcTemplate.queryForList(
                    "SELECT full_name FROM PORTAL_USERS WHERE user_id = ?", engineerId);
            if (!rows.isEmpty() && rows.get(0).get("FULL_NAME") != null) {
                engName = String.valueOf(rows.get(0).get("FULL_NAME"));
            }
        } catch (Exception ignored) { }

        return "Ticket #" + id + " claimed successfully by " + engName + ".";
    }

    // 4. RESOLVE A TICKET (with Audit Log + Email Notification to Employee)
    @PutMapping("/{id}/resolve")
    @Transactional
    public Object resolveTicket(@PathVariable int id, @RequestParam int engineerId) {
        String updateSql = "UPDATE TICKETS SET status = 'RESOLVED' " +
                "WHERE ticket_id = ? AND status = 'IN_PROGRESS'";
        int rowsUpdated = jdbcTemplate.update(updateSql, id);

        if (rowsUpdated == 0) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body("409 Conflict: Ticket #" + id + " is not currently IN_PROGRESS.");
        }

        String historySql = "INSERT INTO TICKET_HISTORY (ticket_id, old_status, new_status, changed_by) " +
                "VALUES (?, 'IN_PROGRESS', 'RESOLVED', ?)";
        jdbcTemplate.update(historySql, id, engineerId);

        // Fetch reporter & engineer details and send resolution email without rolling back on mail failure
        boolean emailSent = false;
        String reporterEmail = null;
        try {
            String detailSql = "SELECT t.title, t.priority, " +
                    "creator.full_name AS reporter_name, creator.email AS reporter_email, " +
                    "assignee.full_name AS assignee_name, assignee.email AS assignee_email " +
                    "FROM TICKETS t " +
                    "JOIN PORTAL_USERS creator ON t.created_by = creator.user_id " +
                    "LEFT JOIN PORTAL_USERS assignee ON t.assigned_to = assignee.user_id " +
                    "WHERE t.ticket_id = ?";
            var rows = jdbcTemplate.queryForList(detailSql, id);
            if (!rows.isEmpty()) {
                Map<String, Object> d = rows.get(0);
                reporterEmail = d.get("REPORTER_EMAIL") != null ? String.valueOf(d.get("REPORTER_EMAIL")) : null;
                emailSent = emailService.sendTicketResolvedEmail(
                        reporterEmail,
                        d.get("REPORTER_NAME") != null ? String.valueOf(d.get("REPORTER_NAME")) : null,
                        id,
                        d.get("TITLE") != null ? String.valueOf(d.get("TITLE")) : "",
                        d.get("PRIORITY") != null ? String.valueOf(d.get("PRIORITY")) : "",
                        d.get("ASSIGNEE_NAME") != null ? String.valueOf(d.get("ASSIGNEE_NAME")) : null,
                        d.get("ASSIGNEE_EMAIL") != null ? String.valueOf(d.get("ASSIGNEE_EMAIL")) : null
                );
            }
        } catch (Exception ex) {
            System.err.println("[MAIL NOTICE] Ticket #" + id + " resolved, email dispatch failed: " + ex.getMessage());
        }

        if (emailSent && reporterEmail != null) {
            return "Ticket #" + id + " marked as RESOLVED! Notification email sent to " + reporterEmail + ".";
        } else if (reporterEmail != null) {
            return "Ticket #" + id + " marked as RESOLVED! (Email logged to console — configure SMTP in application.properties to deliver to " + reporterEmail + ".)";
        }
        return "Ticket #" + id + " marked as RESOLVED!";
    }

    // 5. VIEW AUDIT HISTORY FOR A TICKET (with user name, email & role)
    @GetMapping("/{id}/history")
    public Object getTicketHistory(@PathVariable int id) {
        String sql = "SELECT h.*, u.full_name AS changed_by_name, u.email AS changed_by_email, u.role AS changed_by_role " +
                "FROM TICKET_HISTORY h " +
                "LEFT JOIN PORTAL_USERS u ON h.changed_by = u.user_id " +
                "WHERE h.ticket_id = ? " +
                "ORDER BY h.changed_at DESC";
        return jdbcTemplate.queryForList(sql, id);
    }
}
