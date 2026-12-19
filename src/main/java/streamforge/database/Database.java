package streamforge.database;

import org.springframework.stereotype.Component;

import javax.sql.DataSource;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;

import static java.nio.charset.StandardCharsets.UTF_8;

@Component
public class Database {

    private final DataSource pool;

    @FunctionalInterface
    public interface Transaction<T> {
        T run(Connection connection) throws SQLException;
    }

    public Database(DataSource pool) throws SQLException, IOException {

        this.pool = pool;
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

}
