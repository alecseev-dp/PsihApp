package ru.psychtest.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

class ReactionScorerTest {
    @Test
    void usesMedianWithReducedReliabilityForFiveToSevenCorrectMeasurements() {
        List<ReactionScorer.Measurement> measurements = new ArrayList<>();
        for (int step = 1; step <= 7; step++) {
            measurements.add(new ReactionScorer.Measurement(step, step * 100L, true));
        }
        ReactionScorer.Score belowThreshold = ReactionScorer.score(measurements);
        assertEquals(400.0, belowThreshold.averageMilliseconds());
        assertEquals(Set.of(), belowThreshold.outlierSteps());
        assertEquals(7, belowThreshold.correctCount());
        assertTrue(belowThreshold.reducedReliability());

        measurements.add(new ReactionScorer.Measurement(8, 800, true));
        ReactionScorer.Score sufficient = ReactionScorer.score(measurements);

        assertEquals(450.0, sufficient.averageMilliseconds());
        assertEquals(Set.of(1, 8), sufficient.outlierSteps());
        assertEquals(8, sufficient.correctCount());
        assertFalse(sufficient.reducedReliability());
    }

    @Test
    void usesTheMiddlePairForAnEvenNumberOfReducedReliabilityMeasurements() {
        ReactionScorer.Score score = ReactionScorer.score(List.of(
                new ReactionScorer.Measurement(1, 100, true),
                new ReactionScorer.Measurement(2, 200, true),
                new ReactionScorer.Measurement(3, 300, true),
                new ReactionScorer.Measurement(4, 400, true),
                new ReactionScorer.Measurement(5, 500, true),
                new ReactionScorer.Measurement(6, 600, true)));

        assertEquals(350.0, score.averageMilliseconds());
        assertEquals(6, score.correctCount());
        assertTrue(score.reducedReliability());
    }

    @Test
    void requiresAtLeastFiveCorrectResponsesForAnEstimate() {
        ReactionScorer.Score score = ReactionScorer.score(List.of(
                new ReactionScorer.Measurement(1, 100, true),
                new ReactionScorer.Measurement(2, 200, true),
                new ReactionScorer.Measurement(3, 300, true),
                new ReactionScorer.Measurement(4, 400, true)));

        assertNull(score.averageMilliseconds());
        assertEquals(4, score.correctCount());
        assertFalse(score.reducedReliability());
    }

    @Test
    void doesNotUseIncorrectResponsesToReachTheMinimum() {
        ReactionScorer.Score score = ReactionScorer.score(List.of(
                new ReactionScorer.Measurement(1, 100, true),
                new ReactionScorer.Measurement(2, 200, true),
                new ReactionScorer.Measurement(3, 300, true),
                new ReactionScorer.Measurement(4, 400, true),
                new ReactionScorer.Measurement(5, 500, true),
                new ReactionScorer.Measurement(6, 600, true),
                new ReactionScorer.Measurement(7, 700, true),
                new ReactionScorer.Measurement(8, 800, false)));

        assertEquals(400.0, score.averageMilliseconds());
        assertEquals(Set.of(), score.outlierSteps());
        assertEquals(7, score.correctCount());
        assertTrue(score.reducedReliability());
    }

    @Test
    void returnsNoAverageWhenThereAreNoCorrectResponses() {
        ReactionScorer.Score score = ReactionScorer.score(List.of(
                new ReactionScorer.Measurement(1, 300, false)));

        assertNull(score.averageMilliseconds());
        assertEquals(0, score.correctCount());
        assertFalse(score.reducedReliability());
    }
}
