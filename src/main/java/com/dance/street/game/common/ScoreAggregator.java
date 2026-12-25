package com.dance.street.game.common;

import com.dance.street.game.common.enums.AggregateRuleEnum;
import com.dance.street.game.domain.TRoundScore;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 纯无状态分数汇总与多维聚合数学工具(SUM / AVG / TRIMMED_MEAN / WEIGHTED)。
 */
public final class ScoreAggregator {

    public static final int SCALE = 4;

    private ScoreAggregator() {
    }

    public static BigDecimal aggregate(List<BigDecimal> values, AggregateRuleEnum rule, BigDecimal trimRatio) {
        if (values == null || values.isEmpty()) {
            return BigDecimal.ZERO;
        }
        AggregateRuleEnum r = rule != null ? rule : AggregateRuleEnum.SUM;
        return switch (r) {
            case SUM -> sum(values);
            case AVG -> avg(values);
            case TRIMMED_MEAN -> trimmedMean(values, trimRatio);
            case WEIGHTED -> avg(values);
        };
    }

    public static BigDecimal weightedSum(List<BigDecimal> values, List<BigDecimal> weights) {
        if (values == null || values.isEmpty()) {
            return BigDecimal.ZERO;
        }
        BigDecimal total = BigDecimal.ZERO;
        for (int i = 0; i < values.size(); i++) {
            BigDecimal w = (weights != null && i < weights.size() && weights.get(i) != null)
                ? weights.get(i) : BigDecimal.ZERO;
            BigDecimal v = values.get(i) != null ? values.get(i) : BigDecimal.ZERO;
            total = total.add(v.multiply(w));
        }
        return total.divide(BigDecimal.valueOf(100), SCALE, RoundingMode.HALF_UP);
    }

    public static BigDecimal sum(List<BigDecimal> values) {
        return values.stream()
            .filter(Objects::nonNull)
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .setScale(SCALE, RoundingMode.HALF_UP);
    }

    public static BigDecimal avg(List<BigDecimal> values) {
        List<BigDecimal> nonNull = values.stream().filter(Objects::nonNull).toList();
        if (nonNull.isEmpty()) {
            return BigDecimal.ZERO;
        }
        return sum(nonNull).divide(BigDecimal.valueOf(nonNull.size()), SCALE, RoundingMode.HALF_UP);
    }

    public static BigDecimal trimmedMean(List<BigDecimal> values, BigDecimal trimRatio) {
        List<BigDecimal> nonNull = values.stream().filter(Objects::nonNull).sorted().toList();
        if (nonNull.isEmpty()) {
            return BigDecimal.ZERO;
        }
        int n = nonNull.size();
        if (n <= 2) {
            return avg(nonNull);
        }
        double ratio = trimRatio != null ? trimRatio.doubleValue() : 0.0;
        int drop = (int) Math.ceil(n * ratio);
        drop = Math.min(drop, (n - 1) / 2);
        return avg(nonNull.subList(drop, n - drop));
    }

    /** 单维度总分制(VOTING)汇总并排名。 */
    public static List<MatchScoreResult> computeVotingScores(List<Long> competitorIds,
                                                             List<TRoundScore> rawScores,
                                                             ScoringConfig cfg) {
        AggregateRuleEnum rule = AggregateRuleEnum.fromCode(cfg != null ? cfg.getAggregateRule() : null);
        BigDecimal trimRatio = cfg != null ? cfg.getTrimRatio() : null;

        Map<Long, List<BigDecimal>> byComp = new HashMap<>();
        if (rawScores != null) {
            for (TRoundScore rs : rawScores) {
                if (rs.getCompetitorId() != null && rs.getScore() != null) {
                    byComp.computeIfAbsent(rs.getCompetitorId(), k -> new ArrayList<>()).add(rs.getScore());
                }
            }
        }
        Map<Long, BigDecimal> scores = new HashMap<>();
        for (Long cid : competitorIds) {
            scores.put(cid, aggregate(byComp.getOrDefault(cid, List.of()), rule, trimRatio));
        }
        Map<Long, Integer> ranks = RankCalculator.rank(scores);
        List<MatchScoreResult> list = new ArrayList<>(competitorIds.size());
        for (Long cid : competitorIds) {
            MatchScoreResult r = new MatchScoreResult();
            r.setCompetitorId(cid);
            r.setScoreValue(scores.get(cid));
            r.setRankInMatch(ranks.get(cid));
            list.add(r);
        }
        return list;
    }

    /** 多维度多裁判两步聚合(RANKING):先按维度合并裁判分,再按维度规则(含加权)合成总分并排名。 */
    public static List<MatchScoreResult> computeMultiDimScores(List<Long> competitorIds,
                                                               List<TRoundScore> rawScores,
                                                               ScoringConfig cfg) {
        AggregateRuleEnum refRule = AggregateRuleEnum.fromCode(cfg != null ? cfg.getRefereeAggregateRule() : null);
        AggregateRuleEnum dimRule = AggregateRuleEnum.fromCode(cfg != null ? cfg.getAggregateRule() : null);
        BigDecimal trimRatio = cfg != null ? cfg.getTrimRatio() : null;
        List<DimensionConfig> dims = cfg != null ? cfg.getDimensions() : null;

        Map<Long, Map<String, List<BigDecimal>>> byCompDim = new HashMap<>();
        if (rawScores != null) {
            for (TRoundScore rs : rawScores) {
                if (rs.getCompetitorId() == null || rs.getScore() == null) {
                    continue;
                }
                String dim = rs.getDimension() != null ? rs.getDimension() : StageConstants.DIMENSION_MAIN;
                byCompDim
                    .computeIfAbsent(rs.getCompetitorId(), k -> new HashMap<>())
                    .computeIfAbsent(dim, k -> new ArrayList<>())
                    .add(rs.getScore());
            }
        }
        Map<Long, BigDecimal> scores = new HashMap<>();
        for (Long cid : competitorIds) {
            Map<String, List<BigDecimal>> byDim = byCompDim.getOrDefault(cid, Map.of());
            Map<String, BigDecimal> dimScores = new LinkedHashMap<>();
            for (Map.Entry<String, List<BigDecimal>> e : byDim.entrySet()) {
                dimScores.put(e.getKey(), aggregate(e.getValue(), refRule, trimRatio));
            }
            BigDecimal total;
            if (dimRule == AggregateRuleEnum.WEIGHTED && dims != null && !dims.isEmpty()) {
                List<BigDecimal> values = new ArrayList<>(dims.size());
                List<BigDecimal> weights = new ArrayList<>(dims.size());
                for (DimensionConfig d : dims) {
                    values.add(dimScores.getOrDefault(d.getKey(), BigDecimal.ZERO));
                    weights.add(d.getWeight());
                }
                total = weightedSum(values, weights);
            } else {
                total = aggregate(new ArrayList<>(dimScores.values()), dimRule, trimRatio);
            }
            scores.put(cid, total);
        }
        Map<Long, Integer> ranks = RankCalculator.rank(scores);
        List<MatchScoreResult> list = new ArrayList<>(competitorIds.size());
        for (Long cid : competitorIds) {
            MatchScoreResult r = new MatchScoreResult();
            r.setCompetitorId(cid);
            r.setScoreValue(scores.get(cid));
            r.setRankInMatch(ranks.get(cid));
            list.add(r);
        }
        return list;
    }
}
