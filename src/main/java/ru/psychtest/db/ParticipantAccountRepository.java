package ru.psychtest.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import ru.psychtest.model.ParticipantAccount;
import ru.psychtest.security.PasswordHasher;

public final class ParticipantAccountRepository {
    public void create(long staffId, long respondentId, String login, char[] password) throws SQLException {
        if (login == null || login.isBlank() || password.length < 12) {
            throw new SQLException("Укажите логин и пароль длиной не менее 12 символов.");
        }
        String sql = """
                INSERT INTO respondent_accounts (respondent_id, login, password_hash)
                VALUES (?, ?, ?)
                """;
        try (Connection connection = Database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement auditUser = connection.prepareStatement(
                        "SELECT set_config('app.user_id', ?, TRUE)")) {
                    auditUser.setString(1, Long.toString(staffId));
                    auditUser.execute();
                }
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setLong(1, respondentId);
                    statement.setString(2, login.trim());
                    statement.setString(3, PasswordHasher.hash(password));
                    statement.executeUpdate();
                }
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackException) {
                    exception.addSuppressed(rollbackException);
                }
                throw exception;
            }
        }
    }

    public ParticipantAccount authenticate(String login, char[] password) throws SQLException {
        String sql = """
                SELECT respondent_id, login, password_hash
                FROM respondent_accounts
                WHERE login = ? AND is_active
                """;
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, login == null ? "" : login.trim());
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()
                        || !PasswordHasher.verify(password, resultSet.getString("password_hash"))) {
                    return null;
                }
                return new ParticipantAccount(
                        resultSet.getLong("respondent_id"),
                        resultSet.getString("login"));
            }
        }
    }
}
