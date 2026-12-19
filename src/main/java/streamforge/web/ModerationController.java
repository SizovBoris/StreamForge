package streamforge.web;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import streamforge.auth.Accounts.Role;

import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@Transactional
public class ModerationController {

    private final JdbcTemplate jdbc;

    public ModerationController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/mod/users")
    public List<Map<String, Object>> users() {

        return jdbc.queryForList("""
                SELECT username AS id, display_name AS name, role, blocked,
                    (SELECT count(*) FROM videos WHERE author = username AND status <> 'DELETED') AS total
                FROM accounts ORDER BY created_at DESC
                """);
    }

    @GetMapping("/api/mod/videos")
    public List<Map<String, Object>> videos() {

        return jdbc.queryForList("""
                SELECT v.id, v.title, v.restricted, a.display_name AS name, a.username AS owner, a.role
                FROM videos v JOIN accounts a ON a.username = v.author
                WHERE v.status = 'READY' AND (v.shared_at IS NOT NULL OR v.restricted)
                ORDER BY v.created_at DESC
                """);
    }

    @GetMapping("/api/admin/log")
    public List<Map<String, Object>> history() {

        return jdbc.queryForList("""
                SELECT display_name AS name, actor, action, target, recorded_at
                FROM moderation_log JOIN accounts ON actor = username ORDER BY id DESC LIMIT 100
                """);
    }

    @PostMapping("/api/admin/users/{id}/role/{role}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void assign(Principal principal, @PathVariable String id, @PathVariable Role role) {

        int count = jdbc.update("""
                UPDATE accounts SET role = ? WHERE username = ? AND username <> ?
                AND NOT blocked AND role <> ?
                """, role.name(), id, principal.getName(), role.name());
        record(count, principal, role.name(), id);
    }

    @PostMapping("/api/mod/users/{id}/block/{blocked}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void block(Principal principal, @PathVariable String id, @PathVariable boolean blocked) {

        int count = jdbc.update("""
                UPDATE accounts SET blocked = ? WHERE username = ? AND username <> ?
                AND (role = 'USER' OR (role = 'MODERATOR' AND EXISTS (
                    SELECT FROM accounts WHERE username = ? AND role = 'ADMIN')))
                """, blocked, id, principal.getName(), principal.getName());
        record(count, principal, blocked ? "BLOCK" : "UNBLOCK", id);
    }

    @PostMapping("/api/mod/videos/{id}/restrict/{restricted}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void restrict(Principal principal, @PathVariable UUID id, @PathVariable boolean restricted) {

        int count = jdbc.update("""
                UPDATE videos v SET restricted = ? FROM accounts a
                WHERE v.id = ? AND v.author = a.username AND v.status = 'READY'
                AND (v.shared_at IS NOT NULL OR v.restricted) AND a.username <> ?
                AND (a.role = 'USER' OR (a.role = 'MODERATOR' AND EXISTS (
                    SELECT FROM accounts WHERE username = ? AND role = 'ADMIN')))
                """, restricted, id, principal.getName(), principal.getName());
        record(count, principal, restricted ? "RESTRICT" : "RESTORE", id.toString());
    }

    private void record(int count, Principal principal, String action, String target) {

        if (count != 1) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        jdbc.update("INSERT INTO moderation_log(actor, action, target) VALUES (?, ?, ?)",
                principal.getName(), action, target);
    }
}
