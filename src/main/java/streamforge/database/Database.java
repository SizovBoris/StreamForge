package streamforge.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;

import static java.nio.charset.StandardCharsets.UTF_8;

public class Database implements AutoCloseable {

    private final HikariDataSource pool;

    @FunctionalInterface
    public interface Transaction<T> {
        T run(Connection connection) throws SQLException;
    }

    public Database(String password) throws SQLException, IOException {

        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:postgresql://127.0.0.1:15439/service");
        config.setUsername("service");
        config.setPassword(password);
        config.setMaximumPoolSize(10);
        config.setConnectionTimeout(3000);
        pool = new HikariDataSource(config);

        try (var stream = Database.class.getResourceAsStream("/schema.sql");
             Connection connection = pool.getConnection();
             var statement = connection.createStatement()) {

            statement.execute(new String(stream.readAllBytes(), UTF_8));
        }
    }

    public <T> T transaction(Transaction<T> transaction) throws SQLException {

        try (Connection connection = pool.getConnection()) {

            connection.setAutoCommit(false);
            try {
                T result = transaction.run(connection);
                connection.commit();
                return result;
            }
            catch (SQLException | RuntimeException exception) {
                connection.rollback();
                throw exception;
            }
        }
    }

    @Override
    public void close() {
        pool.close();
    }
}
