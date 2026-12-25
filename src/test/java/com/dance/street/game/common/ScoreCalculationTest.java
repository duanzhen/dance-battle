package com.dance.street.game.common;

import com.dance.street.game.domain.TRoundScore;
import com.dance.street.game.stage.AbstractBattleStage;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ScoreCalculationTest {

    @Test
    void winLossDraw_mapsOutcomeToScoreAndRank() {
        ScoringConfig cfg = new ScoringConfig();
        OutcomeScore rules = new OutcomeScore();
        rules.setWinScore(bd(3));
        rules.setDrawScore(bd(1));
        rules.setLossScore(bd(0));
        cfg.setOutcomeRules(rules);

        List<MatchScoreResult> results = AbstractBattleStage.computeWinLossDraw(
            List.of(1L, 2L), Map.of(1L, "WIN", 2L, "LOSS"), cfg);
        assertResult(find(results, 1L), bd(3), 1, "WIN");
        assertResult(find(results, 2L), bd(0), 2, "LOSS");
    }

    @Test
    void winLossDraw_singleWinnerFillsUnjudgedAsLoss() {
        List<MatchScoreResult> results = AbstractBattleStage.computeWinLossDraw(
            List.of(1L, 2L), Map.of(1L, "WIN"), new ScoringConfig());
        assertResult(find(results, 1L), bd(1), 1, "WIN");
        assertResult(find(results, 2L), bd(0), 2, "LOSS");
    }

    @Test
    void winLossDraw_emptyOrPartialSubmissionRejected() {
        ScoringConfig cfg = new ScoringConfig();
        assertThrows(ServiceException.class,
            () -> AbstractBattleStage.computeWinLossDraw(List.of(1L, 2L), Map.of(), cfg));
        assertThrows(ServiceException.class,
            () -> AbstractBattleStage.computeWinLossDraw(List.of(1L, 2L), Map.of(1L, "DRAW"), cfg));
        assertThrows(ServiceException.class,
            () -> AbstractBattleStage.computeWinLossDraw(List.of(1L, 2L), Map.of(1L, "LOSS"), cfg));
        assertThrows(ServiceException.class,
            () -> AbstractBattleStage.computeWinLossDraw(List.of(1L, 2L), Map.of(1L, "WIN", 2L, "DRAW"), cfg));
    }

    @Test
    void winLossDraw_bothDrawAllowed() {
        List<MatchScoreResult> results = AbstractBattleStage.computeWinLossDraw(
            List.of(1L, 2L), Map.of(1L, "DRAW", 2L, "DRAW"), new ScoringConfig());
        assertResult(find(results, 1L), bd("0.5"), 1, "DRAW");
        assertResult(find(results, 2L), bd("0.5"), 1, "DRAW");
    }

    @Test
    void totalScore_sumAndRank() {
        ScoringConfig cfg = new ScoringConfig();
        cfg.setAggregateRule("SUM");
        List<MatchScoreResult> results = ScoreAggregator.computeVotingScores(
            List.of(1L, 2L), List.of(rs(1L, bd(10)), rs(1L, bd(5)), rs(2L, bd(20))), cfg);
        assertResult(find(results, 2L), bd(20), 1, null);
        assertResult(find(results, 1L), bd(15), 2, null);
    }

    @Test
    void totalScore_tieProducesSameRank() {
        ScoringConfig cfg = new ScoringConfig();
        cfg.setAggregateRule("SUM");
        List<MatchScoreResult> results = ScoreAggregator.computeVotingScores(
            List.of(1L, 2L, 3L), List.of(rs(1L, bd(10)), rs(2L, bd(10)), rs(3L, bd(5))), cfg);
        assertEquals(1, find(results, 1L).getRankInMatch());
        assertEquals(1, find(results, 2L).getRankInMatch());
        assertEquals(3, find(results, 3L).getRankInMatch());
    }

    @Test
    void multiDim_refereeAvgThenWeightedDim() {
        ScoringConfig cfg = new ScoringConfig();
        cfg.setRefereeAggregateRule("AVG");
        cfg.setAggregateRule("WEIGHTED");

        DimensionConfig tech = new DimensionConfig();
        tech.setKey("TECH");
        tech.setWeight(bd("50"));
        DimensionConfig show = new DimensionConfig();
        show.setKey("SHOW");
        show.setWeight(bd("50"));
        cfg.setDimensions(List.of(tech, show));

        List<MatchScoreResult> results = ScoreAggregator.computeMultiDimScores(
            List.of(1L, 2L),
            List.of(
                rs(1L, 11L, "TECH", bd(80)), rs(1L, 12L, "TECH", bd(90)),
                rs(1L, 11L, "SHOW", bd(70)), rs(1L, 12L, "SHOW", bd(80)),
                rs(2L, 11L, "TECH", bd(60)), rs(2L, 12L, "TECH", bd(60)),
                rs(2L, 11L, "SHOW", bd(90)), rs(2L, 12L, "SHOW", bd(90))
            ),
            cfg
        );
        assertResult(find(results, 1L), bd(80), 1, null);
        assertResult(find(results, 2L), bd(75), 2, null);
    }

    @Test
    void multiDim_weightedDim_acceptsPercentWeights() {
        ScoringConfig cfg = new ScoringConfig();
        cfg.setRefereeAggregateRule("AVG");
        cfg.setAggregateRule("WEIGHTED");

        DimensionConfig tech = new DimensionConfig();
        tech.setKey("TECH");
        tech.setWeight(bd("40"));
        DimensionConfig show = new DimensionConfig();
        show.setKey("SHOW");
        show.setWeight(bd("60"));
        cfg.setDimensions(List.of(tech, show));

        List<MatchScoreResult> results = ScoreAggregator.computeMultiDimScores(
            List.of(1L),
            List.of(rs(1L, 11L, "TECH", bd(80)), rs(1L, 11L, "SHOW", bd(60))),
            cfg
        );
        assertResult(find(results, 1L), bd(68), 1, null);
    }

    private static TRoundScore rs(Long competitorId, BigDecimal score) {
        return rs(competitorId, null, null, score);
    }

    private static TRoundScore rs(Long competitorId, Long refereeId, String dimension, BigDecimal score) {
        TRoundScore s = new TRoundScore();
        s.setCompetitorId(competitorId);
        s.setRefereeId(refereeId);
        s.setDimension(dimension);
        s.setScore(score);
        return s;
    }

    private static MatchScoreResult find(List<MatchScoreResult> results, Long competitorId) {
        return results.stream().filter(r -> competitorId.equals(r.getCompetitorId())).findFirst().orElseThrow();
    }

    private static void assertResult(MatchScoreResult r, BigDecimal expectScore, Integer expectRank, String expectOutcome) {
        assertEquals(0, expectScore.compareTo(r.getScoreValue()));
        assertEquals(expectRank, r.getRankInMatch());
        if (expectOutcome == null) {
            assertNull(r.getOutcomeStatus());
        } else {
            assertEquals(expectOutcome, r.getOutcomeStatus());
        }
    }

    private static BigDecimal bd(double v) {
        return BigDecimal.valueOf(v);
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }
}
