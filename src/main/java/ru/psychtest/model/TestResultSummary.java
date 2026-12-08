package ru.psychtest.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record TestResultSummary(
        long sessionId,
        String respondentCode,
        String specialist,
        String status,
        LocalDateTime startedAt,
        BigDecimal overallIndex,
        String method,
        BigDecimal rawScore,
        BigDecimal normalizedScore,
        BigDecimal baselineDelta) {
}
