package streamforge.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import streamforge.database.VideoRepository;
import streamforge.media.MediaStore;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.file.Files;
import java.security.Principal;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;

import static java.nio.charset.StandardCharsets.UTF_8;

@RestController
public class VideoController {

    private final VideoRepository videos;
    private final MediaStore store;
    private final Semaphore uploads = new Semaphore(2);

    public VideoController(VideoRepository videos, MediaStore store) {
        this.videos = videos;
        this.store = store;
    }

    @GetMapping("/api/videos")
    public List<Map<String, Object>> list(Principal user) throws SQLException {
        return videos.list(user.getName());
    }

    @PostMapping("/api/videos")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, UUID> upload(Principal user, @RequestHeader("X-Title") String name,
                                    HttpServletRequest request) throws SQLException, IOException {

        String title = title(name);
        if (!uploads.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        }

        try {
            UUID id = UUID.randomUUID();
            long size = store.save(id, request.getInputStream());
            videos.add(id, title, size, user.getName());
            return Map.of("id", id);
        }
        finally {
            uploads.release();
        }
    }

    @GetMapping("/api/videos/{id}/history")
    public List<Map<String, Object>> history(@PathVariable UUID id, Principal user) throws SQLException {
        return videos.history(id, user.getName());
    }

    @PostMapping("/api/videos/{id}/publish")
    public ResponseEntity<Void> publish(@PathVariable UUID id, Principal user,
                                         @RequestHeader("X-Title") String name) throws SQLException {
        return result(videos.publish(id, user.getName(), title(name)));
    }

    @PostMapping("/api/videos/{id}/hide")
    public ResponseEntity<Void> hide(@PathVariable UUID id, Principal user) throws SQLException {
        return result(videos.hide(id, user.getName()));
    }

    @DeleteMapping("/api/videos/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id, Principal user) throws SQLException {
        return result(videos.delete(id, user.getName()));
    }

    @PostMapping("/api/videos/{id}/retry")
    public ResponseEntity<Void> retry(@PathVariable UUID id, Principal user,
                                      @RequestHeader("X-Attempt") int attempt) throws SQLException {
        return ResponseEntity.status(videos.retry(id, attempt, user.getName()) ? 202 : 409).build();
    }

    @GetMapping("/media/{id}/{file}")
    public ResponseEntity<FileSystemResource> media(@PathVariable UUID id, @PathVariable String file,
                                                     Principal user) throws SQLException {

        var path = store.folder(id).resolve(file);
        if (!file.matches("poster\\.jpg|master\\.m3u8|[0-9]+p(\\.m3u8|-[0-9]{5}\\.ts)") ||
                !videos.ready(id, user.getName()) || !Files.isRegularFile(path)) {
            return ResponseEntity.notFound().build();
        }

        String type = file.endsWith(".jpg") ? "image/jpeg" :
                file.endsWith(".ts") ? "video/mp2t" : "application/vnd.apple.mpegurl";
        return ResponseEntity.ok().header("Content-Type", type).body(new FileSystemResource(path));
    }

    private ResponseEntity<Void> result(boolean success) {
        return ResponseEntity.status(success ? 204 : 409).build();
    }

    private String title(String name) {

        String title = URLDecoder.decode(name, UTF_8).strip();
        if (title.isBlank() || title.length() > 120 || title.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException();
        }
        return title;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> invalid() {
        return Map.of("error", "Проверьте файл и название");
    }
}
