package ru.psychtest.model;

import java.time.LocalDateTime;

public record ScorePoint(LocalDateTime measuredAt, String method, double normalizedScore) {
}
