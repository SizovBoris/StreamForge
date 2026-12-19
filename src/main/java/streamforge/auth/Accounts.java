package streamforge.auth;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.UUID;

@Service
public class Accounts {

    public enum Role {
        USER, MODERATOR, ADMIN
    }

    public record Member(String id, String username, Role role, boolean blocked) {}

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;
    private final String dummy;

    public Accounts(JdbcTemplate jdbc, PasswordEncoder passwords) {

        this.jdbc = jdbc;
        this.passwords = passwords;
        this.dummy = passwords.encode(UUID.randomUUID().toString());
    }

    public String register(String username, String email, String password) {

        String id = UUID.randomUUID().toString().replace("-", "");
        int count = jdbc.update("""
                INSERT INTO accounts(username, display_name, email, encoded_password, channel_name, handle)
                VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, id, username.strip(), email.toLowerCase(Locale.ROOT), passwords.encode(password),
                username.strip(), "sf_" + id.substring(0, 12));
        if (count == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        return id;
    }

    public String authenticate(String email, String password) {

        var rows = jdbc.queryForList("""
                SELECT username, encoded_password, blocked FROM accounts
                WHERE lower(email) = ? AND encoded_password IS NOT NULL
                """, email.toLowerCase(Locale.ROOT));

        String hash = rows.isEmpty() ? dummy : (String) rows.getFirst().get("encoded_password");
        if (!passwords.matches(password, hash) || rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        if (Boolean.TRUE.equals(rows.getFirst().get("blocked"))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return (String) rows.getFirst().get("username");
    }

    public Member member(String id) {

        var rows = jdbc.query("""
                SELECT username, display_name, role, blocked FROM accounts WHERE username = ?
                """, (row, index) -> new Member(row.getString(1), row.getString(2),
                Role.valueOf(row.getString(3)), row.getBoolean(4)), id);
        return rows.isEmpty() ? null : rows.getFirst();
    }
}
