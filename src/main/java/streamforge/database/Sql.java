package streamforge.database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Sql {

    private Sql() {}

    private static PreparedStatement prepare(Connection connection, String sql, Object[] args)
            throws SQLException {

        PreparedStatement statement = connection.prepareStatement(sql);

        for (int i = 0; i < args.length; i++) {
            statement.setObject(i + 1, args[i]);
        }

        return statement;
    }

    public static int update(Connection connection, String sql, Object... args) throws SQLException {

        try (var statement = prepare(connection, sql, args)) {
            return statement.executeUpdate();
        }
    }

    public static List<Map<String, Object>> rows(Connection connection, String sql, Object... args)
            throws SQLException {

        List<Map<String, Object>> result = new ArrayList<>();
        try (var statement = prepare(connection, sql, args);
             var rows = statement.executeQuery()) {

            var metadata = rows.getMetaData();
            while (rows.next()) {

                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 1; i <= metadata.getColumnCount(); i++) {
                    row.put(metadata.getColumnLabel(i), rows.getObject(i));
                }
                result.add(row);
            }
        }

        return result;
    }
}
