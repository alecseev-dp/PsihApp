package ru.psychtest.db;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import ru.psychtest.model.QuestionnaireScaleResult;
import ru.psychtest.model.TestQuestion;
import ru.psychtest.model.TestTrial;
import ru.psychtest.model.TremometryPathPoint;

public interface TestRepository {
    List<TestQuestion> findQuestions(long sessionId, int methodId) throws SQLException;

    long saveRun(
            long sessionId,
            int methodId,
            Double rawScore,
            Map<Long, Integer> answers,
            List<TestTrial> trials,
            Map<String, Long> scaleScores,
            boolean completeSession,
            List<TremometryPathPoint> pathPoints) throws SQLException;

    List<QuestionnaireScaleResult> findQuestionnaireScales(long resultId) throws SQLException;

    void refreshAnalyticsViews() throws SQLException;

    void cancelSession(long sessionId) throws SQLException;
}
