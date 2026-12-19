package streamforge.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import streamforge.media.Artwork;

import java.security.Principal;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class ArtworkController {

    private final JdbcTemplate jdbc;

    public record Details(@NotBlank @Size(max = 120) String title,
                          @NotNull @Size(max = 5000) String description, byte[] thumbnail) {}

    public ArtworkController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping(value = "/channels/{id}/{kind:avatar|banner}", produces = MediaType.IMAGE_JPEG_VALUE)
    public byte[] channel(@PathVariable String id, @PathVariable String kind) {

        return image("""
                SELECT CASE WHEN ? = 'avatar' THEN avatar ELSE banner END
                FROM accounts WHERE username = ? AND NOT blocked
                """, kind, id);
    }

    @GetMapping(value = "/videos/{id}/thumbnail", produces = MediaType.IMAGE_JPEG_VALUE)
    public byte[] thumbnail(@PathVariable UUID id, Principal user) {

        return image("""
                SELECT thumbnail FROM videos WHERE id = ? AND status = 'READY'
                    AND (author = ? OR id IN (SELECT id FROM published_videos))
                """, id, user.getName());
    }

    private byte[] image(String sql, Object... args) {

        var rows = jdbc.queryForList(sql, byte[].class, args);
        if (rows.isEmpty() || rows.getFirst() == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return rows.getFirst();
    }

    @PutMapping("/videos/{id}/details")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void edit(@PathVariable UUID id, Principal user, @Valid @RequestBody Details details) {

        if (details.title().chars().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }

        boolean change = details.thumbnail() != null;
        int updated = jdbc.update("""
                UPDATE videos SET title = ?, description = ?,
                    thumbnail = CASE WHEN ? THEN ?::bytea ELSE thumbnail END,
                    cover_version = cover_version + ?
                WHERE id = ? AND author = ? AND status = 'READY' AND NOT restricted
                """, details.title().strip(), details.description().strip(), change,
                Artwork.THUMBNAIL.normalize(details.thumbnail()), change ? 1 : 0, id, user.getName());
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }
}
