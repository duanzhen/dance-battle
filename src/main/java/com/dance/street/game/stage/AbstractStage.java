package com.dance.street.game.stage;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.common.MatchScoreResult;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.common.enums.MatchModeEnum;
import com.dance.street.game.common.enums.MatchOutcomeEnum;
import com.dance.street.game.common.enums.OutcomeStatusEnum;
import com.dance.street.game.common.enums.StageModeEnum;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TMatchReferee;
import com.dance.street.game.domain.TMatchRound;
import com.dance.street.game.domain.TReferee;
import com.dance.street.game.domain.TRefereeStage;
import com.dance.street.game.domain.TRoundScore;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.bo.ScoreEntryBo;
import com.dance.street.game.domain.bo.StageRefereeBo;
import com.dance.street.game.domain.bo.SubmitResultBo;
import com.dance.street.game.domain.vo.MatchResultVo;
import com.dance.street.game.domain.vo.ParticipantResultVo;
import com.dance.street.game.domain.vo.StageCompleteVo;
import com.dance.street.game.mapper.TCompetitorMapper;
import com.dance.street.game.mapper.TMatchMapper;
import com.dance.street.game.mapper.TMatchParticipantMapper;
import com.dance.street.game.mapper.TMatchRefereeMapper;
import com.dance.street.game.mapper.TMatchRoundMapper;
import com.dance.street.game.mapper.TRefereeMapper;
import com.dance.street.game.mapper.TRefereeStageMapper;
import com.dance.street.game.mapper.TRoundScoreMapper;
import com.dance.street.game.mapper.TStageMapper;
import com.dance.street.game.roster.StageRosterService;
import com.dance.street.game.service.ITRefereeStageService;
import com.dance.street.game.service.RefereeSseNotifier;
import com.dance.street.game.service.TournamentEventNotifier;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Collection;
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
 * 赛段黑盒通用抽象基类。
 *
 * <p>只承载<b>所有赛制真正共享</b>的两部分内容:</p>
 * <ol>
 *   <li>黑盒对外的标准生命周期入口({@code initializeSeeds / generateMatches / start / settle / resetMatches});</li>
 *   <li>子类内部建场、建轮、落座、删场、算分回写、未判完整度核对的通用 {@code protected} 数据库积木。</li>
 * </ol>
 * <p>属于某个特定赛制自己的行为(如海选分圈与连环加赛、排名多维算分、淘汰赛 BO 多局/轮空/取消开始、
 * 擂台队列回放、自由对抗手动排战)全部封装在各自子包内部,不在本基类造伪统一钩子。</p>
 */
public abstract class AbstractStage {

    private static final ObjectMapper RAW_MAPPER = new ObjectMapper();

    public static final Comparator<TCompetitor> DEFAULT_SEED_COMPARATOR = Comparator
        .comparing(TCompetitor::getSeedRank, Comparator.nullsLast(Comparator.naturalOrder()))
        .thenComparingInt(c -> parseCompetitorNumber(c.getNumber()))
        .thenComparing(TCompetitor::getId, Comparator.nullsLast(Comparator.naturalOrder()));

    @Autowired
    protected TStageMapper stageMapper;
    @Autowired
    protected TCompetitorMapper competitorMapper;
    @Autowired
    protected TMatchMapper matchMapper;
    @Autowired
    protected TMatchRoundMapper matchRoundMapper;
    @Autowired
    protected TMatchParticipantMapper participantMapper;
    @Autowired
    protected TMatchRefereeMapper matchRefereeMapper;
    @Autowired
    protected TRoundScoreMapper roundScoreMapper;
    @Autowired
    protected TRefereeMapper refereeMapper;
    @Autowired
    protected TRefereeStageMapper refereeStageMapper;
    @Autowired
    protected ITRefereeStageService refereeStageService;
    @Autowired
    protected StageRosterService rosterService;
    @Autowired
    protected RefereeSseNotifier refereeSseNotifier;
    @Autowired
    protected TournamentEventNotifier tournamentEventNotifier;

    // ==================== 1. 黑盒标准生命周期协议 ====================

    /** 本赛段黑盒对应的赛制类型。 */
    public abstract StageModeEnum mode();

    /** 配置更新前校验(默认无额外限制)。 */
    public void onConfigUpdating(TStage patch, TStage oldStage) {
    }

    /** 配置落库后动作:新建赛段默认绑定本赛事全部裁判。 */
    public void onConfigSaved(TStage savedStage, boolean newlyCreated) {
        if (newlyCreated) {
            assignTournamentRefereesByDefault(savedStage);
        }
    }

    /**
     * 初始化锁名单时的默认排序与号位补齐。
     *
     * <p>已有 seedRank 必须原样保留(首赛段稀疏签到号和下游中间态空位都不能被压平)；
     * 仅给 seedRank 为空的行分配最小空闲号位。</p>
     */
    public void initializeSeeds(List<TCompetitor> comps) {
        comps.sort(seedComparator());
        Set<Long> usedSeats = new HashSet<>();
        comps.forEach(c -> {
            if (c.getSeedRank() != null) {
                usedSeats.add(c.getSeedRank());
            }
        });
        long nextSeat = 1L;
        List<Map<String, Object>> seedItems = new ArrayList<>();
        for (TCompetitor c : comps) {
            if (c.getSeedRank() != null) {
                continue;
            }
            while (usedSeats.contains(nextSeat)) {
                nextSeat++;
            }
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

    protected Comparator<TCompetitor> seedComparator() {
        return DEFAULT_SEED_COMPARATOR;
    }

    /** 生成本赛段对阵:各赛制子类在自身内部自顶向下实现。 */
    public abstract void generateMatches(TStage stage, String ruleConfigOverride, Runnable autoInit);

    /** 开赛前置检查(在自动初始化/自动建场之前执行)。 */
    public void checkBeforeStart(TStage stage) {
    }

    /** 场次就绪后、切入 GAMING 状态前的检查。 */
    public void checkAfterMatchesReady(TStage stage) {
    }

    /** 赛段切入 GAMING 后的场次推进:默认把所有未结算场次同步推入 GAMING。 */
    public void onStageStarted(TStage stage) {
        transitionUnsettledMatches(stage.getId(), StageConstants.MATCH_GAMING);
    }

    /** 黑盒出口:核对本赛段判罚完整度,产出有序 finalRank 与晋级/淘汰状态写入 TCompetitor。 */
    public abstract StageCompleteVo settle(TStage stage);

    /** 重置赛段为草稿时清理黑盒内部场次:默认级联删除全部场次。 */
    public void resetMatches(TStage stage, boolean entryStage, List<TMatch> matches) {
        deleteMatches(matches.stream().map(TMatch::getId).toList());
    }

    /** 提交属于本赛段的场次判分/胜负结果。 */
    public abstract MatchResultVo submitMatchResult(TMatch match, TStage stage,
                                                    SubmitResultBo bo, LongConsumer completeStageCallback);

    /** 导播台手动确认公布本赛段某场次的暂存结果(MANUAL 模式)。 */
    public MatchResultVo publishMatchResult(TMatch match, TStage stage) {
        throw new ServiceException("当前赛制不支持手动公布单场结果");
    }

    // ==================== 2. 子类共用的 Match / Round / Slot / Score 数据库积木 ====================

    protected TStage requireStage(Long stageId) {
        if (stageId == null) {
            throw new ServiceException("赛段ID不能为空");
        }
        TStage stage = stageMapper.selectById(stageId);
        if (stage == null) {
            throw new ServiceException("赛段不存在");
        }
        return stage;
    }

    protected TStage requireModeStage(Long stageId, String mismatchMessage) {
        TStage stage = requireStage(stageId);
        if (StageModeEnum.require(stage.getStageMode()) != mode()) {
            throw new ServiceException(mismatchMessage);
        }
        return stage;
    }

    /** 生成对阵前的通用守卫与规则覆盖写入;返回是否存在需要在建新场前清理的未开赛旧场次。 */
    protected boolean prepareMatchRegeneration(TStage stage, String ruleConfigOverride) {
        if (StageConstants.STAGE_SETTLED.equals(stage.getStatus())
            || StageConstants.STAGE_DISCARD.equals(stage.getStatus())) {
            throw new ServiceException("赛段[{}]已结束,无法生成对阵", stage.getName());
        }
        boolean hasOldMatches = matchMapper.selectCount(
            Wrappers.<TMatch>lambdaQuery().eq(TMatch::getStageId, stage.getId())) > 0;
        if (hasOldMatches && matchMapper.selectCount(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stage.getId())
            .ne(TMatch::getStatus, StageConstants.MATCH_PENDING)) > 0) {
            throw new ServiceException("赛段对阵已生成且已有场次开始,无法重新生成;如需重排请先重置为草稿");
        }
        if (StringUtils.isNotBlank(ruleConfigOverride)) {
            stage.setRuleConfig(ruleConfigOverride);
            stageMapper.updateById(stage);
        }
        return hasOldMatches;
    }

    protected void clearStageMatches(Long stageId) {
        List<Long> oldMatchIds = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
                .eq(TMatch::getStageId, stageId).select(TMatch::getId))
            .stream().map(TMatch::getId).filter(Objects::nonNull).toList();
        deleteMatches(oldMatchIds);
    }

    protected List<TCompetitor> activeCompetitorsOf(Long stageId) {
        return competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
            .eq(TCompetitor::getStageId, stageId)
            .ne(TCompetitor::getOutcomeStatus, OutcomeStatusEnum.WITHDRAWN.getCode()));
    }

    /** 创建场次并成套建立第 1 回合(roundSequence=1,与场次同初始状态)。 */
    protected TMatch createMatchWithFirstRound(TStage stage, String name, String zone,
                                               long row, long col, String matchMode, String initialStatus) {
        TMatch m = new TMatch();
        m.setTournamentId(stage.getTournamentId());
        m.setTenantId(stage.getTenantId());
        m.setStageId(stage.getId());
        m.setName(name);
        m.setDisplayZone(zone);
        m.setDisplayRow(row);
        m.setDisplayCol(col);
        m.setStatus(initialStatus);
        m.setMatchMode(matchMode);
        m.setMatchType(StageConstants.MATCH_TYPE_NORMAL);
        matchMapper.insert(m);

        TMatchRound round = new TMatchRound();
        round.setTournamentId(stage.getTournamentId());
        round.setTenantId(stage.getTenantId());
        round.setMatchId(m.getId());
        round.setRoundSequence(1L);
        round.setStatus(initialStatus);
        matchRoundMapper.insert(round);
        return m;
    }

    protected void insertParticipantSlot(TMatch match, long slotIndex, Long competitorId, String slotKind) {
        TMatchParticipant p = new TMatchParticipant();
        p.setTournamentId(match.getTournamentId());
        p.setTenantId(match.getTenantId());
        p.setMatchId(match.getId());
        p.setCompetitorId(competitorId);
        p.setDisplaySlotIndex(slotIndex);
        p.setSlotKind(slotKind);
        p.setOutcomeStatus(MatchOutcomeEnum.PENDING.getCode());
        participantMapper.insert(p);
    }

    /** 级联删除一组场次及其下属轮次、打分明细、参赛槽位与场次裁判绑定。 */
    public void deleteMatches(List<Long> rawMatchIds) {
        if (rawMatchIds == null || rawMatchIds.isEmpty()) {
            return;
        }
        List<Long> matchIds = rawMatchIds.stream().filter(Objects::nonNull).distinct().toList();
        if (matchIds.isEmpty()) {
            return;
        }
        List<Long> roundIds = matchRoundMapper.selectList(Wrappers.<TMatchRound>lambdaQuery()
                .in(TMatchRound::getMatchId, matchIds).select(TMatchRound::getId))
            .stream().map(TMatchRound::getId).filter(Objects::nonNull).toList();
        if (!roundIds.isEmpty()) {
            roundScoreMapper.delete(Wrappers.<TRoundScore>lambdaQuery().in(TRoundScore::getRoundId, roundIds));
        }
        participantMapper.delete(Wrappers.<TMatchParticipant>lambdaQuery().in(TMatchParticipant::getMatchId, matchIds));
        matchRefereeMapper.delete(Wrappers.<TMatchReferee>lambdaQuery().in(TMatchReferee::getMatchId, matchIds));
        matchRoundMapper.delete(Wrappers.<TMatchRound>lambdaQuery().in(TMatchRound::getMatchId, matchIds));
        matchMapper.deleteByIds(matchIds);
    }

    /** 取场次当前生效轮;若尚无任何轮次则补建第 1 轮。 */
    public TMatchRound currentRound(TMatch match) {
        List<TMatchRound> rounds = matchRoundMapper.selectList(Wrappers.<TMatchRound>lambdaQuery()
            .eq(TMatchRound::getMatchId, match.getId())
            .orderByAsc(TMatchRound::getRoundSequence));
        TMatchRound current = pickCurrentRound(rounds, match.getStatus());
        if (current != null) {
            return current;
        }
        TMatchRound round = new TMatchRound();
        round.setTournamentId(match.getTournamentId());
        round.setMatchId(match.getId());
        round.setTenantId(match.getTenantId());
        round.setRoundSequence(1L);
        round.setStatus(StageConstants.MATCH_GAMING);
        matchRoundMapper.insert(round);
        return round;
    }

    public static TMatchRound pickCurrentRound(List<TMatchRound> rounds, String matchStatus) {
        if (rounds == null || rounds.isEmpty()) {
            return null;
        }
        if (StageConstants.MATCH_SETTLED.equals(matchStatus)) {
            TMatchRound lastSettled = null;
            for (TMatchRound round : rounds) {
                if (StageConstants.MATCH_SETTLED.equals(round.getStatus())) {
                    lastSettled = round;
                }
            }
            return lastSettled != null ? lastSettled : rounds.get(rounds.size() - 1);
        }
        for (TMatchRound round : rounds) {
            if (StageConstants.MATCH_GAMING.equals(round.getStatus())) {
                return round;
            }
        }
        for (TMatchRound round : rounds) {
            if (!StageConstants.MATCH_SETTLED.equals(round.getStatus())) {
                return round;
            }
        }
        return rounds.get(rounds.size() - 1);
    }

    public void setMatchStatus(Long matchId, String status) {
        TMatch upd = new TMatch();
        upd.setId(matchId);
        upd.setStatus(status);
        matchMapper.updateById(upd);
        if (matchId != null) {
            TMatchRound roundUpd = new TMatchRound();
            roundUpd.setStatus(status);
            matchRoundMapper.update(roundUpd, Wrappers.<TMatchRound>lambdaUpdate()
                .eq(TMatchRound::getMatchId, matchId));
        }
    }

    protected void transitionUnsettledMatches(Long stageId, String targetStatus) {
        for (TMatch m : matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .orderByAsc(TMatch::getDisplayRow)
            .orderByAsc(TMatch::getDisplayCol)
            .orderByAsc(TMatch::getId))) {
            if (!StageConstants.MATCH_SETTLED.equals(m.getStatus())) {
                setMatchStatus(m.getId(), targetStatus);
            }
        }
    }

    protected void markMatchSettled(TMatch match) {
        setMatchStatus(match.getId(), StageConstants.MATCH_SETTLED);
        refereeSseNotifier.notifyMatch(match.getStageId(), match.getId(), "match");
        tournamentEventNotifier.notify(match.getTournamentId(), match.getStageId(), match.getId(), "match");
    }

    public void writeCompetitorResult(Long competitorId, String outcome, Long finalRank) {
        if (competitorId == null) {
            return;
        }
        TCompetitor upd = new TCompetitor();
        upd.setId(competitorId);
        upd.setOutcomeStatus(outcome);
        upd.setFinalRank(finalRank);
        competitorMapper.updateById(upd);
    }

    protected List<Long> competitorIdsOf(Long matchId) {
        return participantMapper.selectList(
                Wrappers.<TMatchParticipant>lambdaQuery().eq(TMatchParticipant::getMatchId, matchId))
            .stream().map(TMatchParticipant::getCompetitorId).filter(Objects::nonNull).toList();
    }

    protected Map<Long, TCompetitor> competitorMap(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        List<Long> clean = ids.stream().filter(Objects::nonNull).distinct().toList();
        return clean.isEmpty() ? Map.of() : competitorMapper.selectByIds(clean).stream()
            .collect(Collectors.toMap(TCompetitor::getId, c -> c, (a, b) -> a));
    }

    protected void batchWriteParticipantScores(Long matchId, List<MatchScoreResult> results, boolean writeOutcome) {
        if (matchId == null || results == null || results.isEmpty()) {
            return;
        }
        Map<Long, Long> partIdByComp = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
                .eq(TMatchParticipant::getMatchId, matchId)
                .isNotNull(TMatchParticipant::getCompetitorId)
                .select(TMatchParticipant::getId, TMatchParticipant::getCompetitorId))
            .stream()
            .filter(p -> p.getCompetitorId() != null)
            .collect(Collectors.toMap(TMatchParticipant::getCompetitorId, TMatchParticipant::getId, (a, b) -> a));
        List<Map<String, Object>> items = new ArrayList<>();
        for (MatchScoreResult r : results) {
            Long partId = r.getCompetitorId() == null ? null : partIdByComp.get(r.getCompetitorId());
            if (partId == null) {
                continue;
            }
            Map<String, Object> item = new HashMap<>();
            item.put("id", partId);
            item.put("scoreValue", r.getScoreValue());
            item.put("rankInMatch", r.getRankInMatch() == null ? null : r.getRankInMatch().longValue());
            item.put("outcomeStatus", writeOutcome ? r.getOutcomeStatus() : null);
            item.put("writeOutcome", writeOutcome && r.getOutcomeStatus() != null);
            items.add(item);
        }
        if (!items.isEmpty()) {
            participantMapper.batchWriteScores(items);
        }
    }

    public Set<Long> expectedRefereeIds(TMatch match) {
        if (match == null || match.getId() == null) {
            return Set.of();
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (TMatchReferee r : matchRefereeMapper.selectList(
            Wrappers.<TMatchReferee>lambdaQuery().eq(TMatchReferee::getMatchId, match.getId()))) {
            if (r.getRefereeId() != null) {
                ids.add(r.getRefereeId());
            }
        }
        if (!ids.isEmpty()) {
            return ids;
        }
        if (match.getStageId() != null) {
            for (TRefereeStage r : refereeStageMapper.selectList(
                Wrappers.<TRefereeStage>lambdaQuery().eq(TRefereeStage::getStageId, match.getStageId()))) {
                if (r.getRefereeId() != null) {
                    ids.add(r.getRefereeId());
                }
            }
        }
        return ids;
    }

    public int requiredRefereeCount(TMatch match) {
        return Math.max(1, expectedRefereeIds(match).size());
    }

    public List<String> unjudgedScoredNames(Long stageId) {
        if (stageId == null) {
            return List.of();
        }
        List<TMatch> pending = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .eq(TMatch::getStatus, StageConstants.MATCH_GAMING)
            .in(TMatch::getMatchMode, MatchModeEnum.VOTING.getCode(), MatchModeEnum.RANKING.getCode())
            .orderByAsc(TMatch::getDisplayRow)
            .orderByAsc(TMatch::getId));
        return unjudgedNames(pending);
    }

    public List<String> unjudgedNames(List<TMatch> pendingMatches) {
        if (pendingMatches == null || pendingMatches.isEmpty()) {
            return List.of();
        }
        List<TMatch> started = pendingMatches.stream()
            .filter(m -> StageConstants.MATCH_GAMING.equals(m.getStatus()))
            .toList();
        List<Long> pendingIds = started.stream().map(TMatch::getId).filter(Objects::nonNull).toList();
        if (pendingIds.isEmpty()) {
            return List.of();
        }
        List<TMatchParticipant> parts = participantMapper.selectList(
            Wrappers.<TMatchParticipant>lambdaQuery()
                .in(TMatchParticipant::getMatchId, pendingIds)
                .isNotNull(TMatchParticipant::getCompetitorId));
        if (parts.isEmpty()) {
            return List.of();
        }
        Map<Long, TCompetitor> compMap = competitorMap(parts.stream()
            .map(TMatchParticipant::getCompetitorId).filter(Objects::nonNull).distinct().toList());

        Map<Long, Long> roundToMatch = new HashMap<>();
        matchRoundMapper.selectList(Wrappers.<TMatchRound>lambdaQuery()
                .in(TMatchRound::getMatchId, pendingIds)
                .select(TMatchRound::getId, TMatchRound::getMatchId))
            .forEach(r -> {
                if (r.getId() != null) {
                    roundToMatch.put(r.getId(), r.getMatchId());
                }
            });

        Map<String, Set<Long>> scoredReferees = new HashMap<>();
        if (!roundToMatch.isEmpty()) {
            roundScoreMapper.selectList(Wrappers.<TRoundScore>lambdaQuery()
                    .in(TRoundScore::getRoundId, roundToMatch.keySet())
                    .isNotNull(TRoundScore::getRefereeId)
                    .select(TRoundScore::getRoundId, TRoundScore::getCompetitorId, TRoundScore::getRefereeId))
                .forEach(rs -> {
                    Long mid = rs.getRoundId() == null ? null : roundToMatch.get(rs.getRoundId());
                    if (mid != null && rs.getCompetitorId() != null) {
                        scoredReferees.computeIfAbsent(mid + ":" + rs.getCompetitorId(), k -> new HashSet<>())
                            .add(rs.getRefereeId());
                    }
                });
        }

        Map<Long, List<TMatchParticipant>> partsByMatch = parts.stream()
            .filter(p -> p.getMatchId() != null)
            .collect(Collectors.groupingBy(TMatchParticipant::getMatchId));
        List<String> unjudged = new ArrayList<>();
        for (TMatch match : started) {
            int required = requiredRefereeCount(match);
            for (TMatchParticipant p : partsByMatch.getOrDefault(match.getId(), List.of())) {
                Long cid = p.getCompetitorId();
                if (cid == null) continue;
                if (scoredReferees.getOrDefault(match.getId() + ":" + cid, Set.of()).size() >= required) {
                    continue;
                }
                TCompetitor c = compMap.get(cid);
                if (c != null && OutcomeStatusEnum.WITHDRAWN.getCode().equals(c.getOutcomeStatus())) {
                    continue;
                }
                String name = c != null && c.getName() != null ? c.getName() : ("选手" + cid);
                if (!unjudged.contains(name)) {
                    unjudged.add(name);
                }
            }
        }
        return unjudged;
    }

    protected void assignTournamentRefereesByDefault(TStage stage) {
        if (stage == null || stage.getId() == null || stage.getTournamentId() == null) {
            return;
        }
        List<Long> refereeIds = refereeMapper.selectList(Wrappers.<TReferee>lambdaQuery()
                .eq(TReferee::getTournamentId, stage.getTournamentId()).select(TReferee::getId))
            .stream().map(TReferee::getId).filter(Objects::nonNull).distinct().toList();
        if (refereeIds.isEmpty()) {
            return;
        }
        StageRefereeBo bo = new StageRefereeBo();
        bo.setStageId(stage.getId());
        bo.setTournamentId(stage.getTournamentId());
        bo.setRefereeIds(refereeIds);
        refereeStageService.assignReferees(bo);
    }

    // ==================== 3. 通用静态工具 ====================

    /** 赛段计划晋级人数:顶层 advanceCount 优先 → knockout.advanceCount → teamCountEnd → 1。 */
    @SuppressWarnings("unchecked")
    public static int readStageAdvanceCount(TStage stage) {
        if (stage == null) {
            return 0;
        }
        RuleConfigHolder rc = RuleConfigParser.parse(stage.getRuleConfig());
        Integer advanceCount = null;
        if (rc != null && rc.getKnockout() != null && rc.getKnockout().getAdvanceCount() != null) {
            advanceCount = rc.getKnockout().getAdvanceCount();
        }
        try {
            Map<String, Object> raw = RAW_MAPPER.readValue(stage.getRuleConfig(), Map.class);
            if (raw != null && raw.containsKey("advanceCount")) {
                advanceCount = ((Number) raw.get("advanceCount")).intValue();
            }
        } catch (Exception ignored) {
        }
        if (advanceCount == null) {
            Long end = stage.getTeamCountEnd();
            advanceCount = end != null && end > 0 ? end.intValue() : 1;
        }
        return advanceCount;
    }

    /** 参赛号码牌解析为数值排序键(非纯数字排末尾)。 */
    public static int parseCompetitorNumber(String number) {
        if (number == null || number.isBlank()) {
            return Integer.MAX_VALUE;
        }
        try {
            return Integer.parseInt(number.trim());
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }

    public static TRoundScore buildScoreEntry(TMatch match, Long roundId, Long competitorId, Long refereeId,
                                              ScoreEntryBo se) {
        TRoundScore rs = new TRoundScore();
        rs.setTournamentId(match.getTournamentId());
        rs.setRoundId(roundId);
        rs.setTenantId(match.getTenantId());
        rs.setCompetitorId(competitorId);
        rs.setRefereeId(refereeId);
        rs.setScore(se.getScore());
        rs.setDimension(StringUtils.isNotBlank(se.getDimension()) ? se.getDimension() : StageConstants.DIMENSION_MAIN);
        rs.setAction(StringUtils.isNotBlank(se.getAction()) ? se.getAction() : StageConstants.SCORE_ACTION_SCORE);
        return rs;
    }

    public static MatchResultVo toResultVo(Long matchId, String status, List<MatchScoreResult> results) {
        MatchResultVo vo = new MatchResultVo();
        vo.setMatchId(matchId);
        vo.setStatus(status);
        vo.setParticipants(results.stream().map(r -> {
            ParticipantResultVo p = new ParticipantResultVo();
            p.setCompetitorId(r.getCompetitorId());
            p.setScoreValue(r.getScoreValue());
            p.setRankInMatch(r.getRankInMatch());
            p.setOutcomeStatus(r.getOutcomeStatus());
            return p;
        }).toList());
        return vo;
    }
}
