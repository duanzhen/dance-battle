package com.dance.street.game.stage.knockout;

import com.dance.street.game.stage.AbstractBattleStage;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TMatchRound;
import com.dance.street.game.domain.TRoundScore;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.bo.SubmitResultBo;
import com.dance.street.game.domain.vo.MatchResultVo;
import com.dance.street.game.match.MatchFormat;
import com.dance.street.game.stage.PromotionTarget;
import com.dance.street.game.stage.RuleConfigHolder;
import com.dance.street.game.stage.RuleConfigParser;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.common.enums.MatchModeEnum;
import com.dance.street.game.common.enums.MatchOutcomeEnum;
import com.dance.street.game.common.enums.OutcomeStatusEnum;
import com.dance.street.game.common.enums.StageModeEnum;
import com.dance.street.game.common.MatchScoreResult;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.stream.Collectors;

/**
 * 淘汰赛黑盒实现:
 * 标准种子摆位({@link #seedLayout})、签表与季军赛生成、单场激活互斥、BO1/BO3/BO5 多局推进、
 * 下游晋级槽路由与轮空场次自动结算。
 */
@Slf4j
@Service
@org.springframework.context.annotation.Primary
public class KnockoutStage extends AbstractBattleStage {

    public static final String SEED = "SEED";
    public static final String SEQUENTIAL = "SEQUENTIAL";
    private static final int[] BASE_4 = {1, 4, 3, 2};

    public static String resolvePairingMode(String configured) {
        if (configured != null && !configured.isBlank()) {
            return SEED.equalsIgnoreCase(configured.trim()) ? SEED : SEQUENTIAL;
        }
        return SEQUENTIAL;
    }

    @Override
    public StageModeEnum mode() {
        return StageModeEnum.KNOCKOUT;
    }

    @Override
    public void initializeSeeds(List<TCompetitor> comps) {
        comps.sort(seedComparator());
        Set<Long> usedSeats = new java.util.HashSet<>();
        comps.forEach(c -> {
            if (c.getSeedRank() != null) usedSeats.add(c.getSeedRank());
        });
        long nextSeat = 1L;
        List<Map<String, Object>> seedItems = new ArrayList<>(comps.size());
        for (TCompetitor c : comps) {
            if (c.getSeedRank() != null) {
                continue;
            }
            while (usedSeats.contains(nextSeat)) nextSeat++;
            c.setSeedRank(nextSeat);
            usedSeats.add(nextSeat);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", c.getId());
            item.put("seedRank", c.getSeedRank());
            seedItems.add(item);
        }
        if (!seedItems.isEmpty()) {
            competitorMapper.batchUpdateSeedRank(seedItems);
        }
    }

    @Override
    public void onStageStarted(TStage stage) {
        transitionUnsettledMatches(stage.getId(), StageConstants.MATCH_PENDING);
    }

    public void beforeStartKnockoutMatch(TMatch match, TStage stage, MatchFormat resolvedFormat,
                                 Consumer<TMatch> revertOtherToPending) {
        List<TMatch> otherGaming = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, match.getStageId())
            .eq(TMatch::getStatus, StageConstants.MATCH_GAMING)
            .ne(TMatch::getId, match.getId()));
        List<Long> otherMatchIds = otherGaming.stream().map(TMatch::getId).filter(Objects::nonNull).toList();
        List<TMatchRound> otherRounds = otherMatchIds.isEmpty() ? List.of()
            : matchRoundMapper.selectList(Wrappers.<TMatchRound>lambdaQuery()
                .in(TMatchRound::getMatchId, otherMatchIds)
                .select(TMatchRound::getId, TMatchRound::getMatchId));
        Map<Long, List<Long>> otherRoundIdsByMatch = otherRounds.stream()
            .filter(r -> r.getMatchId() != null && r.getId() != null)
            .collect(Collectors.groupingBy(TMatchRound::getMatchId,
                Collectors.mapping(TMatchRound::getId, Collectors.toList())));
        List<Long> allOtherRoundIds = otherRounds.stream().map(TMatchRound::getId).filter(Objects::nonNull).toList();
        Set<Long> votedRoundIds = allOtherRoundIds.isEmpty() ? Set.of()
            : roundScoreMapper.selectList(Wrappers.<TRoundScore>lambdaQuery()
                    .in(TRoundScore::getRoundId, allOtherRoundIds)
                    .select(TRoundScore::getRoundId))
                .stream().map(TRoundScore::getRoundId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        for (TMatch other : otherGaming) {
            if (otherRoundIdsByMatch.getOrDefault(other.getId(), List.of()).stream()
                .anyMatch(votedRoundIds::contains)) {
                throw new ServiceException("场次[{}]已有裁判提交判罚,请先完成或重置该场次后再开始新场次", other.getId());
            }
            revertOtherToPending.accept(other);
        }
        if (MatchModeEnum.STANDARD.getCode().equals(match.getMatchMode())) {
            matchMapper.update(null, Wrappers.<TMatch>lambdaUpdate()
                .eq(TMatch::getId, match.getId())
                .set(TMatch::getFormat, resolvedFormat.name()));
            match.setFormat(resolvedFormat.name());
        }
    }

    public void prepareSeriesRounds(TMatch match, MatchFormat seriesFormat) {
        if (match == null || match.getId() == null || seriesFormat == null
            || !MatchModeEnum.STANDARD.getCode().equals(match.getMatchMode())) {
            return;
        }
        List<Long> existingIds = matchRoundMapper.selectList(Wrappers.<TMatchRound>lambdaQuery()
                .eq(TMatchRound::getMatchId, match.getId()).select(TMatchRound::getId))
            .stream().map(TMatchRound::getId).filter(Objects::nonNull).toList();
        if (!existingIds.isEmpty()) {
            roundScoreMapper.delete(Wrappers.<TRoundScore>lambdaQuery().in(TRoundScore::getRoundId, existingIds));
            matchRoundMapper.delete(Wrappers.<TMatchRound>lambdaQuery().in(TMatchRound::getId, existingIds));
        }
        for (long seq = 1; seq <= seriesFormat.maxGames(); seq++) {
            TMatchRound round = new TMatchRound();
            round.setTournamentId(match.getTournamentId());
            round.setMatchId(match.getId());
            round.setTenantId(match.getTenantId());
            round.setRoundSequence(seq);
            round.setStatus(seq == 1 ? StageConstants.MATCH_GAMING : StageConstants.MATCH_PENDING);
            matchRoundMapper.insert(round);
        }
    }

    // ==================== 1. 生成淘汰赛签表与季军赛 ====================

    @Override
    public void generateMatches(TStage stage, String ruleConfigOverride, Runnable autoInit) {
        boolean hasOldMatches = prepareMatchRegeneration(stage, ruleConfigOverride);
        if (!Long.valueOf(1L).equals(stage.getIsInitialized())) {
            throw new ServiceException("赛段尚未初始化,请先 initialize");
        }
        if (hasOldMatches) {
            clearStageMatches(stage.getId());
        }
        boolean sourcesReady = rosterService.isRosterReady(stage.getId());
        List<TCompetitor> comps = new ArrayList<>(activeCompetitorsOf(stage.getId()));
        comps.sort(seedComparator());

        long maxSeed = comps.stream().map(TCompetitor::getSeedRank).filter(Objects::nonNull)
            .mapToLong(Long::longValue).max().orElse(0L);
        long plannedSlots = stage.getTeamCountStart() != null ? stage.getTeamCountStart() : 0L;
        int slotCount = (int) Math.max(
            Math.max(comps.size(), Math.min(maxSeed, 4096L)),
            Math.min(plannedSlots, 4096L)
        );
        List<Long> seededIds = new ArrayList<>(Collections.nCopies(slotCount, null));
        int nextFree = 0;
        for (TCompetitor c : comps) {
            int idx = c.getSeedRank() != null && c.getSeedRank() > 0 && c.getSeedRank() <= slotCount
                ? (int) (c.getSeedRank() - 1) : -1;
            if (idx < 0) {
                while (nextFree < slotCount && seededIds.get(nextFree) != null) {
                    nextFree++;
                }
                idx = nextFree < slotCount ? nextFree : -1;
            }
            if (idx >= 0) {
                seededIds.set(idx, c.getId());
            }
        }

        RuleConfigHolder rc = RuleConfigParser.parse(stage.getRuleConfig());
        KnockoutConfig kc = rc != null ? rc.getKnockout() : null;
        if (kc != null) {
            kc.setPairingMode(resolvePairingMode(kc.getPairingMode()));
        }
        String configuredMode = (rc != null && rc.getScoring() != null) ? rc.getScoring().getMatchMode() : null;
        String matchMode = StringUtils.isNotBlank(configuredMode)
            ? configuredMode : MatchModeEnum.STANDARD.getCode();

        int actualCount = seededIds.size();
        int bracketSize = nextPowerOfTwo(Math.max(actualCount, 2));
        int r1Count = bracketSize / 2;
        boolean seedPairing = kc != null && "SEED".equalsIgnoreCase(kc.getPairingMode());
        int[] layout = seedPairing ? seedLayout(bracketSize) : null;

        List<TMatch> round1Matches = new ArrayList<>(r1Count);
        for (int i = 0; i < r1Count; i++) {
            TMatch m = createMatchWithFirstRound(stage, "第" + (i + 1) + "场",
                i < r1Count / 2 ? "LEFT" : "RIGHT", i, 1L, matchMode, StageConstants.MATCH_PENDING);
            round1Matches.add(m);

            int seedA = seedPairing ? layout[2 * i] : (2 * i + 1);
            int seedB = seedPairing ? layout[2 * i + 1] : (2 * i + 2);
            Long compA = seedA <= actualCount ? seededIds.get(seedA - 1) : null;
            Long compB = seedB <= actualCount ? seededIds.get(seedB - 1) : null;
            insertParticipantSlot(m, 0L, compA, slotKindOf(compA, sourcesReady));
            insertParticipantSlot(m, 1L, compB, slotKindOf(compB, sourcesReady));
        }

        Long thirdMatchId = null;
        if (mode() != StageModeEnum.CAPTURE && kc != null && Boolean.TRUE.equals(kc.getThirdPlaceMatch()) && r1Count == 2) {
            TMatch third = createMatchWithFirstRound(stage, "季军赛", "CENTER", 2L, 2L,
                matchMode, StageConstants.MATCH_PENDING);
            thirdMatchId = third.getId();
            insertParticipantSlot(third, 0L, null, StageConstants.SLOT_PENDING);
            insertParticipantSlot(third, 1L, null, StageConstants.SLOT_PENDING);
        }

        for (int i = 0; i < round1Matches.size(); i++) {
            PromotionTarget winTarget = new PromotionTarget();
            winTarget.setAction(StageConstants.ACTION_FINAL_ADVANCE);
            Map<String, PromotionTarget> rule = new LinkedHashMap<>();
            rule.put("1", winTarget);
            if (thirdMatchId != null) {
                PromotionTarget loseTarget = new PromotionTarget();
                loseTarget.setAction(StageConstants.ACTION_ADVANCE);
                loseTarget.setTargetMatchId(thirdMatchId);
                loseTarget.setTargetSlot(i);
                rule.put("2", loseTarget);
            }
            TMatch upd = new TMatch();
            upd.setId(round1Matches.get(i).getId());
            upd.setPromotionRule(RuleConfigParser.toJsonPromotionRule(rule));
            matchMapper.updateById(upd);
        }
        log.info("淘汰赛段[{}]生成对阵完成:bracketSize={}, 首轮={}场, 季军赛={}",
            stage.getId(), bracketSize, r1Count, thirdMatchId != null);
    }

    private static String slotKindOf(Long competitorId, boolean sourcesReady) {
        if (competitorId != null) {
            return StageConstants.SLOT_PLAYER;
        }
        return sourcesReady ? StageConstants.SLOT_BYE : StageConstants.SLOT_PENDING;
    }

    // ==================== 2. BO1/BO3/BO5 多局推进与下游晋级路由 ====================

    @Override
    protected MatchResultVo finalizeStandardBattleResult(TMatch match, TStage stage, SubmitResultBo bo,
                                                         List<MatchScoreResult> results, List<Long> competitorIds,
                                                         Map<Long, String> effectiveOutcomes, String publishMode,
                                                         LongConsumer completeStageCallback) {
        if (!MatchModeEnum.STANDARD.getCode().equals(match.getMatchMode())) {
            return super.finalizeStandardBattleResult(match, stage, bo, results, competitorIds,
                effectiveOutcomes, publishMode, completeStageCallback);
        }
        MatchFormat format = MatchFormat.ofStored(match.getFormat(), MatchFormat.of(stage.getRuleConfig()));
        boolean draw = isDrawResult(competitorIds, results);
        TMatchRound round = currentRound(match);
        if (round.getId() != null) {
            TMatchRound upd = new TMatchRound();
            upd.setId(round.getId());
            upd.setStatus(StageConstants.MATCH_SETTLED);
            matchRoundMapper.updateById(upd);
        }
        persistDirectGameVotes(match, bo, effectiveOutcomes, competitorIds, round.getId());

        if (format.requiredWins() <= 1) {
            if (draw) {
                return advanceToNextRound(match, results, round, null);
            }
            if (bo.getRefereeId() != null && "MANUAL".equalsIgnoreCase(publishMode)) {
                return holdForManualPublish(match, effectiveOutcomes);
            }
            return settleBattleMatch(match, stage, bo, results, competitorIds, completeStageCallback);
        }

        List<Long> pair = orderedPairBySlot(match.getId());
        Long left = pair.size() > 0 ? pair.get(0) : null;
        Long right = pair.size() > 1 ? pair.get(1) : null;
        int[] wins = seriesWins(match.getId(), left, right);
        String decidedSide = wins[0] >= format.requiredWins() ? "LEFT"
            : wins[1] >= format.requiredWins() ? "RIGHT" : null;
        if (decidedSide == null) {
            return advanceToNextRound(match, results, round, null);
        }

        Map<Long, String> decided = new LinkedHashMap<>();
        if (left != null) {
            decided.put(left, "LEFT".equals(decidedSide) ? MatchOutcomeEnum.WIN.getCode() : MatchOutcomeEnum.LOSS.getCode());
        }
        if (right != null) {
            decided.put(right, "RIGHT".equals(decidedSide) ? MatchOutcomeEnum.WIN.getCode() : MatchOutcomeEnum.LOSS.getCode());
        }
        int games = matchRoundMapper.selectCount(Wrappers.<TMatchRound>lambdaQuery()
            .eq(TMatchRound::getMatchId, match.getId())
            .eq(TMatchRound::getStatus, StageConstants.MATCH_SETTLED)).intValue();
        if (games < format.maxGames()) {
            return advanceToNextRound(match, results, round, decided);
        }
        if (bo.getRefereeId() != null && "MANUAL".equalsIgnoreCase(publishMode)) {
            return holdForManualPublish(match, decided);
        }
        matchMapper.update(null, Wrappers.<TMatch>lambdaUpdate()
            .eq(TMatch::getId, match.getId())
            .set(TMatch::getResultJson, null));
        return settleBattleMatch(match, stage, bo, outcomesToResults(competitorIds, decided),
            competitorIds, completeStageCallback);
    }

    @Override
    protected boolean afterBattleMatchSettled(TMatch match, List<MatchScoreResult> results) {
        boolean changed = routeRanked(match, results);
        restoreUnplayedSeriesRounds(match.getId());
        return changed;
    }

    @Override
    protected void onScoredBattleMatchSettled(TMatch match, List<MatchScoreResult> results) {
        routeRanked(match, results);
    }

    private boolean routeRanked(TMatch match, List<MatchScoreResult> results) {
        boolean wroteStageResult = false;
        for (MatchScoreResult r : results) {
            if (r.getCompetitorId() != null && (r.getRankInMatch() == null || r.getRankInMatch() > 1)) {
                writeCompetitorResult(r.getCompetitorId(), OutcomeStatusEnum.ELIMINATED.getCode(), null);
                wroteStageResult = true;
            }
        }
        MatchScoreResult winner = results.stream()
            .filter(r -> r.getRankInMatch() != null && r.getRankInMatch() == 1)
            .findFirst().orElse(null);
        if (winner == null || winner.getCompetitorId() == null) {
            return wroteStageResult;
        }
        routePromotion(match, "1", winner.getCompetitorId());
        wroteStageResult = true;

        MatchScoreResult loser = results.stream()
            .filter(r -> r.getRankInMatch() != null && r.getRankInMatch() == 2)
            .findFirst().orElse(null);
        if (loser != null && loser.getCompetitorId() != null) {
            routePromotion(match, "2", loser.getCompetitorId());
        }
        return wroteStageResult;
    }

    private void routePromotion(TMatch match, String ruleKey, Long competitorId) {
        if (match == null || competitorId == null) {
            return;
        }
        Map<String, PromotionTarget> rule = RuleConfigParser.parsePromotionRule(match.getPromotionRule());
        PromotionTarget target = rule.get(ruleKey);
        if (target == null || target.getAction() == null) {
            return;
        }
        if (StageConstants.ACTION_FINAL_ADVANCE.equals(target.getAction())) {
            Long rank = match.getDisplayRow() != null ? match.getDisplayRow() + 1 : null;
            if (rank == null) {
                long count = competitorMapper.selectCount(Wrappers.<TCompetitor>lambdaQuery()
                    .eq(TCompetitor::getStageId, match.getStageId())
                    .eq(TCompetitor::getOutcomeStatus, OutcomeStatusEnum.ADVANCE.getCode()));
                rank = count + 1;
            }
            writeCompetitorResult(competitorId, OutcomeStatusEnum.ADVANCE.getCode(), rank);
            return;
        }
        if (StageConstants.ACTION_ADVANCE.equals(target.getAction())
            && target.getTargetMatchId() != null && target.getTargetSlot() != null) {
            long targetSlot = target.getTargetSlot().longValue();
            TMatchParticipant upd = new TMatchParticipant();
            upd.setCompetitorId(competitorId);
            upd.setSlotKind(StageConstants.SLOT_PLAYER);
            int affected = participantMapper.update(upd, Wrappers.<TMatchParticipant>lambdaUpdate()
                .eq(TMatchParticipant::getMatchId, target.getTargetMatchId())
                .eq(TMatchParticipant::getDisplaySlotIndex, targetSlot));
            if (affected == 0) {
                TMatchParticipant np = new TMatchParticipant();
                np.setTenantId(match.getTenantId());
                np.setTournamentId(match.getTournamentId());
                np.setMatchId(target.getTargetMatchId());
                np.setCompetitorId(competitorId);
                np.setDisplaySlotIndex(targetSlot);
                np.setSlotKind(StageConstants.SLOT_PLAYER);
                np.setOutcomeStatus(MatchOutcomeEnum.PENDING.getCode());
                participantMapper.insert(np);
            }
        }
    }

    private List<Long> orderedPairBySlot(Long matchId) {
        List<TMatchParticipant> parts = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, matchId)
            .orderByAsc(TMatchParticipant::getDisplaySlotIndex));
        Long left = null, right = null;
        for (TMatchParticipant p : parts) {
            if (p.getDisplaySlotIndex() == null || p.getCompetitorId() == null) {
                continue;
            }
            if (p.getDisplaySlotIndex() == 0L) left = p.getCompetitorId();
            else if (p.getDisplaySlotIndex() == 1L) right = p.getCompetitorId();
        }
        List<Long> out = new ArrayList<>();
        if (left != null) out.add(left);
        if (right != null) out.add(right);
        return out;
    }

    private int[] seriesWins(Long matchId, Long left, Long right) {
        int[] wins = new int[2];
        if (matchId == null) {
            return wins;
        }
        for (TMatchRound r : matchRoundMapper.selectList(Wrappers.<TMatchRound>lambdaQuery()
            .eq(TMatchRound::getMatchId, matchId))) {
            if (!StageConstants.MATCH_SETTLED.equals(r.getStatus())) {
                continue;
            }
            int lw = roundWinVotes(r.getId(), left);
            int rw = roundWinVotes(r.getId(), right);
            if (lw > rw) wins[0]++;
            else if (rw > lw) wins[1]++;
        }
        return wins;
    }

    private int roundWinVotes(Long roundId, Long competitorId) {
        if (roundId == null || competitorId == null) {
            return 0;
        }
        return roundScoreMapper.selectCount(Wrappers.<TRoundScore>lambdaQuery()
            .eq(TRoundScore::getRoundId, roundId)
            .eq(TRoundScore::getAction, StageConstants.SCORE_ACTION_VOTE)
            .eq(TRoundScore::getCompetitorId, competitorId)
            .eq(TRoundScore::getScore, BigDecimal.ONE)).intValue();
    }

    private void persistDirectGameVotes(TMatch match, SubmitResultBo bo, Map<Long, String> outcomes,
                                        List<Long> competitorIds, Long roundId) {
        if (bo.getRefereeId() != null || outcomes == null || outcomes.isEmpty() || roundId == null) {
            return;
        }
        roundScoreMapper.delete(Wrappers.<TRoundScore>lambdaQuery()
            .eq(TRoundScore::getRoundId, roundId)
            .eq(TRoundScore::getRefereeId, 0L)
            .eq(TRoundScore::getAction, StageConstants.SCORE_ACTION_VOTE));
        for (Long cid : competitorIds) {
            BigDecimal v = voteScoreOf(outcomes.get(cid));
            if (v == null) {
                continue;
            }
            TRoundScore rs = new TRoundScore();
            rs.setTournamentId(match.getTournamentId());
            rs.setRoundId(roundId);
            rs.setTenantId(match.getTenantId());
            rs.setCompetitorId(cid);
            rs.setRefereeId(0L);
            rs.setScore(v);
            rs.setDimension(StageConstants.DIMENSION_MAIN);
            rs.setAction(StageConstants.SCORE_ACTION_VOTE);
            roundScoreMapper.insert(rs);
        }
    }

    private MatchResultVo advanceToNextRound(TMatch match, List<MatchScoreResult> results,
                                             TMatchRound current, Map<Long, String> pendingOutcomes) {
        participantMapper.update(null, Wrappers.<TMatchParticipant>lambdaUpdate()
            .set(TMatchParticipant::getScoreValue, null)
            .set(TMatchParticipant::getRankInMatch, null)
            .set(TMatchParticipant::getOutcomeStatus, MatchOutcomeEnum.PENDING.getCode())
            .eq(TMatchParticipant::getMatchId, match.getId()));
        matchMapper.update(null, Wrappers.<TMatch>lambdaUpdate()
            .eq(TMatch::getId, match.getId())
            .set(TMatch::getResultJson, null));

        long nextSequence = current.getRoundSequence() + 1;
        TMatchRound next = matchRoundMapper.selectOne(Wrappers.<TMatchRound>lambdaQuery()
            .eq(TMatchRound::getMatchId, match.getId())
            .eq(TMatchRound::getRoundSequence, nextSequence));
        if (next == null) {
            next = new TMatchRound();
            next.setTournamentId(match.getTournamentId());
            next.setMatchId(match.getId());
            next.setTenantId(match.getTenantId());
            next.setRoundSequence(nextSequence);
            next.setStatus(StageConstants.MATCH_GAMING);
            matchRoundMapper.insert(next);
        } else {
            TMatchRound upd = new TMatchRound();
            upd.setId(next.getId());
            upd.setStatus(StageConstants.MATCH_GAMING);
            matchRoundMapper.updateById(upd);
            next.setStatus(StageConstants.MATCH_GAMING);
        }

        if (pendingOutcomes != null && !pendingOutcomes.isEmpty()) {
            matchMapper.update(null, Wrappers.<TMatch>lambdaUpdate()
                .eq(TMatch::getId, match.getId())
                .set(TMatch::getResultJson, toResultJson(pendingOutcomes)));
        }
        refereeSseNotifier.notifyMatch(match.getStageId(), match.getId(), "round-auto");
        tournamentEventNotifier.notify(match.getTournamentId(), match.getStageId(), match.getId(), "match");
        return toResultVo(match.getId(), StageConstants.MATCH_GAMING, results);
    }

    private void restoreUnplayedSeriesRounds(Long matchId) {
        for (TMatchRound round : matchRoundMapper.selectList(Wrappers.<TMatchRound>lambdaQuery()
            .eq(TMatchRound::getMatchId, matchId)
            .orderByAsc(TMatchRound::getRoundSequence))) {
            if (!StageConstants.MATCH_SETTLED.equals(round.getStatus()) || round.getId() == null) {
                continue;
            }
            if (roundScoreMapper.selectCount(Wrappers.<TRoundScore>lambdaQuery()
                .eq(TRoundScore::getRoundId, round.getId())) == 0) {
                TMatchRound upd = new TMatchRound();
                upd.setId(round.getId());
                upd.setStatus(StageConstants.MATCH_PENDING);
                matchRoundMapper.updateById(upd);
            }
        }
    }

    // ==================== 3. 轮空场次自动结算 ====================

    @Transactional(rollbackFor = Exception.class)
    public int settleByeMatches(Long stageId) {
        TStage stage = stageMapper.selectById(stageId);
        if (stage == null || !StageModeEnum.require(stage.getStageMode()).knockout()) {
            return 0;
        }
        List<TMatch> matches = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .in(TMatch::getStatus, StageConstants.MATCH_PENDING, StageConstants.MATCH_GAMING));
        int settled = 0;
        for (TMatch m : matches) {
            if (settleByeMatchInternal(m)) {
                settled++;
            }
        }
        return settled;
    }

    @Transactional(rollbackFor = Exception.class)
    public boolean settleByeMatch(Long matchId) {
        if (matchId == null) {
            return false;
        }
        TMatch match = matchMapper.selectById(matchId);
        if (match == null) {
            return false;
        }
        TStage stage = stageMapper.selectById(match.getStageId());
        if (stage == null || !StageModeEnum.require(stage.getStageMode()).knockout()) {
            return false;
        }
        return settleByeMatchInternal(match);
    }

    private boolean settleByeMatchInternal(TMatch m) {
        List<TMatchParticipant> real = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
                .eq(TMatchParticipant::getMatchId, m.getId())
                .orderByAsc(TMatchParticipant::getDisplaySlotIndex))
            .stream().filter(p -> p.getCompetitorId() != null).toList();
        if (real.size() >= 2 || hasUnsettledUpstream(m) || !rosterService.isRosterReady(m.getStageId())) {
            return false;
        }
        if (real.size() == 1) {
            Long winnerId = real.get(0).getCompetitorId();
            TMatchParticipant upd = new TMatchParticipant();
            upd.setOutcomeStatus(MatchOutcomeEnum.WIN.getCode());
            upd.setRankInMatch(1L);
            participantMapper.update(upd, Wrappers.<TMatchParticipant>lambdaUpdate()
                .eq(TMatchParticipant::getMatchId, m.getId())
                .eq(TMatchParticipant::getCompetitorId, winnerId));
            routePromotion(m, "1", winnerId);
            rosterService.syncPreAdvance(m.getStageId(), List.of(winnerId));
        }
        markMatchSettled(m);
        return true;
    }

    private boolean hasUnsettledUpstream(TMatch match) {
        for (TMatch m : matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, match.getStageId())
            .select(TMatch::getId, TMatch::getStatus, TMatch::getPromotionRule))) {
            if (Objects.equals(m.getId(), match.getId())
                || StageConstants.MATCH_SETTLED.equals(m.getStatus())) {
                continue;
            }
            for (PromotionTarget target : RuleConfigParser.parsePromotionRule(m.getPromotionRule()).values()) {
                if (target != null && Objects.equals(target.getTargetMatchId(), match.getId())) {
                    return true;
                }
            }
        }
        return false;
    }

    // ==================== 4. 标准种子摆位算法 ====================

    /** SEED 模式标准摆位(从 4 人基数 [1,4,3,2] 逐层翻倍递推,非 2 的幂向上取整)。 */
    public static int[] seedLayout(int n) {
        if (n <= 1) {
            return n == 1 ? new int[]{1} : new int[0];
        }
        if (n == 2) {
            return new int[]{1, 2};
        }
        if (n == 4) {
            return BASE_4.clone();
        }
        if ((n & (n - 1)) != 0) {
            return seedLayout(nextPowerOfTwo(n));
        }
        int[] prev = seedLayout(n / 2);
        int[] out = new int[n];
        int parentCount = prev.length / 2;
        int parentsPerColumn = prev.length / 4;
        int halfChildren = parentsPerColumn;
        int idx = 0;
        for (int i = 0; i < parentCount; i++) {
            int x = prev[2 * i];
            int y = prev[2 * i + 1];
            int cx = n + 1 - x;
            int cy = n + 1 - y;
            int childBase = (i % parentsPerColumn) * 2;
            if (childBase < halfChildren) {
                out[idx++] = x;
                out[idx++] = cx;
            } else {
                out[idx++] = cx;
                out[idx++] = x;
            }
            if (childBase + 1 < halfChildren) {
                out[idx++] = y;
                out[idx++] = cy;
            } else {
                out[idx++] = cy;
                out[idx++] = y;
            }
        }
        return out;
    }

    public static int nextPowerOfTwo(int v) {
        int p = 1;
        while (p < v) {
            p <<= 1;
        }
        return p;
    }
}
