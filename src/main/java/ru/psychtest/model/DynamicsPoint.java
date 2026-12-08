package ru.psychtest.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record DynamicsPoint(
        long sessionId,
        LocalDateTime measuredAt,
        String sessionMode,
        BigDecimal integralIndex,
        BigDecimal baselineDelta,
        long sessionRank,
        long denseRank) {
}
