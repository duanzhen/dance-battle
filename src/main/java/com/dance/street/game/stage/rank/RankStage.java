package com.dance.street.game.stage.rank;

import com.dance.street.game.stage.AbstractStage;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TMatchRound;
import com.dance.street.game.domain.TRoundScore;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.bo.ScoreEntryBo;
import com.dance.street.game.domain.bo.SubmitResultBo;
import com.dance.street.game.domain.vo.MatchResultVo;
import com.dance.street.game.domain.vo.RankDetailVo;
import com.dance.street.game.domain.vo.RankResultVo;
import com.dance.street.game.domain.vo.StageCompleteVo;
import com.dance.street.game.domain.vo.TStageRosterVo;
import com.dance.street.game.common.DimensionConfig;
import com.dance.street.game.common.RuleConfigHolder;
import com.dance.street.game.common.RuleConfigParser;
import com.dance.street.game.common.ScorePublishState;
import com.dance.street.game.common.ScoringConfig;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.common.enums.AggregateRuleEnum;
import com.dance.street.game.common.enums.MatchModeEnum;
import com.dance.street.game.common.enums.OutcomeStatusEnum;
import com.dance.street.game.common.enums.StageModeEnum;
import com.dance.street.game.common.MatchScoreResult;
import com.dance.street.game.common.RankCalculator;
import com.dance.street.game.common.ScoreAggregator;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongConsumer;
import java.util.stream.Collectors;

/**
 * 排名赛黑盒实现:
 * 维度权重校验、单场全员建库、多维度打分累计、MANUAL/BATCH 公布、总分结算、晋级线同分人工调整与成绩查询导出。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RankStage extends AbstractStage {

    public static final Comparator<TCompetitor> NUMBER_COMPARATOR =
        Comparator.comparingInt(c -> parseCompetitorNumber(c.getNumber()));

    private final RankResultQuery resultQuery;

    @Override
    public StageModeEnum mode() {
        return StageModeEnum.RANK;
    }

    @Override
    protected Comparator<TCompetitor> seedComparator() {
        return NUMBER_COMPARATOR;
    }

    @Override
    public void generateMatches(TStage stage, String ruleConfigOverride, Runnable autoInit) {
        boolean hasOldMatches = prepareMatchRegeneration(stage, ruleConfigOverride);
        if (!Long.valueOf(1L).equals(stage.getIsInitialized())) {
            autoInit.run();
        }
        TStage current = requireStage(stage.getId());
        if (hasOldMatches) {
            clearStageMatches(current.getId());
        }
        List<TCompetitor> comps = new ArrayList<>(activeCompetitorsOf(current.getId()));
        comps.sort(NUMBER_COMPARATOR);
        TMatch m = createMatchWithFirstRound(current, "排名赛", "CENTER",
            0L, 1L, MatchModeEnum.RANKING.getCode(), StageConstants.MATCH_PENDING);
        for (int i = 0; i < comps.size(); i++) {
            insertParticipantSlot(m, i + 1L, comps.get(i).getId(), StageConstants.SLOT_PLAYER);
        }
    }

    @Override
    public void checkBeforeStart(TStage stage) {
        assertWeightsValid(stage);
    }

    private void assertWeightsValid(TStage stage) {
        RuleConfigHolder rc = RuleConfigParser.parse(stage.getRuleConfig());
        if (rc == null || rc.getScoring() == null
            || !AggregateRuleEnum.WEIGHTED.getCode().equalsIgnoreCase(rc.getScoring().getAggregateRule())) {
            return;
        }
        List<DimensionConfig> dims = rc.getScoring().getDimensions();
        if (dims == null || dims.isEmpty()) {
            return;
        }
        BigDecimal total = BigDecimal.ZERO;
        for (DimensionConfig d : dims) {
            if (d == null || d.getWeight() == null) {
                throw new ServiceException("排名赛评分维度权重不能为空,请按百分比配置且合计 100%");
            }
            if (d.getWeight().signum() < 0) {
                throw new ServiceException("排名赛评分维度权重不能为负数");
            }
            total = total.add(d.getWeight());
        }
        if (total.compareTo(BigDecimal.valueOf(100)) != 0) {
            throw new ServiceException("排名赛各维度权重合计需为 100%(当前 {}%),请调整后再开始赛段",
                total.stripTrailingZeros().toPlainString());
        }
    }

    // ==================== 1. 多维度打分与结果公布 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MatchResultVo submitMatchResult(TMatch match, TStage stage,
                                           SubmitResultBo bo, LongConsumer completeStageCallback) {
        RuleConfigHolder rc = RuleConfigParser.parse(stage.getRuleConfig());
        ScoringConfig sc = rc != null ? rc.getScoring() : null;
        List<Long> competitorIds = competitorIdsOf(match.getId());

        writeRankScores(match, sc, bo, competitorIds);
        accumulateRankScores(match, stage, competitorIds);
        List<MatchScoreResult> accumulated = loadRankResults(match, competitorIds);
        maybeHoldRankManualPublish(match, stage);
        refereeSseNotifier.notifyMatch(match.getStageId(), match.getId(), "scores");
        tournamentEventNotifier.notify(match.getTournamentId(), match.getStageId(), match.getId(), "scores");

        if (completeStageCallback != null && isBatchReadyToComplete(stage)) {
            completeStageCallback.accept(stage.getId());
        }
        return toResultVo(match.getId(), StageConstants.MATCH_GAMING, accumulated);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MatchResultVo publishMatchResult(TMatch match, TStage stage) {
        if (!ScorePublishState.isPending(match.getResultJson())) {
            throw new ServiceException("该场暂无待公布结果,请等待裁判打分完成");
        }
        TMatch upd = new TMatch();
        upd.setId(match.getId());
        upd.setResultJson(ScorePublishState.PUBLISHED_JSON);
        matchMapper.updateById(upd);
        log.info("排名赛场次[{}]打分已由导播台公布,赛段保持进行中", match.getId());
        refereeSseNotifier.notifyMatch(stage.getId(), match.getId(), "scores");
        tournamentEventNotifier.notify(stage.getTournamentId(), stage.getId(), match.getId(), "scores");
        return toResultVo(match.getId(), StageConstants.MATCH_GAMING,
            loadRankResults(match, competitorIdsOf(match.getId())));
    }

    private void writeRankScores(TMatch match, ScoringConfig sc, SubmitResultBo bo, List<Long> competitorIds) {
        if (bo.getScores() == null || bo.getScores().isEmpty()) {
            return;
        }
        Long refId = bo.getRefereeId() != null ? bo.getRefereeId() : 0L;
        Set<Long> competitorIdSet = new HashSet<>(competitorIds);
        TMatchRound currentRound = currentRound(match);

        Map<String, List<ScoreEntryBo>> byRoundCompetitor = new LinkedHashMap<>();
        for (ScoreEntryBo se : bo.getScores()) {
            if (se.getCompetitorId() == null || se.getScore() == null) {
                continue;
            }
            BigDecimal maxScore = rankMaxScore(sc, se.getDimension());
            if (se.getScore().compareTo(BigDecimal.ZERO) < 0
                || se.getScore().compareTo(maxScore) > 0) {
                throw new ServiceException("维度打分须在 0-{} 之间", maxScore);
            }
            if (!competitorIdSet.contains(se.getCompetitorId())) {
                throw new ServiceException("选手[{}]不属于本场,无法提交打分", se.getCompetitorId());
            }
            byRoundCompetitor
                .computeIfAbsent(currentRound.getId() + ":" + se.getCompetitorId(), k -> new ArrayList<>())
                .add(se);
        }
        if (byRoundCompetitor.isEmpty()) {
            return;
        }

        Map<Long, Long> touchedRoundByCompetitor = new LinkedHashMap<>();
        for (String key : byRoundCompetitor.keySet()) {
            String[] parts = key.split(":");
            touchedRoundByCompetitor.put(Long.valueOf(parts[1]), Long.valueOf(parts[0]));
        }
        List<Long> matchRoundIds = matchRoundMapper.selectList(Wrappers.<TMatchRound>lambdaQuery()
                .eq(TMatchRound::getMatchId, match.getId()).select(TMatchRound::getId))
            .stream().map(TMatchRound::getId).filter(Objects::nonNull).toList();
        List<Long> deleteRoundIds = matchRoundIds.isEmpty()
            ? new ArrayList<>(touchedRoundByCompetitor.values()) : matchRoundIds;
        roundScoreMapper.delete(Wrappers.<TRoundScore>lambdaQuery()
            .in(TRoundScore::getRoundId, deleteRoundIds)
            .eq(TRoundScore::getRefereeId, refId)
            .in(TRoundScore::getCompetitorId, touchedRoundByCompetitor.keySet()));

        List<TRoundScore> newScores = new ArrayList<>();
        for (Map.Entry<String, List<ScoreEntryBo>> e : byRoundCompetitor.entrySet()) {
            String[] key = e.getKey().split(":");
            Long roundId = Long.valueOf(key[0]);
            Long competitorId = Long.valueOf(key[1]);
            for (ScoreEntryBo se : e.getValue()) {
                newScores.add(buildScoreEntry(match, roundId, competitorId, refId, se));
            }
        }
        if (!newScores.isEmpty()) {
            roundScoreMapper.insertBatch(newScores);
        }
    }

    private void accumulateRankScores(TMatch match, TStage stage, List<Long> competitorIds) {
        List<Long> roundIds = matchRoundMapper.selectList(
                Wrappers.<TMatchRound>lambdaQuery().eq(TMatchRound::getMatchId, match.getId()).select(TMatchRound::getId))
            .stream().map(TMatchRound::getId).toList();
        if (roundIds.isEmpty()) {
            return;
        }
        List<TRoundScore> allScores = roundScoreMapper.selectList(
            Wrappers.<TRoundScore>lambdaQuery().in(TRoundScore::getRoundId, roundIds));
        RuleConfigHolder rc = RuleConfigParser.parse(stage.getRuleConfig());
        List<MatchScoreResult> results = ScoreAggregator.computeMultiDimScores(competitorIds, allScores, rc != null ? rc.getScoring() : null);

        Map<Long, TMatchParticipant> current = participantMapper.selectList(
                Wrappers.<TMatchParticipant>lambdaQuery()
                    .eq(TMatchParticipant::getMatchId, match.getId())
                    .isNotNull(TMatchParticipant::getCompetitorId))
            .stream()
            .collect(Collectors.toMap(TMatchParticipant::getCompetitorId, p -> p, (a, b) -> a));

        Map<String, List<Long>> changedGroups = new LinkedHashMap<>();
        Map<String, BigDecimal> groupScore = new HashMap<>();
        Map<String, Long> groupRank = new HashMap<>();
        for (MatchScoreResult r : results) {
            if (r.getCompetitorId() == null) {
                continue;
            }
            TMatchParticipant before = current.get(r.getCompetitorId());
            long newRank = r.getRankInMatch() == null ? 0L : r.getRankInMatch().longValue();
            long oldRank = before == null || before.getRankInMatch() == null ? 0L : before.getRankInMatch();
            BigDecimal newScore = r.getScoreValue() == null ? BigDecimal.ZERO : r.getScoreValue();
            BigDecimal oldScore = before == null || before.getScoreValue() == null
                ? BigDecimal.ZERO : before.getScoreValue();
            if (newRank == oldRank && newScore.compareTo(oldScore) == 0) {
                continue;
            }
            String key = newRank + "|" + newScore.stripTrailingZeros().toPlainString();
            changedGroups.computeIfAbsent(key, k -> new ArrayList<>()).add(r.getCompetitorId());
            groupScore.putIfAbsent(key, r.getScoreValue());
            groupRank.putIfAbsent(key, r.getRankInMatch() == null ? null : r.getRankInMatch().longValue());
        }
        for (Map.Entry<String, List<Long>> entry : changedGroups.entrySet()) {
            participantMapper.update(null, Wrappers.<TMatchParticipant>lambdaUpdate()
                .set(TMatchParticipant::getScoreValue, groupScore.get(entry.getKey()))
                .set(TMatchParticipant::getRankInMatch, groupRank.get(entry.getKey()))
                .eq(TMatchParticipant::getMatchId, match.getId())
                .in(TMatchParticipant::getCompetitorId, entry.getValue()));
        }
    }

    private static BigDecimal rankMaxScore(ScoringConfig sc, String dimension) {
        if (sc != null && sc.getDimensions() != null) {
            for (var d : sc.getDimensions()) {
                if (d.getKey() != null && d.getKey().equals(dimension) && d.getMaxScore() != null) {
                    return d.getMaxScore();
                }
            }
        }
        return BigDecimal.TEN;
    }

    private void maybeHoldRankManualPublish(TMatch match, TStage stage) {
        RuleConfigHolder rc = RuleConfigParser.parse(stage.getRuleConfig());
        if (rc == null || !"MANUAL".equalsIgnoreCase(rc.getPublishMode())) {
            return;
        }
        TMatch current = matchMapper.selectById(match.getId());
        if (current == null || !StageConstants.MATCH_GAMING.equals(current.getStatus())
            || ScorePublishState.isPublished(current.getResultJson())) {
            return;
        }
        boolean complete = unjudgedNames(List.of(current)).isEmpty();
        if (complete) {
            if (!ScorePublishState.isPending(current.getResultJson())) {
                TMatch upd = new TMatch();
                upd.setId(current.getId());
                upd.setResultJson(ScorePublishState.PENDING_JSON);
                matchMapper.updateById(upd);
                current.setResultJson(ScorePublishState.PENDING_JSON);
                log.info("排名赛场次[{}]全部应到裁判已打完,结果待导播台公布", current.getId());
            }
        } else if (ScorePublishState.isPending(current.getResultJson())) {
            matchMapper.update(null, Wrappers.<TMatch>lambdaUpdate()
                .eq(TMatch::getId, current.getId())
                .set(TMatch::getResultJson, null));
            current.setResultJson(null);
            log.info("排名赛场次[{}]打分不再齐全,已撤销待公布", current.getId());
        }
        match.setResultJson(current.getResultJson());
    }

    public boolean isBatchReadyToComplete(TStage stage) {
        RuleConfigHolder rc = RuleConfigParser.parse(stage.getRuleConfig());
        if (rc == null || !"BATCH".equalsIgnoreCase(rc.getPublishMode())
            || StageConstants.STAGE_SETTLED.equals(stage.getStatus())) {
            return false;
        }
        long unsettled = matchMapper.selectCount(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stage.getId())
            .ne(TMatch::getStatus, StageConstants.MATCH_SETTLED));
        return unsettled > 0 && unjudgedScoredNames(stage.getId()).isEmpty();
    }

    private List<MatchScoreResult> loadRankResults(TMatch match, List<Long> competitorIds) {
        List<TMatchParticipant> parts = participantMapper.selectList(
            Wrappers.<TMatchParticipant>lambdaQuery().eq(TMatchParticipant::getMatchId, match.getId()));
        Map<Long, BigDecimal> scores = new HashMap<>();
        for (TMatchParticipant p : parts) {
            if (p.getCompetitorId() != null) {
                scores.put(p.getCompetitorId(), p.getScoreValue() != null ? p.getScoreValue() : BigDecimal.ZERO);
            }
        }
        Map<Long, Integer> ranks = RankCalculator.rank(scores);
        List<MatchScoreResult> results = new ArrayList<>();
        for (Long cid : competitorIds) {
            MatchScoreResult r = new MatchScoreResult();
            r.setCompetitorId(cid);
            r.setScoreValue(scores.getOrDefault(cid, BigDecimal.ZERO));
            r.setRankInMatch(ranks.get(cid));
            results.add(r);
        }
        return results;
    }

    // ==================== 2. 赛段结算与晋级线同分调整 ====================

    @Override
    public StageCompleteVo settle(TStage stage) {
        List<String> unjudged = unjudgedScoredNames(stage.getId());
        if (!unjudged.isEmpty()) {
            return StageCompleteVo.pending("本段仍有 " + unjudged.size() + " 名选手未打分或未打满本场裁判数"
                + "(未标记退赛): " + String.join("、", unjudged) + ",请先完成打分或标记退赛后再结算");
        }
        settleRankStage(stage);
        long unfinished = matchMapper.selectCount(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stage.getId())
            .ne(TMatch::getStatus, StageConstants.MATCH_SETTLED));
        if (unfinished > 0) {
            return StageCompleteVo.pending("赛段仍有 " + unfinished + " 场未结算,等待全部结算后才能结束");
        }
        return StageCompleteVo.settled();
    }

    @Transactional(rollbackFor = Exception.class)
    public int adjustAdvancement(Long stageId, List<Long> competitorIds) {
        TStage stage = requireModeStage(stageId, "仅排名赛赛段支持手动调整同分晋级");
        if (!StageConstants.STAGE_SETTLED.equals(stage.getStatus())) {
            throw new ServiceException("仅已结算(SETTLED)的排名赛赛段可调整同分晋级");
        }
        List<Long> nextStageIds = rosterService.listBySource(stageId).stream()
            .map(TStageRosterVo::getTargetStageId)
            .filter(Objects::nonNull).distinct().toList();
        if (!nextStageIds.isEmpty()) {
            Set<Long> received = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
                    .in(TCompetitor::getStageId, nextStageIds)
                    .isNotNull(TCompetitor::getSourceCompetitorId)
                    .select(TCompetitor::getStageId))
                .stream().map(TCompetitor::getStageId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
            if (!received.isEmpty()) {
                Long offending = nextStageIds.stream().filter(received::contains).findFirst().orElse(null);
                TStage downstream = offending == null ? null : stageMapper.selectById(offending);
                throw new ServiceException("下游赛段[{}]已接收晋级者,无法再调整同分晋级",
                    downstream == null ? offending : downstream.getName());
            }
        }
        List<TCompetitor> pending = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
            .eq(TCompetitor::getStageId, stageId)
            .eq(TCompetitor::getOutcomeStatus, OutcomeStatusEnum.PENDING.getCode()));
        if (pending.isEmpty()) {
            throw new ServiceException("当前无待定(同分)参赛者需要调整");
        }
        if (competitorIds == null || competitorIds.isEmpty()) {
            throw new ServiceException("请指定要晋级的参赛者(全部待定者都传入即全部晋级)");
        }
        Set<Long> pendingIds = pending.stream().map(TCompetitor::getId).collect(Collectors.toSet());
        for (Long cid : competitorIds) {
            if (cid == null || !pendingIds.contains(cid)) {
                throw new ServiceException("参赛者[{}]不在本赛段待定名单中", cid);
            }
        }

        long nextRank = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stageId)
                .eq(TCompetitor::getOutcomeStatus, OutcomeStatusEnum.ADVANCE.getCode())
                .select(TCompetitor::getFinalRank))
            .stream().mapToLong(c -> c.getFinalRank() == null ? 0L : c.getFinalRank())
            .max().orElse(0L) + 1L;

        Set<Long> advanceSet = new HashSet<>(competitorIds);
        for (Long cid : competitorIds) {
            markManualAdvanceResult(cid, OutcomeStatusEnum.ADVANCE.getCode(), nextRank++, stageId);
        }
        for (TCompetitor c : pending) {
            if (!advanceSet.contains(c.getId())) {
                markManualAdvanceResult(c.getId(), OutcomeStatusEnum.ELIMINATED.getCode(), nextRank++, stageId);
            }
        }
        log.info("排名赛赛段[{}]手动调整同分晋级:{}人晋级,{}人淘汰",
            stageId, competitorIds.size(), pending.size() - competitorIds.size());
        rosterService.rebuildEntriesOfDownstream(stageId);
        refereeSseNotifier.notifyStage(stageId, "stage");
        tournamentEventNotifier.notify(stage.getTournamentId(), stageId, null, "stage");
        return competitorIds.size();
    }

    // ==================== 3. 排名赛成绩查询与导出(直连黑盒接口) ====================

    public RankDetailVo getRankDetail(Long stageId) {
        return resultQuery.getRankDetail(stageId);
    }

    public RankResultVo queryRankResult(Long stageId) {
        return resultQuery.queryRankResult(stageId);
    }

    public void exportRankResult(Long stageId, HttpServletResponse response) {
        resultQuery.exportRankResult(stageId, response);
    }

    // ==================== 内部结算实现 ====================

    private void markManualAdvanceResult(Long competitorId, String outcome, Long finalRank, Long stageId) {
        writeCompetitorResult(competitorId, outcome, finalRank);
        List<Long> matchIds = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
                .eq(TMatch::getStageId, stageId).select(TMatch::getId))
            .stream().map(TMatch::getId).toList();
        if (!matchIds.isEmpty()) {
            TMatchParticipant pUpd = new TMatchParticipant();
            pUpd.setOutcomeStatus(outcome);
            participantMapper.update(pUpd, Wrappers.<TMatchParticipant>lambdaUpdate()
                .in(TMatchParticipant::getMatchId, matchIds)
                .eq(TMatchParticipant::getCompetitorId, competitorId));
        }
    }

    private void settleRankStage(TStage stage) {
        List<TMatch> matches = matchMapper.selectList(
            Wrappers.<TMatch>lambdaQuery().eq(TMatch::getStageId, stage.getId())
                .orderByAsc(TMatch::getDisplayRow)
                .orderByAsc(TMatch::getId));
        if (matches.isEmpty()) {
            return;
        }
        RuleConfigHolder rc = RuleConfigParser.parse(stage.getRuleConfig());
        int advanceQuota = readStageAdvanceCount(stage);
        int alreadyAdvanced = countRankAdvanced(matches);
        int[] remainingSeats = {Math.max(0, advanceQuota - alreadyAdvanced)};
        int[] rankCursor = {alreadyAdvanced};

        List<Long> allMatchIds = matches.stream().map(TMatch::getId).filter(Objects::nonNull).toList();
        Map<Long, List<TMatchParticipant>> partsByMatch = allMatchIds.isEmpty() ? Map.of()
            : participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
                    .in(TMatchParticipant::getMatchId, allMatchIds)
                    .isNotNull(TMatchParticipant::getCompetitorId))
                .stream()
                .filter(p -> p.getMatchId() != null)
                .collect(Collectors.groupingBy(TMatchParticipant::getMatchId));
        List<TMatchRound> allRounds = allMatchIds.isEmpty() ? List.of()
            : matchRoundMapper.selectList(Wrappers.<TMatchRound>lambdaQuery()
                .in(TMatchRound::getMatchId, allMatchIds)
                .select(TMatchRound::getId, TMatchRound::getMatchId));
        Map<Long, List<Long>> roundIdsByMatch = allRounds.stream()
            .filter(r -> r.getMatchId() != null && r.getId() != null)
            .collect(Collectors.groupingBy(TMatchRound::getMatchId,
                Collectors.mapping(TMatchRound::getId, Collectors.toList())));
        List<Long> allRoundIds = allRounds.stream().map(TMatchRound::getId).filter(Objects::nonNull).toList();
        Map<Long, List<TRoundScore>> scoresByRound = allRoundIds.isEmpty() ? Map.of()
            : roundScoreMapper.selectList(Wrappers.<TRoundScore>lambdaQuery()
                    .in(TRoundScore::getRoundId, allRoundIds))
                .stream()
                .filter(s -> s.getRoundId() != null)
                .collect(Collectors.groupingBy(TRoundScore::getRoundId));
        Map<Long, TCompetitor> allCompById = competitorMap(partsByMatch.values().stream()
            .flatMap(List::stream)
            .map(TMatchParticipant::getCompetitorId)
            .filter(Objects::nonNull).distinct().toList());

        for (TMatch match : matches) {
            if (StageConstants.MATCH_SETTLED.equals(match.getStatus())) {
                continue;
            }
            settleRankMatch(match, rc, remainingSeats, rankCursor,
                partsByMatch.getOrDefault(match.getId(), List.of()),
                roundIdsByMatch.getOrDefault(match.getId(), List.of()),
                scoresByRound, allCompById);
        }
    }

    private int countRankAdvanced(List<TMatch> matches) {
        List<Long> matchIds = matches.stream().map(TMatch::getId).filter(Objects::nonNull).toList();
        if (matchIds.isEmpty()) {
            return 0;
        }
        Set<Long> advancers = new HashSet<>();
        for (TMatchParticipant p : participantMapper.selectList(
            Wrappers.<TMatchParticipant>lambdaQuery()
                .in(TMatchParticipant::getMatchId, matchIds)
                .eq(TMatchParticipant::getOutcomeStatus, OutcomeStatusEnum.ADVANCE.getCode()))) {
            if (p.getCompetitorId() != null) {
                advancers.add(p.getCompetitorId());
            }
        }
        return advancers.size();
    }

    private void settleRankMatch(TMatch match, RuleConfigHolder rc, int[] remainingSeats, int[] rankCursor,
                                 List<TMatchParticipant> parts, List<Long> roundIds,
                                 Map<Long, List<TRoundScore>> scoresByRound,
                                 Map<Long, TCompetitor> compMap) {
        if (parts.isEmpty()) {
            markMatchSettled(match);
            return;
        }
        List<Long> competitorIds = parts.stream()
            .map(TMatchParticipant::getCompetitorId)
            .filter(Objects::nonNull)
            .filter(cid -> {
                TCompetitor c = compMap.get(cid);
                return c == null || !OutcomeStatusEnum.WITHDRAWN.getCode().equals(c.getOutcomeStatus());
            })
            .toList();
        if (competitorIds.isEmpty()) {
            markMatchSettled(match);
            return;
        }
        Map<Long, Long> scoreCountByCompetitor = roundIds.isEmpty() ? Map.of()
            : roundIds.stream()
                .flatMap(id -> scoresByRound.getOrDefault(id, List.of()).stream())
                .filter(rs -> rs.getCompetitorId() != null)
                .collect(Collectors.groupingBy(TRoundScore::getCompetitorId, Collectors.counting()));
        List<String> unjudged = competitorIds.stream()
            .map(compMap::get).filter(Objects::nonNull)
            .filter(c -> !scoreCountByCompetitor.containsKey(c.getId()))
            .map(TCompetitor::getName)
            .toList();
        if (!unjudged.isEmpty()) {
            throw new ServiceException("本段仍有 {} 名选手未打分(未标记退赛): {},请先完成打分或标记退赛后再结算",
                unjudged.size(), unjudged);
        }

        List<TRoundScore> allScores = roundIds.isEmpty() ? List.of()
            : roundIds.stream()
                .flatMap(id -> scoresByRound.getOrDefault(id, List.of()).stream())
                .toList();
        List<MatchScoreResult> results = ScoreAggregator.computeMultiDimScores(competitorIds, allScores, rc != null ? rc.getScoring() : null);
        batchWriteParticipantScores(match.getId(), results, false);

        int remaining = remainingSeats[0];
        int rankBase = rankCursor[0];
        Map<Long, BigDecimal> scores = new HashMap<>();
        for (MatchScoreResult r : results) {
            if (r.getCompetitorId() != null) {
                scores.put(r.getCompetitorId(), r.getScoreValue() != null ? r.getScoreValue() : BigDecimal.ZERO);
            }
        }
        List<Long> sortedCids = new ArrayList<>(scores.keySet());
        sortedCids.sort((a, b) -> scores.getOrDefault(b, BigDecimal.ZERO)
            .compareTo(scores.getOrDefault(a, BigDecimal.ZERO)));
        Map<Long, Integer> ranks = RankCalculator.rank(scores);

        if (remaining <= 0) {
            for (int i = 0; i < sortedCids.size(); i++) {
                markRankResult(sortedCids.get(i), OutcomeStatusEnum.ELIMINATED.getCode(),
                    (long) (rankBase + i + 1), ranks, match);
            }
            rankCursor[0] = rankBase + sortedCids.size();
            markMatchSettled(match);
            return;
        }

        if (remaining < sortedCids.size()) {
            BigDecimal cutoffScore = scores.get(sortedCids.get(remaining - 1));
            List<Long> tiedAtCutoff = new ArrayList<>();
            for (Long cid : sortedCids) {
                if (scores.get(cid).compareTo(cutoffScore) == 0) {
                    tiedAtCutoff.add(cid);
                }
            }
            int lastTiedPos = sortedCids.indexOf(tiedAtCutoff.get(tiedAtCutoff.size() - 1));
            if (tiedAtCutoff.size() > 1 && remaining <= lastTiedPos) {
                int firstTiedPos = sortedCids.indexOf(tiedAtCutoff.get(0));
                for (int i = 0; i < firstTiedPos; i++) {
                    markRankResult(sortedCids.get(i), OutcomeStatusEnum.ADVANCE.getCode(),
                        (long) (rankBase + i + 1), ranks, match);
                }
                for (int i = lastTiedPos + 1; i < sortedCids.size(); i++) {
                    markRankResult(sortedCids.get(i), OutcomeStatusEnum.ELIMINATED.getCode(),
                        (long) (rankBase + i + 1), ranks, match);
                }
                remainingSeats[0] = remaining - firstTiedPos;
                rankCursor[0] = rankBase + sortedCids.size();
                log.info("排名赛场次[{}]晋级线出现{}名同分并列,保持待定等待导播台调整", match.getId(), tiedAtCutoff.size());
                markMatchSettled(match);
                return;
            }
        }

        for (int i = 0; i < sortedCids.size(); i++) {
            Long cid = sortedCids.get(i);
            boolean advance = i < remaining;
            markRankResult(cid, advance ? OutcomeStatusEnum.ADVANCE.getCode() : OutcomeStatusEnum.ELIMINATED.getCode(),
                (long) (rankBase + i + 1), ranks, match);
        }
        remainingSeats[0] = remaining - Math.min(remaining, sortedCids.size());
        rankCursor[0] = rankBase + sortedCids.size();
        markMatchSettled(match);
    }

    private void markRankResult(Long cid, String outcome, Long finalRank,
                                Map<Long, Integer> ranks, TMatch match) {
        writeCompetitorResult(cid, outcome, finalRank);
        TMatchParticipant pUpd = new TMatchParticipant();
        pUpd.setRankInMatch(ranks.get(cid) != null ? ranks.get(cid).longValue() : null);
        pUpd.setOutcomeStatus(outcome);
        participantMapper.update(pUpd, Wrappers.<TMatchParticipant>lambdaUpdate()
            .eq(TMatchParticipant::getMatchId, match.getId())
            .eq(TMatchParticipant::getCompetitorId, cid));
    }
}
