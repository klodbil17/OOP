package com.quizapp.db;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/** Opens the SQLite file and creates the tables. One shared connection; DAOs synchronize on it. */
public class Database implements AutoCloseable {
    private final Connection connection;

    public Database(String path) {
        try {
            connection = DriverManager.getConnection("jdbc:sqlite:" + path);
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA foreign_keys=ON");
                st.execute("PRAGMA journal_mode=WAL");
                for (String sql : loadSchema().split(";")) {
                    if (!sql.isBlank()) st.execute(sql);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not open database " + path + ": " + e.getMessage(), e);
        }
    }

    private static String loadSchema() {
        try (InputStream in = Database.class.getResourceAsStream("/schema.sql")) {
            if (in == null) throw new IllegalStateException("schema.sql not found on classpath");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Could not read schema.sql", e);
        }
    }

    public Connection getConnection() { return connection; }

    @Override
    public void close() {
        try {
            connection.close();
        } catch (SQLException ignored) {
            // nothing sensible to do while closing
        }
    }
}
