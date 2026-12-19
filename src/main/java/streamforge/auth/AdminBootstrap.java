package streamforge.auth;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Base64;

@Component
@DependsOn("database")
public class AdminBootstrap implements InitializingBean {

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;

    public AdminBootstrap(JdbcTemplate jdbc, PasswordEncoder passwords) {
        this.jdbc = jdbc;
        this.passwords = passwords;
    }

    @Override
    public void afterPropertiesSet() throws IOException {

        if (Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT FROM accounts WHERE role = 'ADMIN')", Boolean.class))) {
            return;
        }

        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        String password = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Path directory = Files.createDirectories(Path.of(".private"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        Path file = Files.createTempFile(directory, "initial-", ".txt");
        Files.writeString(file, password + System.lineSeparator());

        int inserted = jdbc.update("""
                INSERT INTO accounts(username, display_name, email, encoded_password, role, channel_name, handle)
                VALUES (replace(gen_random_uuid()::text, '-', ''), 'Администратор',
                        'admin@streamforge.local', ?, 'ADMIN', 'Администратор', 'sf_admin') ON CONFLICT DO NOTHING
                """, passwords.encode(password));
        if (inserted == 0) {
            Files.delete(file);
            throw new IllegalStateException("Reserved admin email is already in use");
        }
        Files.move(file, directory.resolve("admin-password"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }
}
