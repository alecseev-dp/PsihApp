package ru.psychtest.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import ru.psychtest.model.TestMethod;
import ru.psychtest.model.TestQuestion;
import ru.psychtest.service.ReactionScorer;

class AbstractTestTest {
    @Test
    void enforcesLifecycleAndCalculatesQuestionnaireScores() {
        TestMethod method = method("SAN");
        QuestionnaireTest test = new QuestionnaireTest(method, List.of(
                new TestQuestion(1, 1, "SAN_W", "direct", 1, 7, false),
                new TestQuestion(2, 2, "SAN_W", "reverse", 1, 7, true)));

        assertThrows(IllegalStateException.class,
                () -> test.calculateRawScore(Map.of(1L, 3, 2L, 6)));

        test.startTest();
        assertEquals(Map.of("SAN_W", 5L), test.calculateScaleScores(Map.of(1L, 3, 2L, 6)));
        assertEquals(5.0, test.calculateRawScore(Map.of(1L, 3, 2L, 6)));
        assertEquals(5.0, test.rawScore());
        assertEquals("SAN", test.title());
    }

    @Test
    void concreteReactionTestsUseTheSharedReactionScorer() {
        List<ReactionScorer.Measurement> measurements = new ArrayList<>();
        for (int step = 1; step <= 8; step++) {
            measurements.add(new ReactionScorer.Measurement(step, step * 100L, true));
        }

        ColorGamutTest colorTest = new ColorGamutTest(method("COLOR_GAMMA"));
        colorTest.startTest();
        assertEquals(450.0, colorTest.score(measurements).averageMilliseconds());
        assertEquals(450.0, colorTest.rawScore());

        LightSignalTest lightTest = new LightSignalTest(method("LIGHT_SIGNAL"));
        lightTest.startTest();
        assertEquals(450.0, lightTest.score(measurements).averageMilliseconds());
        assertEquals(450.0, lightTest.rawScore());
    }

    @Test
    void tremometryTestCalculatesRawCoordinationScore() {
        DynamicTremometryTest test = new DynamicTremometryTest(method("DYNAMIC_TREMOMETRY"));
        test.startTest();

        assertEquals(75.0, test.calculateRawScore(4_000_000_000L, 1_000_000_000L));
        assertEquals(75.0, test.rawScore());
    }

    private TestMethod method(String code) {
        return new TestMethod(1, code, code, "test", "description");
    }
}
