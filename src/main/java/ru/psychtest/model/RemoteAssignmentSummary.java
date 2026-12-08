package ru.psychtest.model;

public record RemoteAssignmentSummary(
        long assignmentId,
        String respondentName,
        String specialistName,
        String status,
        int methodCount,
        String createdAt) {
}
