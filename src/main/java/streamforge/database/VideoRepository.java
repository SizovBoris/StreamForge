package streamforge.database;

import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static streamforge.database.Sql.rows;
import static streamforge.database.Sql.update;

@Repository
public class VideoRepository {

    private final Database database;

    public record Job(UUID id, int attempt) {}

    public VideoRepository(Database database) {
        this.database = database;
    }

    public List<Map<String, Object>> list(String user) throws SQLException {

        return database.transaction(connection -> rows(connection, """
                SELECT id, title, bytes, status, duration, qualities, created_at, shared_at, restricted,
                       (SELECT display_name FROM accounts WHERE username = author) AS author,
                       COALESCE(author = ?, false) AS mine, attempt, progress, error
                FROM videos WHERE (status = 'READY' AND shared_at IS NOT NULL AND NOT restricted
                    AND NOT EXISTS (SELECT FROM accounts WHERE username = author AND blocked))
                    OR (author = ? AND status <> 'DELETED')
                ORDER BY COALESCE(shared_at, created_at) DESC
                """, user, user));
    }

    public List<Map<String, Object>> history(UUID id, String user) throws SQLException {

        return database.transaction(connection -> rows(connection, """
                SELECT h.attempt, h.status, h.recorded_at FROM history h
                JOIN videos v ON v.id = h.video_id WHERE video_id = ? AND v.author = ? ORDER BY h.id
                """, id, user));
    }

    public void add(UUID id, String title, long bytes, String user) throws SQLException {

        change("INSERT INTO videos(id, title, bytes, status, author) VALUES (?, ?, ?, 'QUEUED', ?)",
                id, title, bytes, user);
    }

    public void recover() throws SQLException {

        // One local worker. A crash can leave a partial rendition or a lost broker message.
        change("""
                UPDATE videos SET status = 'QUEUED', published_at = NULL, progress = 0, attempt = attempt + 1
                WHERE status IN ('PROCESSING', 'QUEUED')
                """);
    }

    public Job pending() throws SQLException {

        return job("""
                SELECT id, attempt FROM videos WHERE status = 'QUEUED'
                    AND (published_at IS NULL OR published_at < now() - interval '1 minute')
                ORDER BY created_at LIMIT 1
                """);
    }

    public void published(Job job) throws SQLException {

        change("UPDATE videos SET published_at = now() WHERE id = ? AND attempt = ?",
                job.id(), job.attempt());
    }

    public void accept(Job job) throws SQLException {

        change("""
                UPDATE videos SET status = 'AVAILABLE'
                WHERE id = ? AND attempt = ? AND status = 'QUEUED'
                """, job.id(), job.attempt());
    }

    public Job claim() throws SQLException {

        return job("""
                UPDATE videos SET status = 'PROCESSING' WHERE id = (
                    SELECT id FROM videos WHERE status = 'AVAILABLE'
                    ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED
                ) RETURNING id, attempt
                """);
    }

    private Job job(String sql) throws SQLException {

        var result = database.transaction(connection -> rows(connection, sql));
        if (result.isEmpty()) {
            return null;
        }

        var row = result.getFirst();
        return new Job((UUID) row.get("id"), (int) row.get("attempt"));
    }

    public void progress(Job job, int percent) throws SQLException {

        change("UPDATE videos SET progress = ? WHERE id = ? AND attempt = ? AND status = 'PROCESSING'",
                percent, job.id(), job.attempt());
    }

    public void complete(Job job, double duration, String qualities) throws SQLException {

        change("""
                UPDATE videos SET status = 'READY', progress = 100, duration = ?, qualities = ?
                WHERE id = ? AND attempt = ? AND status = 'PROCESSING'
                """, duration, qualities, job.id(), job.attempt());
    }

    public void fail(Job job, String error) throws SQLException {

        change("""
                UPDATE videos SET status = 'FAILED', error = ?
                WHERE id = ? AND attempt = ? AND status = 'PROCESSING'
                """, error, job.id(), job.attempt());
    }

    public boolean retry(UUID id, int attempt, String user) throws SQLException {

        return change("""
                UPDATE videos SET status = 'QUEUED', attempt = attempt + 1, progress = 0,
                    published_at = NULL, error = NULL WHERE id = ? AND status = 'FAILED' AND attempt = ? AND author = ?
                """, id, attempt, user);
    }

    public boolean delete(UUID id, String user) throws SQLException {

        return change("UPDATE videos SET status = 'DELETED' WHERE id = ? AND status <> 'PROCESSING' AND author = ?",
                id, user);
    }

    public Job deleted() throws SQLException {
        return job("SELECT id, attempt FROM videos WHERE status = 'DELETED' LIMIT 1");
    }

    public void forget(UUID id) throws SQLException {
        change("DELETE FROM videos WHERE id = ? AND status = 'DELETED'", id);
    }

    public boolean publish(UUID id, String user, String title) throws SQLException {

        return change("""
                UPDATE videos SET title = ?, shared_at = now()
                WHERE id = ? AND author = ? AND status = 'READY' AND shared_at IS NULL AND NOT restricted
                """, title, id, user);
    }

    public boolean hide(UUID id, String user) throws SQLException {

        return change("""
                UPDATE videos SET shared_at = NULL
                WHERE id = ? AND author = ? AND shared_at IS NOT NULL
                """, id, user);
    }

    public boolean ready(UUID id, String user) throws SQLException {

        return database.transaction(connection -> !rows(connection, """
                SELECT id FROM videos WHERE id = ? AND status = 'READY'
                    AND (author = ? OR (shared_at IS NOT NULL AND NOT restricted
                        AND NOT EXISTS (SELECT FROM accounts WHERE username = author AND blocked)))
                """, id, user).isEmpty());
    }

    private boolean change(String sql, Object... args) throws SQLException {
        return database.transaction(connection -> update(connection, sql, args) == 1);
    }
}
