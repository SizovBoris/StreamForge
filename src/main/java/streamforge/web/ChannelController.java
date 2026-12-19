package streamforge.web;

import streamforge.media.Artwork;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/channels")
public class ChannelController {

    private final JdbcTemplate jdbc;

    public record Profile(@NotBlank @Size(max = 64) String name,
                          @NotBlank @Pattern(regexp = "[A-Za-z0-9_]{3,32}") String handle,
                          @NotNull @Size(max = 500) String bio, byte[] avatar, byte[] banner) {}

    public ChannelController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    public Map<String, Object> directory(Principal viewer) {

        var channels = jdbc.queryForList("""
                SELECT username AS id, channel_name AS name, handle, bio, art_version,
                    avatar IS NOT NULL AS has_avatar, banner IS NOT NULL AS has_banner,
                    (SELECT count(*) FROM subscriptions s JOIN accounts u ON u.username = s.viewer
                     WHERE channel = a.username AND NOT u.blocked) AS followers,
                    EXISTS (SELECT FROM subscriptions WHERE channel = a.username AND viewer = ?) AS following,
                    (SELECT count(*) FROM published_videos WHERE author = a.username) AS uploads
                FROM accounts a WHERE NOT blocked ORDER BY followers DESC, handle
                """, viewer.getName());

        var reposts = jdbc.queryForList("""
                SELECT video_id, viewer AS channel, r.created_at FROM video_actions r
                JOIN published_videos p ON p.id = video_id JOIN accounts a ON a.username = viewer
                WHERE kind = 'REPOST' AND NOT a.blocked ORDER BY r.created_at DESC
                """);
        return Map.of("channels", channels, "reposts", reposts);
    }

    @PutMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void edit(Principal viewer, @RequestBody @Valid Profile profile) {

        String handle = profile.handle().toLowerCase(Locale.ROOT);
        if (handle.startsWith("sf_") && !handle.equals(jdbc.queryForObject(
                "SELECT handle FROM accounts WHERE username = ?", String.class, viewer.getName()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }

        try {
            jdbc.update("""
                    UPDATE accounts SET channel_name = ?, handle = ?, bio = ?,
                        avatar = CASE WHEN ? THEN ?::bytea ELSE avatar END,
                        banner = CASE WHEN ? THEN ?::bytea ELSE banner END,
                        art_version = art_version + ?
                    WHERE username = ?
                    """, profile.name().strip(), handle, profile.bio().strip(),
                    profile.avatar() != null, Artwork.AVATAR.normalize(profile.avatar()),
                    profile.banner() != null, Artwork.BANNER.normalize(profile.banner()),
                    profile.avatar() != null || profile.banner() != null ? 1 : 0, viewer.getName());
        }
        catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
    }

    @PutMapping("/{id}/subscription")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void subscribe(Principal viewer, @PathVariable String id) {

        if (id.equals(viewer.getName())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        int count = jdbc.update("""
                INSERT INTO subscriptions(viewer, channel)
                SELECT ?, username FROM accounts WHERE username = ? AND NOT blocked
                ON CONFLICT (viewer, channel) DO UPDATE SET channel = excluded.channel
                """, viewer.getName(), id);
        if (count == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    @DeleteMapping("/{id}/subscription")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unsubscribe(Principal viewer, @PathVariable String id) {
        jdbc.update("DELETE FROM subscriptions WHERE viewer = ? AND channel = ?", viewer.getName(), id);
    }
}
