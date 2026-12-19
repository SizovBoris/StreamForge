package streamforge.auth;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;

@Service
public class Accounts {

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;
    private final String dummy;

    public Accounts(JdbcTemplate jdbc, PasswordEncoder passwords) {

        this.jdbc = jdbc;
        this.passwords = passwords;
        this.dummy = passwords.encode("unavailable");
    }

    @Transactional
    public void register(String username, String email, String password) {

        int count = jdbc.update("""
                INSERT INTO accounts(username, email, encoded_password)
                VALUES (?, ?, ?) ON CONFLICT DO NOTHING
                """, username, email.toLowerCase(Locale.ROOT), passwords.encode(password));
        if (count == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        jdbc.update("INSERT INTO confirmations(username) VALUES (?)", username);
    }

    public void authenticate(String username, String password, boolean requireVerified) {

        var rows = jdbc.queryForList("""
                SELECT encoded_password, verified_at FROM accounts
                WHERE username = ? AND encoded_password IS NOT NULL
                """, username);

        String hash = rows.isEmpty() ? dummy : (String) rows.getFirst().get("encoded_password");
        if (!passwords.matches(password, hash) || rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        if (requireVerified && rows.getFirst().get("verified_at") == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    public void resend(String username, String password) {

        authenticate(username, password, false);
        int count = jdbc.update("""
                UPDATE confirmations SET requested_at = now(), next_send = now(), attempts = 0
                WHERE username = ? AND requested_at < now() - interval '60 seconds'
                """, username);
        if (count == 0) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        }
    }

    @Transactional
    public void verify(String token, String password) {

        var users = jdbc.queryForList("""
                SELECT username FROM confirmations WHERE token_hash = ? AND expires_at > now()
                """, String.class, ConfirmationMail.digest(token));
        if (users.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.GONE);
        }

        String username = users.getFirst();
        authenticate(username, password, false);
        if (jdbc.update("DELETE FROM confirmations WHERE token_hash = ? AND expires_at > now()",
                ConfirmationMail.digest(token)) != 1) {
            throw new ResponseStatusException(HttpStatus.GONE);
        }
        jdbc.update("UPDATE accounts SET verified_at = now() WHERE username = ?", username);
    }
}
