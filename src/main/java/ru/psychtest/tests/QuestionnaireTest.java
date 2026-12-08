package ru.psychtest.tests;

import java.util.List;
import java.util.Map;

import ru.psychtest.model.TestMethod;
import ru.psychtest.model.TestQuestion;
import ru.psychtest.service.EvaluationEngine;

public final class QuestionnaireTest extends AbstractTest<Map<Long, Integer>> {
    private final List<TestQuestion> questions;
    private final EvaluationEngine evaluationEngine = new EvaluationEngine();

    public QuestionnaireTest(TestMethod method, List<TestQuestion> questions) {
        super(method);
        this.questions = List.copyOf(questions);
    }

    public Map<String, Long> calculateScaleScores(Map<Long, Integer> answers) {
        ensureStarted();
        return evaluationEngine.calculateQuestionnaireScaleScores(questions, answers);
    }

    @Override
    protected Double calculate(Map<Long, Integer> answers) {
        return (double) calculateScaleScores(answers).values().stream()
                .mapToLong(Long::longValue)
                .sum();
    }
}
