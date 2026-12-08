package ru.psychtest.tests;

import java.util.List;

import ru.psychtest.model.TestMethod;
import ru.psychtest.service.ReactionScorer;

public final class LightSignalTest extends AbstractTest<List<ReactionScorer.Measurement>> {
    private ReactionScorer.Score lastScore;

    public LightSignalTest(TestMethod method) {
        super(method);
    }

    public ReactionScorer.Score score(List<ReactionScorer.Measurement> measurements) {
        calculateRawScore(measurements);
        return lastScore;
    }

    @Override
    protected Double calculate(List<ReactionScorer.Measurement> measurements) {
        lastScore = ReactionScorer.score(measurements);
        return lastScore.averageMilliseconds();
    }
}
