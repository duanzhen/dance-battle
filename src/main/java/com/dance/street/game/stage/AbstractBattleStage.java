package com.dance.street.game.stage;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.common.MatchScoreResult;
import com.dance.street.game.common.OutcomeScore;
import com.dance.street.game.common.RankCalculator;
import com.dance.street.game.common.RuleConfigHolder;
import com.dance.street.game.common.RuleConfigParser;
import com.dance.street.game.common.ScoreAggregator;
import com.dance.street.game.common.ScoringConfig;
import com.dance.street.game.common.SnowflakeJson;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.common.enums.MatchModeEnum;
import com.dance.street.game.common.enums.MatchOutcomeEnum;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchRound;
import com.dance.street.game.domain.TRoundScore;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.bo.ScoreEntryBo;
import com.dance.street.game.domain.bo.SubmitResultBo;
import com.dance.street.game.domain.vo.MatchResultVo;
import com.dance.street.game.domain.vo.StageCompleteVo;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.redis.utils.RedisUtils;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongConsumer;

/**
 * 1v1 / 对战制赛段通用抽象基类(淘汰赛 / 擂台赛 / 自由对抗继承)。
 *
 * <p>内聚 1v1 胜负平完整性校验与计分映射、多裁判胜负投票汇聚、对战累计打分(VOTING/RANKING)、
 * MANUAL 待公布结果暂存与确认公布、以及全部对战场次收口结算。</p>
 */
public abstract class AbstractBattleStage extends AbstractStage {

    protected static final ObjectMapper RESULT_MAPPER = SnowflakeJson.mapper();

    private static final BigDecimal DEFAULT_WIN = BigDecimal.ONE;
    private static final BigDecimal DEFAULT_DRAW = new BigDecimal("0.5");
    private static final BigDecimal DEFAULT_LOSS = BigDecimal.ZERO;

    protected boolean supportsPublishControl() {
        return true;
    }

    @Override
    public StageCompleteVo settle(TStage stage) {
        List<String> unjudged = unjudgedScoredNames(stage.getId());
        if (!unjudged.isEmpty()) {
            return StageCompleteVo.pending(
                "赛段仍有 " + unjudged.size() + " 名选手未打分或未打满本场裁判数"
                    + "(未标记退赛): " + String.join("、", unjudged) + ",请先完成打分或标记退赛后再结算");
        }
        settleScoredBattleMatches(stage);
        long unfinished = matchMapper.selectCount(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stage.getId())
            .ne(TMatch::getStatus, StageConstants.MATCH_SETTLED));
        if (unfinished > 0) {
            return StageCompleteVo.pending(
                "赛段仍有 " + unfinished + " 场未结算,完成全部判罚后才能结束赛段");
        }
        return StageCompleteVo.settled();
    }

    @Override
    public MatchResultVo submitMatchResult(TMatch match, TStage stage,
                                           SubmitResultBo bo, LongConsumer completeStageCallback) {
        MatchModeEnum matchMode = MatchModeEnum.fromCode(match.getMatchMode());
        List<Long> competitorIds = competitorIdsOf(match.getId());
        if (matchMode == MatchModeEnum.VOTING || matchMode == MatchModeEnum.RANKING) {
            return toResultVo(match.getId(), StageConstants.MATCH_GAMING,
                accumulateBattleScores(match, stage, bo, competitorIds));
        }

        RuleConfigHolder rc = RuleConfigParser.parse(stage.getRuleConfig());
        ScoringConfig sc = rc != null ? rc.getScoring() : null;
        String publishMode = rc == null ? "AUTO" : rc.resolvePublishMode();

        writeRawScores(match, bo, competitorIds);
        if (supportsPublishControl() && MatchModeEnum.STANDARD.equals(matchMode)
            && bo.getRefereeId() != null && "DIRECTOR".equalsIgnoreCase(publishMode)) {
            throw new ServiceException("本场由导播台判定,裁判无需判罚");
        }

        Map<Long, String> effectiveOutcomes = bo.getOutcomes();
        if (isRefereeVoteSubmission(stage, matchMode, bo, competitorIds)) {
            RefereeVote vote = collectRefereeVotes(match, stage, bo, competitorIds);
            if (vote.pending()) {
                return toResultVo(match.getId(), StageConstants.MATCH_GAMING, List.of());
            }
            effectiveOutcomes = vote.outcomes();
        }

        List<MatchScoreResult> results = computeWinLossDraw(competitorIds, effectiveOutcomes, sc);
        return finalizeStandardBattleResult(match, stage, bo, results, competitorIds,
            effectiveOutcomes, publishMode, completeStageCallback);
    }

    @Override
    public MatchResultVo publishMatchResult(TMatch match, TStage stage) {
        List<Long> competitorIds = competitorIdsOf(match.getId());
        Map<Long, String> outcomes = parseResultJson(match.getResultJson());
        List<MatchScoreResult> results = outcomesToResults(competitorIds, outcomes);
        matchMapper.update(null, Wrappers.<TMatch>lambdaUpdate()
            .eq(TMatch::getId, match.getId())
            .set(TMatch::getResultJson, null));
        SubmitResultBo bo = new SubmitResultBo();
        bo.setMatchId(match.getId());
        return settleBattleMatch(match, stage, bo, results, competitorIds, null);
    }

    /** 1v1 胜负平判定校验、单胜者自动补负与得分/排名计算。 */
    public static List<MatchScoreResult> computeWinLossDraw(List<Long> competitorIds,
                                                            Map<Long, String> directOutcomes,
                                                            ScoringConfig cfg) {
        OutcomeScore rules = cfg != null ? cfg.getOutcomeRules() : null;
        BigDecimal win = rules != null && rules.getWinScore() != null ? rules.getWinScore() : DEFAULT_WIN;
        BigDecimal draw = rules != null && rules.getDrawScore() != null ? rules.getDrawScore() : DEFAULT_DRAW;
        BigDecimal loss = rules != null && rules.getLossScore() != null ? rules.getLossScore() : DEFAULT_LOSS;

        Map<Long, String> outcomes = directOutcomes != null ? directOutcomes : Map.of();
        if (competitorIds != null && competitorIds.size() == 2) {
            validateOneVOneOutcomes(competitorIds, outcomes);
        }
        long winCount = outcomes.values().stream().filter(MatchOutcomeEnum.WIN.getCode()::equals).count();
        Map<Long, String> effective = new HashMap<>(outcomes);
        if (winCount == 1 && competitorIds != null) {
            for (Long cid : competitorIds) {
                effective.putIfAbsent(cid, MatchOutcomeEnum.LOSS.getCode());
            }
        }
        Map<Long, BigDecimal> scores = new HashMap<>();
        List<Long> ids = competitorIds == null ? List.of() : competitorIds;
        for (Long cid : ids) {
            String o = effective.get(cid);
            BigDecimal sv = MatchOutcomeEnum.WIN.getCode().equals(o) ? win
                : MatchOutcomeEnum.DRAW.getCode().equals(o) ? draw
                : MatchOutcomeEnum.LOSS.getCode().equals(o) ? loss : DEFAULT_LOSS;
            scores.put(cid, sv);
        }
        Map<Long, Integer> ranks = RankCalculator.rank(scores);
        List<MatchScoreResult> list = new ArrayList<>(ids.size());
        for (Long cid : ids) {
            MatchScoreResult r = new MatchScoreResult();
            r.setCompetitorId(cid);
            r.setScoreValue(scores.get(cid));
            r.setRankInMatch(ranks.get(cid));
            r.setOutcomeStatus(effective.get(cid));
            list.add(r);
        }
        return list;
    }

    private static void validateOneVOneOutcomes(List<Long> competitorIds, Map<Long, String> outcomes) {
        String ol = outcomes.get(competitorIds.get(0));
        String or = outcomes.get(competitorIds.get(1));
        boolean winL = MatchOutcomeEnum.WIN.getCode().equals(ol);
        boolean winR = MatchOutcomeEnum.WIN.getCode().equals(or);
        boolean lossL = MatchOutcomeEnum.LOSS.getCode().equals(ol);
        boolean lossR = MatchOutcomeEnum.LOSS.getCode().equals(or);
        boolean drawL = MatchOutcomeEnum.DRAW.getCode().equals(ol);
        boolean drawR = MatchOutcomeEnum.DRAW.getCode().equals(or);
        if (ol != null && or != null) {
            if (!((winL && lossR) || (lossL && winR) || (drawL && drawR))) {
                throw new ServiceException("判罚组合无效:1v1 仅支持一方胜一方负,或双方平");
            }
            return;
        }
        if (!winL && !winR) {
            throw new ServiceException("判罚不完整:请为双方提交结果;若判平必须双方均为 DRAW");
        }
    }

    protected MatchResultVo finalizeStandardBattleResult(TMatch match, TStage stage, SubmitResultBo bo,
                                                         List<MatchScoreResult> results, List<Long> competitorIds,
                                                         Map<Long, String> effectiveOutcomes, String publishMode,
                                                         LongConsumer completeStageCallback) {
        if (supportsPublishControl() && MatchModeEnum.STANDARD.getCode().equals(match.getMatchMode())
            && bo.getRefereeId() != null && "MANUAL".equalsIgnoreCase(publishMode)) {
            return holdForManualPublish(match, effectiveOutcomes);
        }
        return settleBattleMatch(match, stage, bo, results, competitorIds, completeStageCallback);
    }

    protected boolean afterBattleMatchSettled(TMatch match, List<MatchScoreResult> results) {
        return false;
    }

    protected void onScoredBattleMatchSettled(TMatch match, List<MatchScoreResult> results) {
    }

    protected MatchResultVo holdForManualPublish(TMatch match, Map<Long, String> effectiveOutcomes) {
        TMatch pending = new TMatch();
        pending.setId(match.getId());
        pending.setResultJson(toResultJson(effectiveOutcomes));
        matchMapper.updateById(pending);
        refereeSseNotifier.notifyMatch(match.getStageId(), match.getId(), "scores");
        tournamentEventNotifier.notify(match.getTournamentId(), match.getStageId(), match.getId(), "scores");
        return toResultVo(match.getId(), StageConstants.MATCH_GAMING, List.of());
    }

    protected MatchResultVo settleBattleMatch(TMatch match, TStage stage, SubmitResultBo bo,
                                              List<MatchScoreResult> results, List<Long> competitorIds,
                                              LongConsumer completeStageCallback) {
        batchWriteParticipantScores(match.getId(), results, true);
        boolean stageResultChanged = afterBattleMatchSettled(match, results);
        if (stageResultChanged) {
            rosterService.syncPreAdvance(stage.getId(), competitorIds);
        }
        setMatchStatus(match.getId(), StageConstants.MATCH_SETTLED);
        matchMapper.update(null, Wrappers.<TMatch>lambdaUpdate()
            .eq(TMatch::getId, match.getId())
            .set(TMatch::getResultJson, null));
        RedisUtils.deleteObject("arena:revote:" + match.getId());

        if (Boolean.TRUE.equals(bo.getFinalizeStageIfComplete()) && completeStageCallback != null) {
            long unfinished = matchMapper.selectCount(Wrappers.<TMatch>lambdaQuery()
                .eq(TMatch::getStageId, stage.getId()).ne(TMatch::getStatus, StageConstants.MATCH_SETTLED));
            if (unfinished == 0) {
                completeStageCallback.accept(stage.getId());
            }
        }
        refereeSseNotifier.notifyMatch(match.getStageId(), match.getId(), "match");
        tournamentEventNotifier.notify(match.getTournamentId(), match.getStageId(), match.getId(), "match");
        return toResultVo(match.getId(), StageConstants.MATCH_SETTLED, results);
    }

    private List<MatchScoreResult> accumulateBattleScores(TMatch match, TStage stage,
                                                          SubmitResultBo bo, List<Long> competitorIds) {
        TMatchRound round = currentRound(match);
        Long refId = bo.getRefereeId() != null ? bo.getRefereeId() : 0L;
        roundScoreMapper.delete(Wrappers.<TRoundScore>lambdaUpdate()
            .eq(TRoundScore::getRoundId, round.getId())
            .eq(TRoundScore::getRefereeId, refId));
        if (bo.getScores() != null && !bo.getScores().isEmpty()) {
            for (ScoreEntryBo se : bo.getScores()) {
                if (se.getCompetitorId() == null || !competitorIds.contains(se.getCompetitorId())) {
                    throw new ServiceException("选手[{}]不属于本场,无法提交打分", se.getCompetitorId());
                }
                roundScoreMapper.insert(buildScoreEntry(match, round.getId(), se.getCompetitorId(), refId, se));
            }
        }
        List<MatchScoreResult> results = computeAllScored(match, stage, competitorIds);
        batchWriteParticipantScores(match.getId(), results, false);
        refereeSseNotifier.notifyMatch(match.getStageId(), match.getId(), "scores");
        tournamentEventNotifier.notify(match.getTournamentId(), match.getStageId(), match.getId(), "scores");
        return results;
    }

    protected void settleScoredBattleMatches(TStage stage) {
        List<TMatch> pending = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stage.getId())
            .eq(TMatch::getStatus, StageConstants.MATCH_GAMING)
            .orderByAsc(TMatch::getId));
        for (TMatch match : pending) {
            MatchModeEnum matchMode = MatchModeEnum.fromCode(match.getMatchMode());
            if (matchMode != MatchModeEnum.VOTING && matchMode != MatchModeEnum.RANKING) {
                continue;
            }
            List<MatchScoreResult> results = computeAllScored(match, stage, competitorIdsOf(match.getId()));
            onScoredBattleMatchSettled(match, results);
            batchWriteParticipantScores(match.getId(), results, false);
            markMatchSettled(match);
        }
    }

    private List<MatchScoreResult> computeAllScored(TMatch match, TStage stage, List<Long> competitorIds) {
        TMatchRound round = currentRound(match);
        List<TRoundScore> all = roundScoreMapper.selectList(
            Wrappers.<TRoundScore>lambdaQuery().eq(TRoundScore::getRoundId, round.getId()));
        RuleConfigHolder rc = RuleConfigParser.parse(stage.getRuleConfig());
        ScoringConfig sc = rc != null ? rc.getScoring() : null;
        return MatchModeEnum.fromCode(match.getMatchMode()) == MatchModeEnum.RANKING
            ? ScoreAggregator.computeMultiDimScores(competitorIds, all, sc)
            : ScoreAggregator.computeVotingScores(competitorIds, all, sc);
    }

    private void writeRawScores(TMatch match, SubmitResultBo bo, List<Long> competitorIds) {
        if (bo.getScores() == null || bo.getScores().isEmpty()) {
            return;
        }
        TMatchRound round = currentRound(match);
        Long refId = bo.getRefereeId() != null ? bo.getRefereeId() : 0L;
        roundScoreMapper.delete(Wrappers.<TRoundScore>lambdaUpdate()
            .eq(TRoundScore::getRoundId, round.getId())
            .eq(TRoundScore::getRefereeId, refId));
        for (ScoreEntryBo se : bo.getScores()) {
            if (se.getCompetitorId() == null || !competitorIds.contains(se.getCompetitorId())) {
                throw new ServiceException("选手[{}]不属于本场,无法提交打分", se.getCompetitorId());
            }
            roundScoreMapper.insert(buildScoreEntry(match, round.getId(), se.getCompetitorId(), refId, se));
        }
    }

    private boolean isRefereeVoteSubmission(TStage stage, MatchModeEnum matchMode,
                                            SubmitResultBo bo, List<Long> competitorIds) {
        return MatchModeEnum.STANDARD.equals(matchMode)
            && bo.getRefereeId() != null
            && !competitorIds.isEmpty()
            && !refereeStageService.getRefereeIdsByStageId(stage.getId()).isEmpty();
    }

    private RefereeVote collectRefereeVotes(TMatch match, TStage stage,
                                            SubmitResultBo bo, List<Long> competitorIds) {
        int assigned = refereeStageService.getRefereeIdsByStageId(stage.getId()).size();
        TMatchRound voteRound = currentRound(match);
        roundScoreMapper.delete(Wrappers.<TRoundScore>lambdaQuery()
            .eq(TRoundScore::getRoundId, voteRound.getId())
            .eq(TRoundScore::getRefereeId, bo.getRefereeId())
            .eq(TRoundScore::getAction, StageConstants.SCORE_ACTION_VOTE));
        for (Long cid : competitorIds) {
            BigDecimal v = voteScoreOf(bo.getOutcomes() == null ? null : bo.getOutcomes().get(cid));
            if (v == null) continue;
            TRoundScore vote = new TRoundScore();
            vote.setTournamentId(match.getTournamentId());
            vote.setRoundId(voteRound.getId());
            vote.setTenantId(match.getTenantId());
            vote.setCompetitorId(cid);
            vote.setRefereeId(bo.getRefereeId());
            vote.setScore(v);
            vote.setDimension(StageConstants.DIMENSION_MAIN);
            vote.setAction(StageConstants.SCORE_ACTION_VOTE);
            roundScoreMapper.insert(vote);
        }
        long voted = roundScoreMapper.selectList(Wrappers.<TRoundScore>lambdaQuery()
                .eq(TRoundScore::getRoundId, voteRound.getId())
                .eq(TRoundScore::getAction, StageConstants.SCORE_ACTION_VOTE)
                .select(TRoundScore::getRefereeId))
            .stream().map(TRoundScore::getRefereeId).filter(Objects::nonNull).distinct().count();
        if (voted < assigned) {
            refereeSseNotifier.notifyMatch(match.getStageId(), match.getId(), "scores");
            tournamentEventNotifier.notify(match.getTournamentId(), match.getStageId(), match.getId(), "scores");
            return new RefereeVote(true, null);
        }
        Map<Long, String> aggregated = aggregateRefereeVotes(voteRound, competitorIds, assigned);
        if (aggregated == null) {
            aggregated = new HashMap<>();
            for (Long cid : competitorIds) {
                aggregated.put(cid, MatchOutcomeEnum.DRAW.getCode());
            }
        }
        return new RefereeVote(false, aggregated);
    }

    private Map<Long, String> aggregateRefereeVotes(TMatchRound round, List<Long> competitorIds, int assigned) {
        List<TRoundScore> votes = roundScoreMapper.selectList(Wrappers.<TRoundScore>lambdaQuery()
            .eq(TRoundScore::getRoundId, round.getId())
            .eq(TRoundScore::getAction, StageConstants.SCORE_ACTION_VOTE));
        Long left = competitorIds.size() > 0 ? competitorIds.get(0) : null;
        Long right = competitorIds.size() > 1 ? competitorIds.get(1) : null;
        int leftWins = 0, rightWins = 0, drawRows = 0;
        for (TRoundScore v : votes) {
            if (v.getScore() == null) continue;
            if (v.getScore().compareTo(BigDecimal.ONE) == 0) {
                if (Objects.equals(v.getCompetitorId(), left)) leftWins++;
                else if (Objects.equals(v.getCompetitorId(), right)) rightWins++;
            } else if (v.getScore().compareTo(new BigDecimal("0.5")) == 0) {
                drawRows++;
            }
        }
        int drawReferees = competitorIds.isEmpty() ? 0 : drawRows / competitorIds.size();
        Map<Long, String> out = new HashMap<>();
        if (drawReferees >= assigned) {
            for (Long cid : competitorIds) out.put(cid, MatchOutcomeEnum.DRAW.getCode());
            return out;
        }
        if (leftWins > rightWins) {
            out.put(left, MatchOutcomeEnum.WIN.getCode());
            out.put(right, MatchOutcomeEnum.LOSS.getCode());
            return out;
        }
        if (rightWins > leftWins) {
            out.put(left, MatchOutcomeEnum.LOSS.getCode());
            out.put(right, MatchOutcomeEnum.WIN.getCode());
            return out;
        }
        return null;
    }

    protected static BigDecimal voteScoreOf(String outcome) {
        if (MatchOutcomeEnum.WIN.getCode().equals(outcome)) return BigDecimal.ONE;
        if (MatchOutcomeEnum.DRAW.getCode().equals(outcome)) return new BigDecimal("0.5");
        if (MatchOutcomeEnum.LOSS.getCode().equals(outcome)) return BigDecimal.ZERO;
        return null;
    }

    protected static String toResultJson(Map<Long, String> outcomes) {
        try {
            return RESULT_MAPPER.writeValueAsString(outcomes);
        } catch (Exception e) {
            throw new ServiceException("待公布结果序列化失败: {}", e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    protected static Map<Long, String> parseResultJson(String json) {
        try {
            Map<String, Object> raw = RESULT_MAPPER.readValue(json, Map.class);
            Map<Long, String> out = new HashMap<>();
            for (Map.Entry<String, Object> e : raw.entrySet()) {
                out.put(Long.valueOf(e.getKey()), String.valueOf(e.getValue()));
            }
            return out;
        } catch (Exception e) {
            throw new ServiceException("待公布结果解析失败: {}", e.getMessage());
        }
    }

    protected static List<MatchScoreResult> outcomesToResults(List<Long> competitorIds, Map<Long, String> outcomes) {
        return computeWinLossDraw(competitorIds, outcomes, null);
    }

    protected static boolean isDrawResult(List<Long> competitorIds, List<MatchScoreResult> results) {
        if (competitorIds == null || competitorIds.isEmpty()) {
            return false;
        }
        return competitorIds.stream().allMatch(cid -> results.stream()
            .filter(r -> Objects.equals(r.getCompetitorId(), cid))
            .findFirst()
            .map(r -> MatchOutcomeEnum.DRAW.getCode().equals(r.getOutcomeStatus()))
            .orElse(false));
    }

    private record RefereeVote(boolean pending, Map<Long, String> outcomes) {
    }
}
