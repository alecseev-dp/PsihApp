package ru.psychtest.model;

import java.math.BigDecimal;

public record SessionMethodDetail(
        String methodCode,
        String methodTitle,
        BigDecimal rawScore,
        BigDecimal normalizedScore,
        BigDecimal baselineDelta,
        String validityStatus,
        String interpretation) {
}
