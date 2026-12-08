package ru.psychtest.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import ru.psychtest.model.StaffUser;
import ru.psychtest.security.PasswordHasher;

public final class AuthRepository {
    public boolean hasAccounts() throws SQLException {
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT EXISTS (SELECT 1 FROM staff_users)");
             ResultSet resultSet = statement.executeQuery()) {
            resultSet.next();
            return resultSet.getBoolean(1);
        }
    }

    public void createFirstAdmin(String login, char[] password, String fullName) throws SQLException {
        String insertUser = """
                INSERT INTO staff_users (login, password_hash, full_name)
                SELECT ?, ?, ?
                WHERE NOT EXISTS (SELECT 1 FROM staff_users)
                RETURNING staff_id
                """;
        try (Connection connection = Database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement lock = connection.prepareStatement(
                        "LOCK TABLE staff_users IN SHARE ROW EXCLUSIVE MODE")) {
                    lock.execute();
                }
                long staffId;
                try (PreparedStatement statement = connection.prepareStatement(insertUser)) {
                    statement.setString(1, login);
                    statement.setString(2, PasswordHasher.hash(password));
                    statement.setString(3, fullName);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        if (!resultSet.next()) {
                            throw new SQLException("Первый администратор уже создан.");
                        }
                        staffId = resultSet.getLong(1);
                    }
                }
                assignRole(connection, staffId, "ADMIN");
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    public StaffUser authenticate(String login, char[] password) throws SQLException {
        String sql = """
                SELECT staff_id, full_name, password_hash
                FROM staff_users
                WHERE login = ? AND is_active
                """;
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, login);
            long staffId;
            String fullName;
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()
                        || !PasswordHasher.verify(password, resultSet.getString("password_hash"))) {
                    return null;
                }
                staffId = resultSet.getLong("staff_id");
                fullName = resultSet.getString("full_name");
            }
            return new StaffUser(staffId, fullName, findRoles(connection, staffId));
        }
    }

    public void createStaffUser(String login, String fullName, char[] password, String roleCode)
            throws SQLException {
        String insertUser = """
                INSERT INTO staff_users (login, password_hash, full_name)
                VALUES (?, ?, ?)
                RETURNING staff_id
                """;
        try (Connection connection = Database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                long staffId;
                try (PreparedStatement statement = connection.prepareStatement(insertUser)) {
                    statement.setString(1, login);
                    statement.setString(2, PasswordHasher.hash(password));
                    statement.setString(3, fullName);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        resultSet.next();
                        staffId = resultSet.getLong(1);
                    }
                }
                assignRole(connection, staffId, roleCode);
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    public List<StaffAccount> findStaffAccounts() throws SQLException {
        String sql = """
                SELECT u.staff_id, u.login, u.full_name, u.is_active,
                       string_agg(r.title, ', ' ORDER BY r.title) AS roles
                FROM staff_users u
                LEFT JOIN staff_user_roles ur ON ur.staff_id = u.staff_id
                LEFT JOIN roles r ON r.role_id = ur.role_id
                GROUP BY u.staff_id, u.login, u.full_name, u.is_active
                ORDER BY u.full_name
                """;
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            List<StaffAccount> accounts = new ArrayList<>();
            while (resultSet.next()) {
                accounts.add(new StaffAccount(
                        resultSet.getLong("staff_id"),
                        resultSet.getString("login"),
                        resultSet.getString("full_name"),
                        resultSet.getBoolean("is_active"),
                        resultSet.getString("roles")));
            }
            return accounts;
        }
    }

    private Set<String> findRoles(Connection connection, long staffId) throws SQLException {
        String sql = """
                SELECT r.code
                FROM roles r
                JOIN staff_user_roles ur ON ur.role_id = r.role_id
                WHERE ur.staff_id = ?
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, staffId);
            try (ResultSet resultSet = statement.executeQuery()) {
                Set<String> roles = new HashSet<>();
                while (resultSet.next()) {
                    roles.add(resultSet.getString(1));
                }
                return Set.copyOf(roles);
            }
        }
    }

    private void assignRole(Connection connection, long staffId, String roleCode) throws SQLException {
        String sql = """
                INSERT INTO staff_user_roles (staff_id, role_id)
                SELECT ?, role_id FROM roles WHERE code = ?
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, staffId);
            statement.setString(2, roleCode);
            if (statement.executeUpdate() != 1) {
                throw new SQLException("Роль " + roleCode + " не найдена в таблице roles.");
            }
        }
    }

    private void rollback(Connection connection, Throwable originalException) {
        try {
            connection.rollback();
        } catch (SQLException rollbackException) {
            originalException.addSuppressed(rollbackException);
        }
    }

    public record StaffAccount(
            long id,
            String login,
            String fullName,
            boolean active,
            String roles) {
    }
}
