package ru.psychtest.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import ru.psychtest.model.Respondent;

public final class RespondentRepository {
    public List<Respondent> findAll() throws SQLException {
        String sql = """
                SELECT respondent_id, pseudonym, birth_year, gender, consent_signed
                FROM respondents
                ORDER BY pseudonym
                """;
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            List<Respondent> respondents = new ArrayList<>();
            while (resultSet.next()) {
                int birthYearValue = resultSet.getInt("birth_year");
                Integer birthYear = resultSet.wasNull() ? null : birthYearValue;
                respondents.add(new Respondent(
                        resultSet.getLong("respondent_id"),
                        resultSet.getString("pseudonym"),
                        birthYear,
                        resultSet.getString("gender"),
                        resultSet.getBoolean("consent_signed")));
            }
            return respondents;
        }
    }

    public void create(String pseudonym, Integer birthYear, String gender, boolean consentSigned)
            throws SQLException {
        String sql = """
                INSERT INTO respondents (pseudonym, birth_year, gender, consent_signed)
                VALUES (?, ?, ?, ?)
                """;
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, pseudonym);
            if (birthYear == null) {
                statement.setNull(2, java.sql.Types.SMALLINT);
            } else {
                statement.setInt(2, birthYear);
            }
            if (gender == null || gender.isBlank()) {
                statement.setNull(3, java.sql.Types.VARCHAR);
            } else {
                statement.setString(3, gender);
            }
            statement.setBoolean(4, consentSigned);
            statement.executeUpdate();
        }
    }

    public void update(
            long respondentId,
            String pseudonym,
            Integer birthYear,
            String gender,
            boolean consentSigned) throws SQLException {
        String sql = """
                UPDATE respondents
                SET pseudonym = ?, birth_year = ?, gender = ?, consent_signed = ?
                WHERE respondent_id = ?
                """;
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, pseudonym);
            if (birthYear == null) {
                statement.setNull(2, java.sql.Types.SMALLINT);
            } else {
                statement.setInt(2, birthYear);
            }
            if (gender == null || gender.isBlank()) {
                statement.setNull(3, java.sql.Types.VARCHAR);
            } else {
                statement.setString(3, gender);
            }
            statement.setBoolean(4, consentSigned);
            statement.setLong(5, respondentId);
            if (statement.executeUpdate() != 1) {
                throw new SQLException("Профиль обследуемого не найден.");
            }
        }
    }
}
