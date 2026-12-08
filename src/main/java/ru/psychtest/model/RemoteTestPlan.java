package ru.psychtest.model;

import java.util.List;

public record RemoteTestPlan(long assignmentId, long sessionId, List<TestMethod> methods) {
    public RemoteTestPlan {
        methods = List.copyOf(methods);
    }
}
