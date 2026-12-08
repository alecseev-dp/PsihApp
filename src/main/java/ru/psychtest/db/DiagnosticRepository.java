package ru.psychtest.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import ru.psychtest.model.Respondent;
import ru.psychtest.model.TestMethod;
import ru.psychtest.model.TestQuestion;
import ru.psychtest.model.TestTrial;
import ru.psychtest.model.TestResultSummary;
import ru.psychtest.model.DynamicsPoint;
import ru.psychtest.model.RemoteSessionPending;
import ru.psychtest.model.SessionMethodDetail;
import ru.psychtest.model.QuestionnaireScaleResult;
import ru.psychtest.model.TremometryPathPoint;
import ru.psychtest.model.RemoteTestPlan;

public final class DiagnosticRepository implements TestRepository {
    public List<Respondent> findRespondents() throws SQLException {
        return new RespondentRepository().findAll();
    }

    public List<TestMethod> findActiveMethods() throws SQLException {
        String sql = """
                SELECT method_id, method_code, title, method_type, instruction
                FROM test_methods
                WHERE is_active
                ORDER BY title
                """;
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            List<TestMethod> methods = new ArrayList<>();
            while (resultSet.next()) {
                methods.add(new TestMethod(
                        resultSet.getInt("method_id"),
                        resultSet.getString("method_code"),
                        resultSet.getString("title"),
                        resultSet.getString("method_type"),
                        resultSet.getString("instruction")));
            }
            return methods;
        }
    }

    public List<TestQuestion> findQuestions(long sessionId, int methodId) throws SQLException {
        String sql = """
                SELECT question_id, question_number, scale_name, question_text,
                       min_value, max_value, reverse_scored
                FROM test_questions
                WHERE method_id = ?
                ORDER BY question_number
                """;
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, methodId);
            try (ResultSet resultSet = statement.executeQuery()) {
                List<TestQuestion> questions = new ArrayList<>();
                while (resultSet.next()) {
                    questions.add(new TestQuestion(
                            resultSet.getLong("question_id"),
                            resultSet.getInt("question_number"),
                            resultSet.getString("scale_name"),
                            resultSet.getString("question_text"),
                            resultSet.getInt("min_value"),
                            resultSet.getInt("max_value"),
                            resultSet.getBoolean("reverse_scored")));
                }
                return questions;
            }
        }
    }

    public long createSession(
            long respondentId,
            long specialistId,
            String testMode,
            int selectedMethodCount) throws SQLException {
        if (selectedMethodCount != 1 && selectedMethodCount != 2 && selectedMethodCount != 5) {
            throw new SQLException("Для экспресс-сессии выберите 1–2 методики, для комплексной — 5.");
        }
        String sessionType = selectedMethodCount == 5 ? "COMPLEX" : "EXPRESS";
        String sql = """
                INSERT INTO test_sessions (respondent_id, specialist_id, test_mode, session_type)
                VALUES (?, ?, ?, ?)
                RETURNING session_id
                """;
        try (Connection connection = Database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                setAuditUser(connection, specialistId);
                long sessionId;
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setLong(1, respondentId);
                    statement.setLong(2, specialistId);
                    statement.setString(3, testMode);
                    statement.setString(4, sessionType);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        if (!resultSet.next()) {
                            throw new SQLException("Не удалось создать сессию.");
                        }
                        sessionId = resultSet.getLong(1);
                    }
                }
                connection.commit();
                return sessionId;
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    public boolean hasParticipantAccount(long respondentId) throws SQLException {
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT EXISTS (SELECT 1 FROM respondent_accounts "
                             + "WHERE respondent_id = ? AND is_active)")) {
            statement.setLong(1, respondentId);
            try (ResultSet resultSet = statement.executeQuery()) {
                resultSet.next();
                return resultSet.getBoolean(1);
            }
        }
    }

    public long createRemoteAssignment(
            long respondentId,
            long specialistId,
            List<TestMethod> methods) throws SQLException {
        int methodCount = methods.size();
        if (methodCount != 1 && methodCount != 2 && methodCount != 5) {
            throw new SQLException("Для удалённого назначения выберите 1–2 или 5 методик.");
        }
        String insertAssignment = """
                INSERT INTO remote_test_assignments (respondent_id, specialist_id)
                SELECT ?, ?
                WHERE EXISTS (
                    SELECT 1 FROM respondents
                    WHERE respondent_id = ? AND consent_signed
                )
                AND EXISTS (
                    SELECT 1 FROM respondent_accounts
                    WHERE respondent_id = ? AND is_active
                )
                RETURNING assignment_id
                """;
        try (Connection connection = Database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                setAuditUser(connection, specialistId);
                long assignmentId;
                try (PreparedStatement statement = connection.prepareStatement(insertAssignment)) {
                    statement.setLong(1, respondentId);
                    statement.setLong(2, specialistId);
                    statement.setLong(3, respondentId);
                    statement.setLong(4, respondentId);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        if (!resultSet.next()) {
                            throw new SQLException(
                                    "Проверьте согласие клиента и наличие активного личного аккаунта.");
                        }
                        assignmentId = resultSet.getLong(1);
                    }
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO remote_assignment_methods (assignment_id, method_id) VALUES (?, ?)")) {
                    for (TestMethod method : methods) {
                        statement.setLong(1, assignmentId);
                        statement.setInt(2, method.id());
                        statement.addBatch();
                    }
                    statement.executeBatch();
                }
                connection.commit();
                return assignmentId;
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    public RemoteTestPlan startRemoteAssignment(long assignmentId, long respondentId)
            throws SQLException {
        try (Connection connection = Database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                long assignedRespondent;
                long specialistId;
                String status;
                try (PreparedStatement statement = connection.prepareStatement(
                        """
                        SELECT respondent_id, specialist_id, assignment_status
                        FROM remote_test_assignments
                        WHERE assignment_id = ?
                        FOR UPDATE
                        """)) {
                    statement.setLong(1, assignmentId);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        if (!resultSet.next()) {
                            throw new SQLException("Дистанционное назначение не найдено.");
                        }
                        assignedRespondent = resultSet.getLong("respondent_id");
                        specialistId = resultSet.getLong("specialist_id");
                        status = resultSet.getString("assignment_status");
                    }
                }
                if (assignedRespondent != respondentId) {
                    throw new SQLException("Нет доступа к этому дистанционному назначению.");
                }
                if (!"assigned".equals(status)) {
                    throw new SQLException("Это назначение уже запущено или завершено.");
                }

                List<TestMethod> methods = new ArrayList<>();
                try (PreparedStatement statement = connection.prepareStatement(
                        """
                        SELECT tm.method_id, tm.method_code, tm.title, tm.method_type, tm.instruction
                        FROM remote_assignment_methods am
                        JOIN test_methods tm ON tm.method_id = am.method_id
                        WHERE am.assignment_id = ? AND tm.is_active
                        ORDER BY tm.title
                        """)) {
                    statement.setLong(1, assignmentId);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        while (resultSet.next()) {
                            methods.add(new TestMethod(
                                    resultSet.getInt("method_id"),
                                    resultSet.getString("method_code"),
                                    resultSet.getString("title"),
                                    resultSet.getString("method_type"),
                                    resultSet.getString("instruction")));
                        }
                    }
                }
                if (methods.isEmpty()) {
                    throw new SQLException("В назначении нет активных методик.");
                }

                setAuditUser(connection, specialistId);
                String sessionType = methods.size() == 5 ? "COMPLEX" : "EXPRESS";
                long sessionId;
                try (PreparedStatement statement = connection.prepareStatement(
                        """
                        INSERT INTO test_sessions (respondent_id, specialist_id, test_mode, session_type)
                        VALUES (?, ?, 'remote', ?)
                        RETURNING session_id
                        """)) {
                    statement.setLong(1, respondentId);
                    statement.setLong(2, specialistId);
                    statement.setString(3, sessionType);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        resultSet.next();
                        sessionId = resultSet.getLong(1);
                    }
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        """
                        UPDATE remote_test_assignments
                        SET assignment_status = 'in_progress', session_id = ?, started_at = CURRENT_TIMESTAMP
                        WHERE assignment_id = ? AND assignment_status = 'assigned'
                        """)) {
                    statement.setLong(1, sessionId);
                    statement.setLong(2, assignmentId);
                    if (statement.executeUpdate() != 1) {
                        throw new SQLException("Назначение уже было запущено.");
                    }
                }
                connection.commit();
                return new RemoteTestPlan(assignmentId, sessionId, methods);
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    public void cancelSession(long sessionId) throws SQLException {
        try (Connection connection = Database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement statement = connection.prepareStatement(
                        "UPDATE test_sessions SET session_status = 'cancelled'"
                                + " WHERE session_id = ? AND session_status = 'in_progress'")) {
                    statement.setLong(1, sessionId);
                    if (statement.executeUpdate() != 1) {
                        throw new SQLException("Сессия не найдена или уже завершена.");
                    }
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        """
                        UPDATE remote_test_assignments
                        SET assignment_status = 'cancelled'
                        WHERE session_id = ? AND assignment_status = 'in_progress'
                        """)) {
                    statement.setLong(1, sessionId);
                    statement.executeUpdate();
                }
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    public List<TestResultSummary> findRecentResults() throws SQLException {
        String sql = """
                SELECT session_id, respondent_code, specialist_name, session_status,
                       integral_index, started_at, method_title, raw_score,
                       normalized_score, baseline_delta
                FROM v_session_protocols_full
                ORDER BY started_at DESC
                LIMIT 500
                """;
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            List<TestResultSummary> rows = new ArrayList<>();
            while (resultSet.next()) {
                rows.add(new TestResultSummary(
                        resultSet.getLong("session_id"),
                        resultSet.getString("respondent_code"),
                        resultSet.getString("specialist_name"),
                        resultSet.getString("session_status"),
                        toLocalDateTime(resultSet, "started_at"),
                        resultSet.getBigDecimal("integral_index"),
                        resultSet.getString("method_title"),
                        resultSet.getBigDecimal("raw_score"),
                        resultSet.getBigDecimal("normalized_score"),
                        resultSet.getBigDecimal("baseline_delta")));
            }
            return rows;
        }
    }

    public List<DynamicsPoint> findUserDynamicsReport(String respondentCode, boolean onlyVerified)
            throws SQLException {
        String sql = """
                SELECT session_id, started_at, session_mode, integral_index, baseline_delta,
                       session_rank, dense_rank
                FROM fn_user_dynamics_report(?::TEXT, ?)
                """;
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, respondentCode);
            statement.setBoolean(2, onlyVerified);
            try (ResultSet resultSet = statement.executeQuery()) {
                List<DynamicsPoint> points = new ArrayList<>();
                while (resultSet.next()) {
                    points.add(new DynamicsPoint(
                            resultSet.getLong("session_id"),
                            toLocalDateTime(resultSet, "started_at"),
                            resultSet.getString("session_mode"),
                            resultSet.getBigDecimal("integral_index"),
                            resultSet.getBigDecimal("baseline_delta"),
                            resultSet.getLong("session_rank"),
                            resultSet.getLong("dense_rank")));
                }
                return points;
            }
        }
    }

    public List<RemoteSessionPending> findRemoteSessionsPending() throws SQLException {
        String sql = """
                SELECT session_id, respondent_code, age_group, gender, started_at, finished_at,
                       specialist_name, context_factors, primary_validity
                FROM v_remote_sessions_pending
                ORDER BY finished_at
                """;
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            List<RemoteSessionPending> sessions = new ArrayList<>();
            while (resultSet.next()) {
                sessions.add(new RemoteSessionPending(
                        resultSet.getLong("session_id"),
                        resultSet.getString("respondent_code"),
                        resultSet.getString("age_group"),
                        resultSet.getString("gender"),
                        toLocalDateTime(resultSet, "started_at"),
                        toLocalDateTime(resultSet, "finished_at"),
                        resultSet.getString("specialist_name"),
                        resultSet.getString("context_factors"),
                        resultSet.getBoolean("primary_validity")));
            }
            return sessions;
        }
    }

    public void verifyRemoteSession(
            long sessionId, long specialistId, boolean isValid, String conclusion) throws SQLException {
        String sql = "CALL sp_verify_remote_session(?, ?, ?, ?)";
        try (Connection connection = Database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                setAuditUser(connection, specialistId);
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setLong(1, sessionId);
                    statement.setLong(2, specialistId);
                    statement.setBoolean(3, isValid);
                    statement.setString(4, conclusion);
                    statement.execute();
                }
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    public List<SessionMethodDetail> findSessionDetails(long sessionId) throws SQLException {
        String sql = """
                SELECT method_code, method_title, raw_score, normalized_score, baseline_delta,
                       validity_status, interpretation
                FROM fn_session_details(?)
                """;
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, sessionId);
            try (ResultSet resultSet = statement.executeQuery()) {
                List<SessionMethodDetail> details = new ArrayList<>();
                while (resultSet.next()) {
                    details.add(new SessionMethodDetail(
                            resultSet.getString("method_code"),
                            resultSet.getString("method_title"),
                            resultSet.getBigDecimal("raw_score"),
                            resultSet.getBigDecimal("normalized_score"),
                            resultSet.getBigDecimal("baseline_delta"),
                            resultSet.getString("validity_status"),
                            resultSet.getString("interpretation")));
                }
                return details;
            }
        }
    }

    public List<QuestionnaireScaleResult> findQuestionnaireScales(long resultId) throws SQLException {
        String sql = """
                SELECT tm.title AS method_title, scales.scale_code, scales.scale_title,
                       scales.raw_score, scales.average_score, scales.normalized_score, scales.baseline_delta,
                       scales.validity_status, scales.interpretation
                FROM test_results tr
                JOIN test_methods tm ON tm.method_id = tr.method_id
                CROSS JOIN LATERAL fn_questionnaire_scales(tr.result_id) scales
                WHERE tr.result_id = ?
                ORDER BY scales.scale_code
                """;
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, resultId);
            try (ResultSet resultSet = statement.executeQuery()) {
                List<QuestionnaireScaleResult> scales = new ArrayList<>();
                while (resultSet.next()) {
                    scales.add(readQuestionnaireScale(resultSet));
                }
                return scales;
            }
        }
    }

    public List<QuestionnaireScaleResult> findQuestionnaireScalesForSession(long sessionId)
            throws SQLException {
        String sql = """
                SELECT tm.title AS method_title, scales.scale_code, scales.scale_title,
                       scales.raw_score, scales.average_score, scales.normalized_score, scales.baseline_delta,
                       scales.validity_status, scales.interpretation
                FROM test_results tr
                JOIN test_methods tm ON tm.method_id = tr.method_id
                CROSS JOIN LATERAL fn_questionnaire_scales(tr.result_id) scales
                WHERE tr.session_id = ?
                ORDER BY tm.title, scales.scale_code
                """;
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, sessionId);
            try (ResultSet resultSet = statement.executeQuery()) {
                List<QuestionnaireScaleResult> scales = new ArrayList<>();
                while (resultSet.next()) {
                    scales.add(readQuestionnaireScale(resultSet));
                }
                return scales;
            }
        }
    }

    public void refreshAnalyticsViews() throws SQLException {
        try (Connection connection = Database.openConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("REFRESH MATERIALIZED VIEW CONCURRENTLY mv_user_dynamics_summary");
            statement.execute("REFRESH MATERIALIZED VIEW CONCURRENTLY mv_method_norm_stats");
        }
    }

    public long saveRun(
            long sessionId,
            int methodId,
            Double rawScore,
            Map<Long, Integer> answers,
            List<TestTrial> trials,
            Map<String, Long> scaleScores,
            boolean completeSession,
            List<TremometryPathPoint> pathPoints) throws SQLException {
        String insertResult = """
                INSERT INTO test_results (session_id, method_id, raw_score)
                VALUES (?, ?, ?)
                RETURNING result_id
                """;
        try (Connection connection = Database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                setAuditUser(connection, sessionSpecialistId(connection, sessionId));
                ensureSessionInProgress(connection, sessionId);
                long resultId;
                try (PreparedStatement statement = connection.prepareStatement(insertResult)) {
                    statement.setLong(1, sessionId);
                    statement.setInt(2, methodId);
                    if (rawScore == null) {
                        statement.setNull(3, Types.NUMERIC);
                    } else {
                        statement.setDouble(3, rawScore);
                    }
                    try (ResultSet resultSet = statement.executeQuery()) {
                        resultSet.next();
                        resultId = resultSet.getLong(1);
                    }
                }

                try (PreparedStatement statement = connection.prepareStatement(
                        """
                        UPDATE test_results tr
                        SET normalized_score = fn_normalize_score(
                            tr.method_id,
                            tr.raw_score,
                            CASE WHEN r.birth_year IS NULL THEN NULL
                                 ELSE extract(year FROM s.started_at)::INTEGER - r.birth_year END,
                            CASE r.gender
                                WHEN 'female' THEN 'F'
                                WHEN 'male' THEN 'M'
                                WHEN 'other' THEN 'O'
                                WHEN 'unspecified' THEN 'U'
                                ELSE NULL
                            END)
                        FROM test_sessions s
                        JOIN respondents r ON r.respondent_id = s.respondent_id
                        WHERE tr.session_id = s.session_id AND tr.result_id = ?
                        """)) {
                    statement.setLong(1, resultId);
                    statement.executeUpdate();
                }
                saveAnswers(connection, resultId, answers);
                saveTrials(connection, resultId, trials);
                saveTremometryPath(connection, resultId, pathPoints);
                saveQuestionnaireScales(
                        connection, sessionId, methodId, resultId, scaleScores);
                updateQuestionnaireNormalizedScore(connection, resultId);
                try (PreparedStatement statement = connection.prepareStatement(
                        """
                        SELECT fn_calc_baseline_delta(s.respondent_id, s.session_id, tr.method_id)
                        FROM test_sessions s
                        JOIN test_results tr ON tr.session_id = s.session_id
                        WHERE tr.result_id = ?
                        """)) {
                    statement.setLong(1, resultId);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        resultSet.next();
                    }
                }
                if (completeSession) {
                    try (PreparedStatement statement = connection.prepareStatement(
                            "CALL sp_finalize_session(?)")) {
                        statement.setLong(1, sessionId);
                        statement.execute();
                    }
                    try (PreparedStatement statement = connection.prepareStatement(
                            """
                            UPDATE remote_test_assignments
                            SET assignment_status = 'completed', completed_at = CURRENT_TIMESTAMP
                            WHERE session_id = ? AND assignment_status = 'in_progress'
                            """)) {
                        statement.setLong(1, sessionId);
                        statement.executeUpdate();
                    }
                }
                connection.commit();
                return resultId;
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    private void saveQuestionnaireScales(
            Connection connection,
            long sessionId,
            int methodId,
            long resultId,
            Map<String, Long> scaleScores) throws SQLException {
        String insertScale = """
                INSERT INTO test_scale_results (result_id, scale_id, raw_score, normalized_score)
                SELECT ?, ms.scale_id, ?,
                       fn_normalize_scale_score(
                           ms.scale_id,
                           ?,
                           CASE WHEN r.birth_year IS NULL THEN NULL
                                ELSE extract(year FROM s.started_at)::INTEGER - r.birth_year END,
                           CASE r.gender
                               WHEN 'female' THEN 'F'
                               WHEN 'male' THEN 'M'
                               WHEN 'other' THEN 'O'
                               WHEN 'unspecified' THEN 'U'
                               ELSE NULL
                           END)
                FROM test_method_scales ms
                JOIN test_sessions s ON s.session_id = ?
                JOIN respondents r ON r.respondent_id = s.respondent_id
                WHERE ms.method_id = ? AND ms.scale_code = ?
                """;
        for (Map.Entry<String, Long> entry : scaleScores.entrySet()) {
            long scaleId = findScaleId(connection, methodId, entry.getKey());
            try (PreparedStatement statement = connection.prepareStatement(insertScale)) {
                statement.setLong(1, resultId);
                statement.setLong(2, entry.getValue());
                statement.setLong(3, entry.getValue());
                statement.setLong(4, sessionId);
                statement.setInt(5, methodId);
                statement.setString(6, entry.getKey());
                if (statement.executeUpdate() != 1) {
                    throw new SQLException("Не удалось сохранить результат шкалы " + entry.getKey());
                }
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    """
                    SELECT fn_calc_questionnaire_scale_baseline_delta(s.respondent_id, ?, ?)
                    FROM test_sessions s
                    WHERE s.session_id = ?
                    """)) {
                statement.setLong(1, sessionId);
                statement.setLong(2, scaleId);
                statement.setLong(3, sessionId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    resultSet.next();
                }
            }
        }
    }

    private void updateQuestionnaireNormalizedScore(Connection connection, long resultId)
            throws SQLException {
        String sql = """
                UPDATE test_results tr
                SET normalized_score = (
                    SELECT round(
                        sum(sr.normalized_score * ms.score_weight)
                            / NULLIF(sum(ms.score_weight), 0),
                        2)
                    FROM test_scale_results sr
                    JOIN test_method_scales ms ON ms.scale_id = sr.scale_id
                    WHERE sr.result_id = tr.result_id
                      AND sr.is_valid
                      AND sr.normalized_score IS NOT NULL
                )
                WHERE tr.result_id = ?
                  AND EXISTS (
                      SELECT 1 FROM test_scale_results sr
                      WHERE sr.result_id = tr.result_id
                  )
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, resultId);
            statement.executeUpdate();
        }
    }

    private static LocalDateTime toLocalDateTime(ResultSet resultSet, String column)
            throws SQLException {
        Timestamp timestamp = resultSet.getTimestamp(column);
        return timestamp == null
                ? null
                : timestamp.toInstant().atZone(ZoneId.systemDefault()).toLocalDateTime();
    }

    private long findScaleId(Connection connection, int methodId, String scaleCode)
            throws SQLException {
        if ("TOTAL".equals(scaleCode)) {
            try (PreparedStatement statement = connection.prepareStatement(
                    """
                    INSERT INTO test_method_scales (method_id, scale_code, scale_title)
                    VALUES (?, 'TOTAL', 'Общий балл')
                    ON CONFLICT (method_id, scale_code) DO NOTHING
                    """)) {
                statement.setInt(1, methodId);
                statement.executeUpdate();
            }
        }
        try (PreparedStatement statement = connection.prepareStatement(
                """
                SELECT scale_id FROM test_method_scales
                WHERE method_id = ? AND scale_code = ? AND is_active
                """)) {
            statement.setInt(1, methodId);
            statement.setString(2, scaleCode);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    throw new SQLException("Шкала " + scaleCode
                            + " не настроена или отключена для выбранной методики.");
                }
                return resultSet.getLong(1);
            }
        }
    }

    private QuestionnaireScaleResult readQuestionnaireScale(ResultSet resultSet)
            throws SQLException {
        return new QuestionnaireScaleResult(
                resultSet.getString("method_title"),
                resultSet.getString("scale_code"),
                resultSet.getString("scale_title"),
                resultSet.getBigDecimal("raw_score"),
                resultSet.getBigDecimal("average_score"),
                resultSet.getBigDecimal("normalized_score"),
                resultSet.getBigDecimal("baseline_delta"),
                resultSet.getString("validity_status"),
                resultSet.getString("interpretation"));
    }

    private void ensureSessionInProgress(Connection connection, long sessionId) throws SQLException {
        String sql = "SELECT session_status FROM test_sessions WHERE session_id = ? FOR UPDATE";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, sessionId);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next() || !"in_progress".equals(resultSet.getString(1))) {
                    throw new SQLException("Сессия не найдена или уже завершена.");
                }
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

    private long sessionSpecialistId(Connection connection, long sessionId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT specialist_id FROM test_sessions WHERE session_id = ?")) {
            statement.setLong(1, sessionId);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    throw new SQLException("Сессия не найдена.");
                }
                return resultSet.getLong(1);
            }
        }
    }

    private void setAuditUser(Connection connection, long userId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT set_config('app.user_id', ?, TRUE)")) {
            statement.setString(1, Long.toString(userId));
            statement.execute();
        }
    }

    private void saveAnswers(Connection connection, long resultId, Map<Long, Integer> answers)
            throws SQLException {
        String sql = """
                INSERT INTO test_answers (result_id, question_id, answer_value)
                VALUES (?, ?, ?)
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (Map.Entry<Long, Integer> answer : answers.entrySet()) {
                statement.setLong(1, resultId);
                statement.setLong(2, answer.getKey());
                statement.setInt(3, answer.getValue());
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    private void saveTrials(Connection connection, long resultId, List<TestTrial> trials)
            throws SQLException {
        String sql = """
                INSERT INTO test_trial_details
                    (result_id, step_number, measured_value, reaction_type, is_outlier)
                VALUES (?, ?, ?, ?, ?)
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (TestTrial trial : trials) {
                statement.setLong(1, resultId);
                statement.setInt(2, trial.stepNumber());
                statement.setDouble(3, trial.measuredValue());
                if (trial.reactionType() == null) {
                    statement.setNull(4, Types.VARCHAR);
                } else {
                    statement.setString(4, trial.reactionType());
                }
                statement.setBoolean(5, trial.outlier());
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    private void saveTremometryPath(
            Connection connection, long resultId, List<TremometryPathPoint> points)
            throws SQLException {
        if (points.isEmpty()) {
            return;
        }
        String sql = """
                INSERT INTO test_tremometry_path
                    (result_id, point_number, x_ratio, y_ratio, elapsed_ms, outside_track)
                VALUES (?, ?, ?, ?, ?, ?)
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int index = 0; index < points.size(); index++) {
                TremometryPathPoint point = points.get(index);
                statement.setLong(1, resultId);
                statement.setInt(2, index + 1);
                statement.setDouble(3, point.xRatio());
                statement.setDouble(4, point.yRatio());
                statement.setLong(5, point.elapsedMillis());
                statement.setBoolean(6, point.outsideTrack());
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }
}
