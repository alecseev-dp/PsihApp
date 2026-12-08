package ru.psychtest.model;

import java.time.LocalDateTime;

public record RemoteSessionPending(
        long sessionId,
        String respondentCode,
        String ageGroup,
        String gender,
        LocalDateTime startedAt,
        LocalDateTime finishedAt,
        String specialistName,
        String contextFactors,
        boolean primaryValidity) {
}
