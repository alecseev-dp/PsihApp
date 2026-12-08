package ru.psychtest.db;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

public final class Database {
    private Database() {
    }

    public static Connection openConnection() throws SQLException {
        return DriverManager.getConnection(
                requiredEnvironmentVariable("PSYCHTEST_DB_URL"),
                requiredEnvironmentVariable("PSYCHTEST_DB_USER"),
                System.getenv().getOrDefault("PSYCHTEST_DB_PASSWORD", ""));
    }

    private static String requiredEnvironmentVariable(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Не задана переменная окружения " + name);
        }
        return value;
    }
}
