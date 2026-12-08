package ru.psychtest.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import ru.psychtest.model.TestQuestion;

class EvaluationEngineTest {
    private final EvaluationEngine engine = new EvaluationEngine();

    @Test
    void reversesConfiguredItemsAndSumsResponses() {
        List<TestQuestion> questions = List.of(
                new TestQuestion(1, 1, null, "regular", 0, 4, false),
                new TestQuestion(2, 2, null, "reverse", 1, 5, true));

        assertEquals(5L, engine.calculateQuestionnaireRawScore(
                questions, Map.of(1L, 3, 2L, 4)));
    }

    @Test
    void rejectsMissingAnswersAndValuesOutsideScale() {
        TestQuestion question = new TestQuestion(1, 1, null, "question", 1, 5, false);

        assertThrows(IllegalArgumentException.class,
                () -> engine.calculateQuestionnaireRawScore(List.of(question), Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> engine.calculateQuestionnaireRawScore(List.of(question), Map.of(1L, 8)));
    }

    @Test
    void groupsQuestionnaireScoresByScaleAndReversesConfiguredItems() {
        List<TestQuestion> questions = List.of(
                new TestQuestion(1, 1, "STAI_S", "state direct", 1, 7, false),
                new TestQuestion(2, 2, "STAI_S", "state reverse", 1, 7, true),
                new TestQuestion(3, 3, "STAI_T", "trait direct", 1, 7, false));

        assertEquals(Map.of("STAI_S", 7L, "STAI_T", 1L),
                engine.calculateQuestionnaireScaleScores(
                        questions, Map.of(1L, 2, 2L, 3, 3L, 1)));
    }

    @Test
    void appliesSanAndStaiReverseScoringFromTheirConfiguredRanges() {
        List<TestQuestion> questions = List.of(
                new TestQuestion(1, 1, "SAN_W", "SAN reverse", 1, 7, true),
                new TestQuestion(2, 2, "STAI_S", "STAI reverse", 1, 4, true));

        assertEquals(Map.of("SAN_W", 6L, "STAI_S", 3L),
                engine.calculateQuestionnaireScaleScores(questions, Map.of(1L, 2, 2L, 2)));
    }

    @Test
    void mapsBothSanPoleOrientationsToHigherFavorableScores() {
        List<TestQuestion> questions = List.of(
                new TestQuestion(1, 1, "SAN_W", "favorable pole is left", 1, 7, true),
                new TestQuestion(2, 2, "SAN_A", "favorable pole is right", 1, 7, false));

        assertEquals(Map.of("SAN_W", 7L, "SAN_A", 7L),
                engine.calculateQuestionnaireScaleScores(questions, Map.of(1L, 1, 2L, 7)));
    }

    @Test
    void scoresBothStaiSubscalesWithinTwentyToEightyUsingReverseItems() {
        List<TestQuestion> questions = new ArrayList<>();
        Map<Long, Integer> minimumAnswers = new HashMap<>();
        Map<Long, Integer> maximumAnswers = new HashMap<>();

        for (String scale : List.of("STAI_S", "STAI_T")) {
            for (int item = 1; item <= 20; item++) {
                int questionNumber = "STAI_S".equals(scale) ? item : item + 20;
                Set<Integer> reverseItems = "STAI_S".equals(scale)
                        ? Set.of(1, 2, 5, 8, 10, 11, 15, 16, 19, 20)
                        : Set.of(21, 26, 27, 30, 33, 36, 39);
                boolean reverseScored = reverseItems.contains(questionNumber);
                long questionId = questions.size() + 1L;
                questions.add(new TestQuestion(
                        questionId, questionNumber, scale, "item", 1, 4, reverseScored));
                minimumAnswers.put(questionId, reverseScored ? 4 : 1);
                maximumAnswers.put(questionId, reverseScored ? 1 : 4);
            }
        }

        assertEquals(Map.of("STAI_S", 20L, "STAI_T", 20L),
                engine.calculateQuestionnaireScaleScores(questions, minimumAnswers));
        assertEquals(Map.of("STAI_S", 80L, "STAI_T", 80L),
                engine.calculateQuestionnaireScaleScores(questions, maximumAnswers));
    }
}
