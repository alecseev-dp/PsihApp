package ru.psychtest.model;

import java.math.BigDecimal;

public record QuestionnaireScaleResult(
        String methodTitle,
        String scaleCode,
        String scaleTitle,
        BigDecimal rawScore,
        BigDecimal averageScore,
        BigDecimal normalizedScore,
        BigDecimal baselineDelta,
        String validityStatus,
        String interpretation) {
}
