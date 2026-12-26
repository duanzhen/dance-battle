package com.dance.street.game.stage.audition;

import com.dance.street.game.stage.AbstractStage;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TMatchReferee;
import com.dance.street.game.domain.TMatchRound;
import com.dance.street.game.domain.TRefereeStage;
import com.dance.street.game.domain.TRoundScore;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.bo.ScoreEntryBo;
import com.dance.street.game.domain.bo.StageRefereeBo;
import com.dance.street.game.domain.bo.SubmitResultBo;
import com.dance.street.game.domain.vo.AuditionResultVo;
import com.dance.street.game.domain.vo.MatchResultVo;
import com.dance.street.game.domain.vo.StageCircleLabelsVo;
import com.dance.street.game.domain.vo.StageCompleteVo;
import com.dance.street.game.stage.RuleConfigHolder;
import com.dance.street.game.stage.RuleConfigParser;
import com.dance.street.game.common.SnowflakeJson;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.common.enums.MatchModeEnum;
import com.dance.street.game.common.enums.OutcomeStatusEnum;
import com.dance.street.game.common.enums.StageModeEnum;
import com.dance.street.game.common.MatchScoreResult;
import com.dance.street.game.mapper.TMatchMapper;
import com.dance.street.game.mapper.TMatchParticipantMapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongConsumer;
import java.util.stream.Collectors;

/**
 * 海选赛黑盒实现:
 * 分圈建场与圈裁判同步、圈标签、逐选手打分、同分加赛人工指定晋级、晋级名额口径、连环加赛结算与成绩查询导出。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditionStage extends AbstractStage {

    public static final Comparator<TCompetitor> NUMBER_COMPARATOR =
        Comparator.comparingInt(c -> parseCompetitorNumber(c.getNumber()));

    private static final String ZONE_PREFIX = "ZONE-";
    private static final ObjectMapper JSON_MAPPER = SnowflakeJson.mapper();

    private final AuditionSettler settler;
    private final AuditionResultQuery resultQuery;

    @Override
    public StageModeEnum mode() {
        return StageModeEnum.AUDITION;
    }

    @Override
    protected Comparator<TCompetitor> seedComparator() {
        return NUMBER_COMPARATOR;
    }

    @Override
    public void onConfigUpdating(TStage patch, TStage oldStage) {
        if (oldStage == null || StringUtils.isBlank(patch.getRuleConfig())) {
            return;
        }
        RuleConfigHolder oldRc = RuleConfigParser.parse(oldStage.getRuleConfig());
        RuleConfigHolder newRc = RuleConfigParser.parse(patch.getRuleConfig());
        if (oldRc == null || newRc == null) {
            return;
        }
        int oldCircles = oldRc.getCircles() == null ? 1 : Math.max(1, oldRc.getCircles());
        int newCircles = newRc.getCircles() == null ? oldCircles : Math.max(1, newRc.getCircles());
        boolean structureChanged = oldCircles != newCircles
            || !Objects.equals(oldRc.getCircleAdvanceCounts(), newRc.getCircleAdvanceCounts())
            || !Objects.equals(oldRc.getCircleRefereeIds(), newRc.getCircleRefereeIds());
        if (!structureChanged) {
            return;
        }
        boolean locked = StageConstants.STAGE_GAMING.equals(oldStage.getStatus())
            || StageConstants.STAGE_SETTLED.equals(oldStage.getStatus())
            || StageConstants.STAGE_DISCARD.equals(oldStage.getStatus());
        if (locked) {
            throw new ServiceException("赛段已开始或结束,分圈结构(圈数/每圈名额/每圈裁判)已锁定,不能修改");
        }
        if (newCircles < oldCircles) {
            throw new ServiceException("分圈数只能增加不能减少(当前 {} 圈);如某圈不再使用,请把该圈晋级名额设为 0", oldCircles);
        }
        long actualZones = matchMapper.selectCount(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, oldStage.getId())
            .likeRight(TMatch::getDisplayZone, ZONE_PREFIX));
        if (newCircles < actualZones) {
            throw new ServiceException("已实际建成 {} 个圈,分圈数不能再减少", actualZones);
        }
    }

    @Override
    public void onConfigSaved(TStage savedStage, boolean newlyCreated) {
        syncCircleRefereesToStage(savedStage);
        if (!newlyCreated && savedStage != null && savedStage.getId() != null) {
            ensureCircles(savedStage.getId());
        }
    }

    @Override
    public void generateMatches(TStage stage, String ruleConfigOverride, Runnable autoInit) {
        boolean hasOldMatches = prepareMatchRegeneration(stage, ruleConfigOverride);
        if (plannedCircleCount(stage) < 1) {
            throw new ServiceException("海选尚未配置圈,请先在赛段配置中新增至少一圈(人数/裁判/去向)");
        }
        if (!Long.valueOf(1L).equals(stage.getIsInitialized())) {
            boolean hasPending = competitorMapper.selectCount(Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stage.getId())
                .eq(TCompetitor::getOutcomeStatus, OutcomeStatusEnum.PENDING.getCode())) > 0;
            if (hasPending) {
                autoInit.run();
            } else {
                log.info("海选赛段[{}]暂无人签到,跳过自动初始化,按配置预建空圈", stage.getId());
            }
        }
        validateQuotaBeforeGenerate(stage, RuleConfigParser.parse(stage.getRuleConfig()));
        TStage current = requireStage(stage.getId());
        if (hasOldMatches) {
            clearStageMatches(current.getId());
        }
        persistCircleSplitMode(current, false);
        addMissingCircles(current, plannedCircleCount(current));
        assignCircleReferees(current);
    }

    @Override
    public void checkBeforeStart(TStage stage) {
        if (plannedCircleCount(stage) < 1) {
            throw new ServiceException("海选尚未配置圈,请先在赛段配置中新增至少一圈(人数/裁判/去向)");
        }
    }

    @Override
    public void checkAfterMatchesReady(TStage stage) {
        assertAllAttached(stage);
        assertCirclesHaveReferees(stage);
    }

    @Override
    public StageCompleteVo settle(TStage stage) {
        return settler.settle(stage, this);
    }

    @Override
    public void resetMatches(TStage stage, boolean entryStage, List<TMatch> matches) {
        if (!entryStage) {
            super.resetMatches(stage, false, matches);
            return;
        }
        List<Long> tiebreakerIds = matches.stream()
            .filter(AuditionStage::isTiebreaker)
            .map(TMatch::getId).filter(Objects::nonNull).toList();
        List<Long> circleIds = matches.stream()
            .filter(m -> !isTiebreaker(m))
            .map(TMatch::getId).filter(Objects::nonNull).toList();
        if (!tiebreakerIds.isEmpty()) {
            deleteMatches(tiebreakerIds);
        }
        if (!circleIds.isEmpty()) {
            List<Long> roundIds = matchRoundMapper.selectList(Wrappers.<TMatchRound>lambdaQuery()
                    .in(TMatchRound::getMatchId, circleIds).select(TMatchRound::getId))
                .stream().map(TMatchRound::getId).filter(Objects::nonNull).toList();
            if (!roundIds.isEmpty()) {
                roundScoreMapper.delete(Wrappers.<TRoundScore>lambdaQuery().in(TRoundScore::getRoundId, roundIds));
                matchRoundMapper.update(null, Wrappers.<TMatchRound>lambdaUpdate()
                    .in(TMatchRound::getId, roundIds)
                    .set(TMatchRound::getStatus, StageConstants.MATCH_PENDING));
            }
            matchMapper.update(null, Wrappers.<TMatch>lambdaUpdate()
                .in(TMatch::getId, circleIds)
                .set(TMatch::getStatus, StageConstants.MATCH_PENDING));
            participantMapper.update(null, Wrappers.<TMatchParticipant>lambdaUpdate()
                .in(TMatchParticipant::getMatchId, circleIds)
                .set(TMatchParticipant::getScoreValue, null)
                .set(TMatchParticipant::getRankInMatch, null)
                .set(TMatchParticipant::getOutcomeStatus, OutcomeStatusEnum.PENDING.getCode()));
        }
    }

    // ==================== 1. 分圈结构、圈级裁判绑定与标签 ====================

    public List<TMatch> circles(TStage stage) {
        return circles(matchMapper, stage);
    }

    static List<TMatch> circles(TMatchMapper matchMapper, TStage stage) {
        return matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
                .eq(TMatch::getStageId, stage.getId())
                .orderByAsc(TMatch::getDisplayRow)
                .orderByAsc(TMatch::getId))
            .stream()
            .filter(m -> !isTiebreaker(m))
            .toList();
    }

    public int plannedCircleCount(TStage stage) {
        RuleConfigHolder rc = RuleConfigParser.parse(stage.getRuleConfig());
        return rc != null && rc.getCircles() != null && rc.getCircles() > 0 ? rc.getCircles() : 1;
    }

    @Transactional(rollbackFor = Exception.class)
    public void ensureCircles(Long stageId) {
        TStage stage = requireStage(stageId);
        if (!StageModeEnum.AUDITION.getCode().equals(stage.getStageMode())
            || plannedCircleCount(stage) < 1
            || StageConstants.STAGE_SETTLED.equals(stage.getStatus())
            || StageConstants.STAGE_DISCARD.equals(stage.getStatus())) {
            return;
        }
        boolean anyStarted = matchMapper.selectCount(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .ne(TMatch::getStatus, StageConstants.MATCH_PENDING)) > 0;
        if (anyStarted) {
            return;
        }
        List<TMatch> zones = circles(stage);
        int planned = plannedCircleCount(stage);
        if (zones.size() < planned) {
            addMissingCircles(stage, planned);
            log.info("海选赛段[{}]按配置建齐空圈至{}圈完成", stageId, planned);
            return;
        }
        RuleConfigHolder rc = RuleConfigParser.parse(stage.getRuleConfig());
        List<List<Long>> cfg = rc != null ? rc.getCircleRefereeIds() : null;
        if (cfg != null && cfg.size() == zones.size()) {
            assignCircleReferees(stage);
        }
    }

    public void addMissingCircles(TStage stage, int planned) {
        boolean anyStarted = matchMapper.selectCount(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stage.getId())
            .ne(TMatch::getStatus, StageConstants.MATCH_PENDING)) > 0;
        if (anyStarted) {
            return;
        }
        List<TMatch> zones = circles(stage);
        if (zones.size() >= planned) {
            return;
        }
        String matchMode = zones.stream()
            .map(TMatch::getMatchMode).filter(Objects::nonNull).findFirst()
            .orElse(MatchModeEnum.VOTING.getCode());
        for (int c = zones.size() + 1; c <= planned; c++) {
            TMatch m = createMatchWithFirstRound(
                stage,
                circleName(planned, c),
                circleZone(c),
                c - 1L,
                1L,
                matchMode,
                StageConstants.MATCH_PENDING
            );
            log.info("海选赛段[{}]建立空白第{}圈(matchId={})", stage.getId(), c, m.getId());
        }
        assignCircleReferees(stage);
    }

    public void assignCircleReferees(TStage stage) {
        List<TMatch> circleList = circles(stage);
        if (circleList.isEmpty()) {
            return;
        }
        List<Long> circleIds = circleList.stream().map(TMatch::getId).toList();
        RuleConfigHolder rc = RuleConfigParser.parse(stage.getRuleConfig());
        List<List<Long>> cfg = rc != null ? rc.getCircleRefereeIds() : null;
        boolean useConfig = cfg != null && cfg.size() == circleList.size();
        List<Long> stageRefereeIds = refereeStageService.getRefereeIdsByStageId(stage.getId());
        if (!useConfig && stageRefereeIds.isEmpty()) {
            return;
        }
        boolean oneToOne = !useConfig && circleList.size() == stageRefereeIds.size();
        List<List<Long>> plan = new ArrayList<>(circleList.size());
        for (int i = 0; i < circleList.size(); i++) {
            List<Long> assigned = useConfig
                ? (cfg.get(i) == null ? List.of() : cfg.get(i))
                : (oneToOne ? List.of(stageRefereeIds.get(i)) : stageRefereeIds);
            plan.add(assigned);
        }
        matchRefereeMapper.delete(Wrappers.<TMatchReferee>lambdaQuery().in(TMatchReferee::getMatchId, circleIds));
        int assignedCount = 0;
        for (int i = 0; i < circleList.size(); i++) {
            for (Long refereeId : plan.get(i)) {
                if (refereeId == null) continue;
                TMatchReferee mr = new TMatchReferee();
                mr.setMatchId(circleList.get(i).getId());
                mr.setRefereeId(refereeId);
                mr.setTournamentId(stage.getTournamentId());
                matchRefereeMapper.insert(mr);
                assignedCount++;
            }
        }
        log.info("赛段[{}]海选{}圈绑定裁判完成,共{}条(useConfig={})",
            stage.getId(), circleList.size(), assignedCount, useConfig);
    }

    public StageCircleLabelsVo labels(Long stageId) {
        TStage stage = requireStage(stageId);
        StageCircleLabelsVo vo = new StageCircleLabelsVo();
        vo.setStageId(stage.getId());
        vo.setStageMode(stage.getStageMode());
        vo.setStageStatus(stage.getStatus());
        if (!StageModeEnum.AUDITION.getCode().equals(stage.getStageMode())) {
            return vo;
        }
        List<TMatch> zones = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .likeRight(TMatch::getDisplayZone, ZONE_PREFIX)
            .orderByAsc(TMatch::getDisplayRow)
            .orderByAsc(TMatch::getId));
        if (zones.isEmpty()) {
            fillPendingCircleCompetitors(vo);
            return vo;
        }
        Map<Long, Integer> zoneNoByMatch = new HashMap<>();
        int maxZone = 0;
        for (TMatch m : zones) {
            Integer no = zoneNo(m.getDisplayZone());
            if (no != null && m.getId() != null) {
                zoneNoByMatch.put(m.getId(), no);
                maxZone = Math.max(maxZone, no);
            }
        }
        vo.setCircleCount(maxZone);
        if (zoneNoByMatch.isEmpty()) {
            fillPendingCircleCompetitors(vo);
            return vo;
        }
        for (TMatchParticipant p : participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
            .in(TMatchParticipant::getMatchId, zoneNoByMatch.keySet().stream().toList())
            .isNotNull(TMatchParticipant::getCompetitorId)
            .select(TMatchParticipant::getMatchId, TMatchParticipant::getCompetitorId))) {
            Integer no = p.getMatchId() == null ? null : zoneNoByMatch.get(p.getMatchId());
            if (no != null && p.getCompetitorId() != null) {
                vo.getLabels().put(String.valueOf(p.getCompetitorId()), circleLabel(no));
            }
        }
        fillPendingCircleCompetitors(vo);
        return vo;
    }

    private void fillPendingCircleCompetitors(StageCircleLabelsVo vo) {
        Set<String> assigned = new HashSet<>(vo.getLabels().keySet());
        competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, vo.getStageId())
                .orderByAsc(TCompetitor::getId)
                .select(TCompetitor::getId, TCompetitor::getOutcomeStatus))
            .stream()
            .filter(c -> c.getId() != null
                && !OutcomeStatusEnum.WITHDRAWN.getCode().equals(c.getOutcomeStatus())
                && !assigned.contains(String.valueOf(c.getId())))
            .forEach(c -> vo.getPendingCompetitorIds().add(String.valueOf(c.getId())));
    }

    private static Integer zoneNo(String displayZone) {
        if (displayZone == null || !displayZone.startsWith(ZONE_PREFIX)) {
            return null;
        }
        try {
            return Integer.valueOf(displayZone.substring(ZONE_PREFIX.length()));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ==================== 2. 逐选手打分与加赛手动指定 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MatchResultVo submitMatchResult(TMatch match, TStage stage,
                                           SubmitResultBo bo, LongConsumer completeStageCallback) {
        RuleConfigHolder rc = RuleConfigParser.parse(stage.getRuleConfig());
        List<Long> competitorIds = competitorIdsOf(match.getId());
        Map<Long, Long> touchedRounds = writeAuditionScores(match, rc, bo, competitorIds);
        List<MatchScoreResult> touched = accumulateAuditionScores(match, touchedRounds);
        refereeSseNotifier.notifyMatch(match.getStageId(), match.getId(), "scores");
        tournamentEventNotifier.notify(match.getTournamentId(), match.getStageId(), match.getId(), "scores");
        return toResultVo(match.getId(), StageConstants.MATCH_GAMING, touched);
    }

    @Transactional(rollbackFor = Exception.class)
    public void designateTiebreakAdvance(Long matchId, List<Long> competitorIds) {
        TMatch match = matchId == null ? null : matchMapper.selectById(matchId);
        if (match == null) {
            throw new ServiceException("场次不存在");
        }
        if (!isTiebreaker(match)) {
            throw new ServiceException("只有海选加赛场次支持手动指定晋级");
        }
        TStage stage = stageMapper.selectById(match.getStageId());
        if (stage == null || !StageModeEnum.AUDITION.getCode().equals(stage.getStageMode())) {
            throw new ServiceException("只有海选加赛支持手动指定晋级");
        }
        RuleConfigHolder rc = RuleConfigParser.parse(stage.getRuleConfig());
        if (rc == null || !"MANUAL".equals(rc.resolveTiebreakMode())) {
            throw new ServiceException("本场为「加赛打分晋级」,不能手动指定;"
                + "如需指定,请先在海选配置里把「加赛晋级方式」改成「指定晋级人员」");
        }
        if (!StageConstants.MATCH_GAMING.equals(match.getStatus())) {
            throw new ServiceException("加赛场次不在进行中,无法指定晋级,当前:{}", match.getStatus());
        }
        List<Long> partIds = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
                .eq(TMatchParticipant::getMatchId, matchId)
                .isNotNull(TMatchParticipant::getCompetitorId))
            .stream().map(TMatchParticipant::getCompetitorId).filter(Objects::nonNull).distinct().toList();
        List<Long> ids = competitorIds == null ? List.of()
            : competitorIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty() || !partIds.containsAll(ids)) {
            throw new ServiceException("指定晋级的人必须是本加赛场次的参赛方");
        }
        int quota = matchAdvanceCount(stage, match);
        if (quota > 0 && ids.size() != quota) {
            throw new ServiceException("本场应指定 {} 人晋级,实际指定 {} 人", quota, ids.size());
        }
        Map<Long, Integer> numberById = competitorMapper.selectByIds(ids).stream()
            .collect(Collectors.toMap(TCompetitor::getId,
                c -> parseCompetitorNumber(c.getNumber()), (a, b) -> a));
        List<Long> ordered = new ArrayList<>(ids);
        ordered.sort(Comparator.comparingInt(cid -> numberById.getOrDefault(cid, Integer.MAX_VALUE)));

        TMatch upd = new TMatch();
        upd.setId(matchId);
        upd.setResultJson(writeTiebreakResult(ordered));
        matchMapper.updateById(upd);
        log.info("海选加赛[{}]导播指定晋级:{}", matchId, ordered);
        refereeSseNotifier.notifyMatch(stage.getId(), matchId, "match");
        tournamentEventNotifier.notify(stage.getTournamentId(), stage.getId(), matchId, "match");
    }

    private Map<Long, Long> writeAuditionScores(TMatch match, RuleConfigHolder rc,
                                                SubmitResultBo bo, List<Long> competitorIds) {
        if (bo.getScores() == null || bo.getScores().isEmpty()) {
            return Map.of();
        }
        Long refId = bo.getRefereeId() != null ? bo.getRefereeId() : 0L;
        Set<Long> competitorIdSet = new HashSet<>(competitorIds);
        TMatchRound currentRound = currentRound(match);
        BigDecimal maxScore = rc != null && rc.getMaxScore() != null
            ? rc.getMaxScore() : BigDecimal.valueOf(10);

        Map<String, List<ScoreEntryBo>> byRoundCompetitor = new LinkedHashMap<>();
        for (ScoreEntryBo se : bo.getScores()) {
            if (se.getCompetitorId() == null || se.getScore() == null) {
                continue;
            }
            if (se.getScore().compareTo(BigDecimal.ZERO) < 0
                || se.getScore().compareTo(maxScore) > 0) {
                throw new ServiceException("海选打分须在 0-{} 之间", maxScore);
            }
            if (!competitorIdSet.contains(se.getCompetitorId())) {
                throw new ServiceException("选手[{}]不属于本场,无法提交打分", se.getCompetitorId());
            }
            byRoundCompetitor
                .computeIfAbsent(currentRound.getId() + ":" + se.getCompetitorId(), k -> new ArrayList<>())
                .add(se);
        }
        if (byRoundCompetitor.isEmpty()) {
            return Map.of();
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
        return touchedRoundByCompetitor;
    }

    private List<MatchScoreResult> accumulateAuditionScores(TMatch match, Map<Long, Long> touchedRoundByCompetitor) {
        List<Long> matchRoundIds = matchRoundMapper.selectList(Wrappers.<TMatchRound>lambdaQuery()
                .eq(TMatchRound::getMatchId, match.getId()).select(TMatchRound::getId))
            .stream().map(TMatchRound::getId).filter(Objects::nonNull).toList();
        List<MatchScoreResult> results = new ArrayList<>();
        for (Long competitorId : touchedRoundByCompetitor.keySet()) {
            BigDecimal sum = matchRoundIds.isEmpty() ? BigDecimal.ZERO
                : roundScoreMapper.selectList(Wrappers.<TRoundScore>lambdaQuery()
                        .in(TRoundScore::getRoundId, matchRoundIds)
                        .eq(TRoundScore::getCompetitorId, competitorId)
                        .select(TRoundScore::getScore))
                    .stream().map(TRoundScore::getScore).filter(Objects::nonNull)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            participantMapper.update(null, Wrappers.<TMatchParticipant>lambdaUpdate()
                .set(TMatchParticipant::getScoreValue, sum)
                .eq(TMatchParticipant::getMatchId, match.getId())
                .eq(TMatchParticipant::getCompetitorId, competitorId));
            MatchScoreResult r = new MatchScoreResult();
            r.setCompetitorId(competitorId);
            r.setScoreValue(sum);
            results.add(r);
        }
        return results;
    }

    // ==================== 3. 晋级名额口径与结果查询导出(直连黑盒接口) ====================

    public AuditionResultVo queryAuditionResult(Long stageId) {
        return resultQuery.queryAuditionResult(stageId);
    }

    public void exportAuditionResult(Long stageId, HttpServletResponse response) {
        resultQuery.exportAuditionResult(stageId, response);
    }

    public int stageAdvanceCount(TStage stage) {
        return stage == null ? 0 : readStageAdvanceCount(stage);
    }

    public int matchAdvanceCount(TStage stage, TMatch match) {
        if (stage == null || match == null) {
            return 0;
        }
        List<TMatch> matches = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stage.getId()));
        return matchAdvanceCounts(stage, matches).getOrDefault(match.getId(), 0);
    }

    public Map<Long, Integer> matchAdvanceCounts(TStage stage, List<TMatch> matches) {
        Map<Long, Integer> out = new HashMap<>();
        if (stage == null || matches == null || matches.isEmpty()
            || !StageModeEnum.AUDITION.getCode().equals(stage.getStageMode())) {
            return out;
        }
        Map<String, CircleQuota> zoneCtx;
        try {
            zoneCtx = circleQuotaContext(stage, matches, "海选");
        } catch (RuntimeException e) {
            return out;
        }
        Map<String, Integer> advanced = advancedByZone(matches);
        for (TMatch m : matches) {
            CircleQuota qb = zoneCtx.get(m.getDisplayZone());
            if (qb == null) continue;
            int count = isTiebreaker(m)
                ? Math.max(0, qb.quota() - advanced.getOrDefault(m.getDisplayZone(), 0))
                : qb.quota();
            out.put(m.getId(), count);
        }
        return out;
    }

    public String tiebreakerRoundName(TMatch match) {
        if (!isTiebreaker(match)) {
            return null;
        }
        return tiebreakerRoundName(tiebreakerDepth(match));
    }

    public Map<String, Integer> advancedByZone(List<TMatch> matches) {
        return advancedByZone(participantMapper, matches);
    }

    static Map<String, Integer> advancedByZone(TMatchParticipantMapper participantMapper, List<TMatch> matches) {
        Map<Long, String> matchZone = new HashMap<>();
        for (TMatch m : matches) {
            matchZone.put(m.getId(), m.getDisplayZone());
        }
        Map<Long, String> advancerZone = new HashMap<>();
        participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
                .in(TMatchParticipant::getMatchId, matchZone.keySet())
                .eq(TMatchParticipant::getOutcomeStatus, OutcomeStatusEnum.ADVANCE.getCode()))
            .forEach(p -> {
                if (p.getCompetitorId() != null) {
                    advancerZone.putIfAbsent(p.getCompetitorId(), matchZone.getOrDefault(p.getMatchId(), ""));
                }
            });
        Map<String, Integer> out = new HashMap<>();
        for (String zone : advancerZone.values()) {
            out.merge(zone, 1, Integer::sum);
        }
        return out;
    }

    public static String writeTiebreakResult(List<Long> competitorIds) {
        if (competitorIds == null || competitorIds.isEmpty()) {
            return null;
        }
        try {
            return JSON_MAPPER.writeValueAsString(competitorIds);
        } catch (Exception e) {
            throw new IllegalStateException("加赛指定晋级序列化失败: " + e.getMessage(), e);
        }
    }

    public static List<Long> readTiebreakResult(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            Long[] arr = JSON_MAPPER.readValue(json, Long[].class);
            return arr == null ? List.of() : new ArrayList<>(List.of(arr));
        } catch (Exception e) {
            return List.of();
        }
    }

    // ==================== 内部校验与同步 ====================

    public void syncCircleRefereesToStage(TStage stage) {
        if (stage == null || stage.getId() == null) {
            return;
        }
        RuleConfigHolder rc = RuleConfigParser.parse(stage.getRuleConfig());
        List<List<Long>> circleRefs = rc == null ? null : rc.getCircleRefereeIds();
        if (circleRefs == null) {
            return;
        }
        LinkedHashSet<Long> wanted = new LinkedHashSet<>();
        for (List<Long> circle : circleRefs) {
            if (circle != null) {
                circle.stream().filter(Objects::nonNull).forEach(wanted::add);
            }
        }
        List<Long> current = refereeStageMapper.selectList(Wrappers.<TRefereeStage>lambdaQuery()
                .eq(TRefereeStage::getStageId, stage.getId()))
            .stream().map(TRefereeStage::getRefereeId).filter(Objects::nonNull).distinct().toList();
        if (new LinkedHashSet<>(current).equals(wanted)) {
            return;
        }
        StageRefereeBo bo = new StageRefereeBo();
        bo.setStageId(stage.getId());
        bo.setTournamentId(stage.getTournamentId());
        bo.setRefereeIds(new ArrayList<>(wanted));
        refereeStageService.assignReferees(bo);
        log.info("海选赛段[{}]裁判按圈配置同步:{} 人", stage.getId(), wanted.size());
    }

    public void validateQuotaBeforeGenerate(TStage stage, RuleConfigHolder rc) {
        int advanceCount = readStageAdvanceCount(stage);
        int cfgCircles = (rc != null && rc.getCircles() != null) ? Math.max(1, rc.getCircles()) : 1;
        List<Integer> perCircleCfg = rc != null ? rc.getCircleAdvanceCounts() : null;
        if (perCircleCfg != null && !perCircleCfg.isEmpty()) {
            for (Integer q : perCircleCfg) {
                if (q == null || q < 0) {
                    throw new ServiceException("每圈晋级人数配置非法(不能为负): {}", perCircleCfg);
                }
            }
        } else if (advanceCount > 0 && advanceCount % cfgCircles != 0) {
            throw new ServiceException("海选总晋级数[{}]无法按{}圈均分,请调整晋级名额或圈数",
                advanceCount, cfgCircles);
        }
    }

    @SuppressWarnings("unchecked")
    private void persistCircleSplitMode(TStage stage, boolean randomSplit) {
        if (StringUtils.isBlank(stage.getRuleConfig())) {
            return;
        }
        try {
            Map<String, Object> raw = JSON_MAPPER.readValue(stage.getRuleConfig(), Map.class);
            raw.put("randomSplit", randomSplit);
            stage.setRuleConfig(JSON_MAPPER.writeValueAsString(raw));
            stageMapper.updateById(stage);
        } catch (Exception e) {
            log.warn("海选赛段[{}]持久化分圈方式失败: {}", stage.getId(), e.getMessage());
        }
    }

    private void assertAllAttached(TStage stage) {
        Long stageId = stage.getId();
        List<TCompetitor> comps = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
            .eq(TCompetitor::getStageId, stageId)
            .ne(TCompetitor::getOutcomeStatus, OutcomeStatusEnum.WITHDRAWN.getCode()));
        if (comps.isEmpty()) {
            return;
        }
        List<Long> matchIds = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
                .eq(TMatch::getStageId, stageId).select(TMatch::getId))
            .stream().map(TMatch::getId).toList();
        Set<Long> attached = matchIds.isEmpty() ? Set.of()
            : participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
                    .in(TMatchParticipant::getMatchId, matchIds)
                    .select(TMatchParticipant::getCompetitorId))
                .stream().map(TMatchParticipant::getCompetitorId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        List<String> missed = comps.stream()
            .filter(c -> !attached.contains(c.getId()))
            .map(c -> c.getNumber() == null ? c.getName() : c.getName() + "(" + c.getNumber() + "号)")
            .toList();
        if (!missed.isEmpty()) {
            throw new ServiceException("海选有 {} 名参赛者尚未分圈,无法开始:{};请先为其指定圈子"
                + "(签到页选圈,或调用「参赛方落圈」接口)",
                missed.size(), String.join("、", missed));
        }
    }

    private void assertCirclesHaveReferees(TStage stage) {
        List<TMatch> circleList = circles(stage);
        if (circleList.isEmpty()) {
            return;
        }
        List<Long> circleIds = circleList.stream().map(TMatch::getId).filter(Objects::nonNull).toList();
        Set<Long> circledWithReferee = circleIds.isEmpty() ? Set.of()
            : matchRefereeMapper.selectList(Wrappers.<TMatchReferee>lambdaQuery()
                    .in(TMatchReferee::getMatchId, circleIds)
                    .select(TMatchReferee::getMatchId))
                .stream().map(TMatchReferee::getMatchId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        List<String> missing = new ArrayList<>();
        for (int i = 0; i < circleList.size(); i++) {
            TMatch circle = circleList.get(i);
            if (!circledWithReferee.contains(circle.getId())) {
                missing.add(circle.getName() != null ? circle.getName() : ("第" + (i + 1) + "圈"));
            }
        }
        if (!missing.isEmpty()) {
            throw new ServiceException("海选有 {} 个圈还没有裁判,无法开始:{};"
                + "请给每圈指定裁判(赛段流程→海选配置→每圈裁判)",
                missing.size(), String.join("、", missing));
        }
    }

    // ==================== 海选圈号、每圈名额与加赛轮次命名口径 ====================

    public static final String TIEBREAKER_PREFIX = "同分加赛";

    public record CircleQuota(int ordinal, int quota, int base) {
    }

    public static String circleZone(int circleNo) {
        return "ZONE-" + circleNo;
    }

    public static String circleLabel(int circleNo) {
        int n = Math.max(1, circleNo);
        StringBuilder sb = new StringBuilder();
        while (n > 0) {
            int rem = (n - 1) % 26;
            sb.insert(0, (char) ('A' + rem));
            n = (n - 1) / 26;
        }
        return sb + "圈";
    }

    public static String circleName(int totalCircles, int circleNo) {
        return circleLabel(circleNo);
    }

    public static Map<String, CircleQuota> circleQuotaContext(TStage stage, List<TMatch> matches, String modeLabel) {
        Map<String, CircleQuota> ctx = new LinkedHashMap<>();
        if (stage == null || matches == null || matches.isEmpty()) {
            return ctx;
        }
        int advanceCount = readStageAdvanceCount(stage);
        RuleConfigHolder rc = RuleConfigParser.parse(stage.getRuleConfig());
        List<Integer> perCircleCfg = rc != null ? rc.getCircleAdvanceCounts() : null;
        boolean explicitQuota = perCircleCfg != null && !perCircleCfg.isEmpty();
        if (explicitQuota) {
            for (Integer q : perCircleCfg) {
                if (q == null || q < 0) {
                    throw new ServiceException("{}每圈晋级人数配置非法(不能为负): {}", modeLabel, perCircleCfg);
                }
            }
        }
        int circles = Math.max(1, (int) matches.stream().map(TMatch::getDisplayZone).distinct().count());
        int plannedCircles = rc != null && rc.getCircles() != null ? Math.max(1, rc.getCircles()) : circles;
        int divideBy = Math.min(circles, plannedCircles);
        int perCircle = divideBy > 1 ? advanceCount / divideBy : advanceCount;
        if (!explicitQuota && circles <= plannedCircles && advanceCount > 0 && advanceCount % circles != 0) {
            throw new ServiceException("{}总晋级数[{}]无法按实际[{}]圈均分,请调整晋级名额或圈数",
                modeLabel, advanceCount, circles);
        }
        int ordinal = 0;
        int acc = 0;
        for (TMatch m : matches) {
            String zone = m.getDisplayZone();
            if (ctx.containsKey(zone)) {
                continue;
            }
            int quota = ordinal >= plannedCircles ? 0
                : explicitQuota && ordinal < perCircleCfg.size()
                    ? Math.max(0, perCircleCfg.get(ordinal)) : perCircle;
            ctx.put(zone, new CircleQuota(ordinal, quota, acc));
            acc += quota;
            ordinal++;
        }
        return ctx;
    }

    public static boolean isTiebreaker(TMatch match) {
        return match != null && StageConstants.MATCH_TYPE_TIEBREAKER.equals(match.getMatchType());
    }

    public static int tiebreakerDepth(TMatch match) {
        String name = match == null || match.getName() == null ? "" : match.getName();
        int depth = 0;
        for (int i = name.indexOf("加赛"); i >= 0; i = name.indexOf("加赛", i + 2)) {
            depth++;
        }
        return Math.max(1, depth);
    }

    public static String tiebreakerRoundName(int depth) {
        return switch (Math.max(1, depth)) {
            case 1 -> "二海";
            case 2 -> "三海";
            case 3 -> "四海";
            case 4 -> "五海";
            default -> "加赛" + Math.max(1, depth);
        };
    }
}
