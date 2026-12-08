package ru.psychtest.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class TremometryScorerTest {
    @Test
    void calculatesCoordinationPercentFromContactTime() {
        assertEquals(75.0,
                TremometryScorer.coordinationPercent(4_000_000_000L, 1_000_000_000L));
        assertEquals(100.0,
                TremometryScorer.coordinationPercent(4_000_000_000L, 0));
    }

    @Test
    void rejectsImpossibleDurations() {
        assertThrows(IllegalArgumentException.class,
                () -> TremometryScorer.coordinationPercent(0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> TremometryScorer.coordinationPercent(1, 2));
    }
}
