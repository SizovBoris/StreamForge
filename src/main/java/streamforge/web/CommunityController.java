package streamforge.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/videos/{id}")
@Transactional
public class CommunityController {

    public enum Action {
        LIKE, REPOST, SAVE, VIEW
    }

    public record Comment(@NotBlank @Size(max = 2000) String body, UUID parent) {}

    private final JdbcTemplate jdbc;

    public CommunityController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private String author(UUID video) {

        var rows = jdbc.queryForList("SELECT author FROM published_videos WHERE id = ? FOR SHARE",
                String.class, video);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return rows.getFirst();
    }

    @PutMapping("/actions/{action}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void add(@PathVariable UUID id, @PathVariable Action action, Principal user) {

        String owner = author(id);
        if (action == Action.REPOST && owner.equals(user.getName())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }

        jdbc.update("""
                INSERT INTO video_actions(video_id, viewer, kind) VALUES (?, ?, ?)
                ON CONFLICT DO NOTHING
                """, id, user.getName(), action.name());
    }

    @DeleteMapping("/actions/{action}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable UUID id, @PathVariable Action action, Principal user) {

        if (action == Action.VIEW) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        jdbc.update("DELETE FROM video_actions WHERE video_id = ? AND viewer = ? AND kind = ?",
                id, user.getName(), action.name());
    }

    @GetMapping("/comments")
    public List<Map<String, Object>> comments(@PathVariable UUID id, Principal user) {

        String owner = author(id);
        return jdbc.queryForList("""
                SELECT c.id, parent, c.created_at,
                       CASE WHEN NOT a.blocked AND body IS NOT NULL THEN writer END AS writer,
                       CASE WHEN NOT a.blocked THEN body END AS body,
                       (writer = ? OR ? OR EXISTS (
                          SELECT FROM accounts m WHERE m.username = ? AND
                              (m.role = 'ADMIN' OR (m.role = 'MODERATOR' AND a.role = 'USER'))
                       )) AS removable
                FROM comments c JOIN accounts a ON a.username = writer
                WHERE video_id = ? AND ((body IS NOT NULL AND NOT a.blocked) OR EXISTS (
                    SELECT FROM comments child JOIN accounts b ON b.username = child.writer
                    WHERE child.parent = c.id AND child.body IS NOT NULL AND NOT b.blocked
                )) ORDER BY c.created_at, c.id
                """, user.getName(), owner.equals(user.getName()), user.getName(), id);
    }

    @PostMapping("/comments")
    @ResponseStatus(HttpStatus.CREATED)
    public void comment(@PathVariable UUID id, Principal user, @Valid @RequestBody Comment comment) {

        author(id);
        if (comment.parent() != null && jdbc.queryForList("""
                SELECT c.id FROM comments c JOIN accounts a ON a.username = writer
                WHERE c.id = ? AND video_id = ? AND parent IS NULL AND body IS NOT NULL AND NOT blocked
                FOR SHARE
                """, comment.parent(), id).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        jdbc.update("INSERT INTO comments(video_id, writer, parent, body) VALUES (?, ?, ?, ?)",
                id, user.getName(), comment.parent(), comment.body().strip());
    }

    @DeleteMapping("/comments/{comment}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id, @PathVariable UUID comment, Principal user) {

        String owner = author(id);
        int updated = jdbc.update("""
                UPDATE comments c SET body = NULL FROM accounts m, accounts a
                WHERE c.id = ? AND video_id = ? AND body IS NOT NULL
                  AND m.username = ? AND a.username = writer AND
                  (writer = m.username OR m.username = ? OR m.role = 'ADMIN'
                   OR (m.role = 'MODERATOR' AND a.role = 'USER'))
                """, comment, id, user.getName(), owner);
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }
}
