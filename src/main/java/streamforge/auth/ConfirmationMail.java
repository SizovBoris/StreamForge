package streamforge.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import jakarta.mail.MessagingException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

import static java.nio.charset.StandardCharsets.UTF_8;

@Service
public class ConfirmationMail {

    private final JdbcTemplate jdbc;
    private final JavaMailSender mail;
    private final SecureRandom random = new SecureRandom();
    private final String sender;
    private final String baseUrl;

    public ConfirmationMail(JdbcTemplate jdbc, JavaMailSender mail,
                            @Value("${streamforge.sender}") String sender,
                            @Value("${streamforge.base-url}") String baseUrl) {

        this.jdbc = jdbc;
        this.mail = mail;
        this.sender = sender;
        this.baseUrl = baseUrl;
    }

    static byte[] digest(String token) {

        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(UTF_8));
        }
        catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    @Scheduled(fixedDelay = 3_600_000)
    public void releaseExpiredRegistrations() {
        jdbc.update("""
                DELETE FROM accounts WHERE verified_at IS NULL AND username IN (
                    SELECT username FROM confirmations WHERE requested_at < now() - interval '24 hours'
                )
                """);
    }

    @Scheduled(fixedDelay = 1500)
    public void deliver() {

        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var rows = jdbc.queryForList("""
                UPDATE confirmations c SET token_hash = ?, expires_at = now() + interval '30 minutes',
                    attempts = attempts + 1, next_send = now() + interval '1 minute'
                FROM accounts a WHERE c.username = a.username AND c.username = (
                    SELECT username FROM confirmations WHERE next_send <= now() AND attempts < 5
                    ORDER BY next_send LIMIT 1 FOR UPDATE SKIP LOCKED
                ) RETURNING a.email, a.username
                """, digest(token));
        if (rows.isEmpty()) {
            return;
        }

        var row = rows.getFirst();
        try {
            send((String) row.get("email"), (String) row.get("username"), baseUrl + "/#verify=" + token);
            jdbc.update("UPDATE confirmations SET next_send = NULL WHERE token_hash = ?", digest(token));
        }
        catch (MailException | MessagingException exception) {
            System.err.println("Confirmation delivery failed. Check SMTP configuration.");
        }
    }

    private void send(String email, String name, String link) throws MessagingException {

        var message = mail.createMimeMessage();
        var helper = new MimeMessageHelper(message, true, UTF_8.name());
        helper.setFrom(sender);
        helper.setTo(email);
        helper.setSubject("StreamForge · Подтвердите почту");
        helper.setText("Подтвердите почту для @" + name + " в течение 30 минут. " + link,
                """
                <div style="background:#111215;color:#f5f6f7;padding:36px;font:16px Arial;line-height:1.55">
                    <b style="color:#b5f673">▶ StreamForge</b>
                    <h2>Подтвердите почту, @%s</h2>
                    <p>Откройте ссылку и введите пароль, который вы задали при регистрации.</p>
                    <a href="%s" style="display:inline-block;background:#b5f673;color:#111;padding:12px 20px;
                       border-radius:10px;text-decoration:none">Подтвердить почту</a>
                    <p>Ссылка действует 30 минут и подходит для одного подтверждения.</p>
                    <small>Если вы не создавали аккаунт, проигнорируйте письмо.</small>
                </div>
                """.formatted(name, link));
        mail.send(message);
    }
}
