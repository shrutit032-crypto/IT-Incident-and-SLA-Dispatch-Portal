package com.portal.incident_portal;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;

@RestController
@RequestMapping("/api/tickets")
@CrossOrigin(origins = "*")
public class TicketController {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 1. VIEW ALL TICKETS (with live SLA status check)
    @GetMapping
    public Object getAllTickets() {
        String sql = "SELECT t.ticket_id, t.title, t.description, t.priority, t.status, " +
                "t.created_by, t.assigned_to, t.created_at, t.sla_due_at, " +
                "CASE WHEN CURRENT_TIMESTAMP > t.sla_due_at AND t.status NOT IN ('RESOLVED', 'CLOSED') " +
                "     THEN 'BREACHED' ELSE 'ON_TIME' END AS sla_status " +
                "FROM TICKETS t ORDER BY t.ticket_id DESC";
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
        // Step A: Try to claim ONLY if the ticket is still OPEN
        String updateSql = "UPDATE TICKETS SET status = 'IN_PROGRESS', assigned_to = ? " +
                "WHERE ticket_id = ? AND status = 'OPEN'";
        int rowsUpdated = jdbcTemplate.update(updateSql, engineerId, id);

        // Step B: If 0 rows changed, someone else already claimed it!
        if (rowsUpdated == 0) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body("409 Conflict: Ticket #" + id + " is already claimed or does not exist.");
        }

        // Step C: Log the change in TICKET_HISTORY
        String historySql = "INSERT INTO TICKET_HISTORY (ticket_id, old_status, new_status, changed_by) " +
                "VALUES (?, 'OPEN', 'IN_PROGRESS', ?)";
        jdbcTemplate.update(historySql, id, engineerId);

        return "Ticket #" + id + " claimed successfully by Engineer #" + engineerId;
    }

    // 4. RESOLVE A TICKET (with Audit Log)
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

        return "Ticket #" + id + " marked as RESOLVED!";
    }

    // 5. VIEW AUDIT HISTORY FOR A TICKET
    @GetMapping("/{id}/history")
    public Object getTicketHistory(@PathVariable int id) {
        String sql = "SELECT * FROM TICKET_HISTORY WHERE ticket_id = ? ORDER BY changed_at DESC";
        return jdbcTemplate.queryForList(sql, id);
    }
}