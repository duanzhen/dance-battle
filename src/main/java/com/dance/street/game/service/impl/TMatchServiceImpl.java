package com.dance.street.game.service.impl;

import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.mybatis.core.page.PageQuery;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import com.dance.street.game.domain.bo.TMatchBo;
import com.dance.street.game.domain.vo.TMatchVo;
import com.dance.street.game.domain.vo.TeamMemberVo;
import com.dance.street.game.roster.StageRosterService;
import com.dance.street.game.domain.vo.MatchRoundScoreVo;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TMatchReferee;
import com.dance.street.game.domain.TMatchRound;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TReferee;
import com.dance.street.game.domain.TRoundScore;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.mapper.TMatchMapper;
import com.dance.street.game.mapper.TMatchParticipantMapper;
import com.dance.street.game.mapper.TMatchRefereeMapper;
import com.dance.street.game.mapper.TMatchRoundMapper;
import com.dance.street.game.mapper.TCompetitorMapper;
import com.dance.street.game.mapper.TRefereeMapper;
import com.dance.street.game.mapper.TRoundScoreMapper;
import com.dance.street.game.mapper.TStageMapper;
import com.dance.street.game.service.ITMatchService;
import com.dance.street.game.service.ITRefereeStageService;
import com.dance.street.game.stage.AbstractStage;
import com.dance.street.game.stage.audition.AuditionStage;
import com.dance.street.game.common.DimensionConfig;
import com.dance.street.game.stage.PromotionTarget;
import com.dance.street.game.stage.RuleConfigHolder;
import com.dance.street.game.stage.RuleConfigParser;
import com.dance.street.game.match.ScorePublishState;
import com.dance.street.game.common.ScoringConfig;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.match.MatchFormat;
import com.dance.street.game.common.enums.AggregateRuleEnum;
import com.dance.street.game.common.enums.StageModeEnum;
import com.dance.street.game.common.ScoreAggregator;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Collection;
import java.util.Comparator;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.transaction.annotation.Transactional;
import org.dromara.common.core.exception.ServiceException;

/**
 * 比赛场次Service业务层处理
 *
 * @author duane
 * @date 2026-01-06
 */
@Slf4j
@RequiredArgsConstructor
@Service
public class TMatchServiceImpl implements ITMatchService {

    private final StageRosterService rosterService;
    private final TMatchMapper baseMapper;
    private final TMatchParticipantMapper matchParticipantMapper;
    private final TMatchRefereeMapper matchRefereeMapper;
    private final TCompetitorMapper competitorMapper;
    private final TMatchRoundMapper matchRoundMapper;
    private final TRoundScoreMapper roundScoreMapper;
    private final TRefereeMapper refereeMapper;
    private final TStageMapper stageMapper;
    private final ITRefereeStageService refereeStageService;
    /** 海选晋级人数展示口径(与结算同一套) */
    private final AuditionStage auditionStage;

    /**
     * 查询比赛场次
     *
     * @param id 主键
     * @return 比赛场次
     */
    @Override
    public TMatchVo queryById(Long id){
        TMatchVo vo = baseMapper.selectVoById(id);
        // 与列表一致:补齐左右方名称/胜负、裁判判罚(refereeVotes)、各轮判罚明细(roundVotes),
        // 供大屏「当前场次」等实时展示每个裁判的红蓝判罚与最终结果
        if (vo != null) {
            fillMatchNames(List.of(vo));
        }
        return vo;
    }

    /**
     * 分页查询比赛场次列表
     *
     * @param bo        查询条件
     * @param pageQuery 分页参数
     * @return 比赛场次分页列表
     */
    @Override
    public TableDataInfo<TMatchVo> queryPageList(TMatchBo bo, PageQuery pageQuery) {
        LambdaQueryWrapper<TMatch> lqw = buildQueryWrapper(bo);
        Page<TMatchVo> result = baseMapper.selectVoPage(pageQuery.build(), lqw);
        fillMatchNames(result.getRecords());
        return TableDataInfo.build(result);
    }

    /**
     * 查询符合条件的比赛场次列表
     *
     * @param bo 查询条件
     * @return 比赛场次列表
     */
    @Override
    public List<TMatchVo> queryList(TMatchBo bo) {
        LambdaQueryWrapper<TMatch> lqw = buildQueryWrapper(bo);
        List<TMatchVo> list = baseMapper.selectVoList(lqw);
        fillMatchNames(list);
        return list;
    }

    /**
     * 填充场次左右参赛方名称(按 displaySlotIndex 槽位,0→left、1→right)。
     * 无参赛方(轮空/占位)时保持 null,由前端显示「待定/轮空」。
     */
    private void fillMatchNames(List<TMatchVo> matches) {
        if (matches == null || matches.isEmpty()) {
            return;
        }
        List<Long> matchIds = matches.stream().map(TMatchVo::getId).filter(Objects::nonNull).toList();
        if (matchIds.isEmpty()) {
            return;
        }
        List<TMatchParticipant> participants = matchParticipantMapper.selectList(
            Wrappers.<TMatchParticipant>lambdaQuery()
                .in(TMatchParticipant::getMatchId, matchIds)
                .orderByAsc(TMatchParticipant::getDisplaySlotIndex));
        List<Long> competitorIds = participants.stream()
            .map(TMatchParticipant::getCompetitorId).filter(Objects::nonNull).distinct().toList();
        List<TCompetitor> competitors = competitorIds.isEmpty() ? List.of()
            : competitorMapper.selectByIds(competitorIds);
        Map<Long, String> nameById = competitors.stream()
            .collect(Collectors.toMap(TCompetitor::getId, c -> c.getName() == null ? "" : c.getName(), (a, b) -> a));
        var teams = rosterService.teams(competitorIds, true);
        teams.forEach((id, team) -> nameById.computeIfPresent(id, (k, name) ->
            TeamMemberVo.displayName(team.stream().filter(p -> !p.captured()).toList(), name)));
        // 号码牌:导播台在海选赛段要按号喊人/对号(与名字同源,不多查一次)
        Map<Long, String> numberById = competitors.stream()
            .collect(Collectors.toMap(TCompetitor::getId, c -> c.getNumber() == null ? "" : c.getNumber(), (a, b) -> a));

        Map<Long, List<TMatchParticipant>> byMatch = participants.stream()
            .collect(Collectors.groupingBy(TMatchParticipant::getMatchId));
        for (TMatchVo vo : matches) {
            List<TMatchParticipant> parts = byMatch.get(vo.getId());
            if (parts == null || parts.isEmpty()) {
                continue;
            }
            String winnerName = null;
            TMatchParticipant left = parts.size() > 0 ? parts.get(0) : null;
            TMatchParticipant right = parts.size() > 1 ? parts.get(1) : null;
            if (left != null) {
                Long cid = left.getCompetitorId();
                vo.setLeftName(cid == null ? null : nameById.get(cid));
                vo.setLeftCompetitorId(cid);
                vo.setLeftSlotKind(left.getSlotKind());
                boolean leftWin = isWinner(left);
                vo.setLeftWin(leftWin);
                if (leftWin) {
                    winnerName = vo.getLeftName();
                }
            }
            if (right != null) {
                Long cid = right.getCompetitorId();
                vo.setRightName(cid == null ? null : nameById.get(cid));
                vo.setRightCompetitorId(cid);
                vo.setRightSlotKind(right.getSlotKind());
                boolean rightWin = isWinner(right);
                vo.setRightWin(rightWin);
                if (rightWin) {
                    winnerName = vo.getRightName();
                }
            }
            vo.setWinnerName(winnerName);
            var leftTeam = teams.getOrDefault(vo.getLeftCompetitorId(), List.of());
            var rightTeam = teams.getOrDefault(vo.getRightCompetitorId(), List.of());
            vo.setLeftMembers(leftTeam.stream().filter(p -> !p.captured()).toList());
            vo.setRightMembers(rightTeam.stream().filter(p -> !p.captured()).toList());
            vo.setCapturedPlayer(java.util.stream.Stream.concat(leftTeam.stream(), rightTeam.stream())
                .filter(TeamMemberVo::captured).findFirst().orElse(null));
        }

        // 逐选手赛制(海选/排名赛):补充上场名单(每名选手一项)与评分明细
        fillPerCompetitorRoundScores(matches, byMatch, nameById, numberById);

        // 公布模式 + 实时判罚投票
        fillPublishInfo(matches, byMatch);
        // 海选:本场(圈/加赛)晋级人数 + 本赛段共晋级人数(导播台展示)
        fillAuditionAdvanceInfo(matches);
        // 海选加赛:晋级方式(打分/手动指定) + 已指定人员
        fillAuditionTiebreakInfo(matches);
        // 淘汰赛:BO 局分(bestOf/需赢局数/当前局/已赢局数),供 MC 与大屏展示、提前确认
        fillSeriesInfo(matches);
        // 淘汰赛:本场各轮判罚明细(每轮参赛者取自 round_score,保底用场次左右位)
        fillKnockoutRoundVotes(matches, byMatch, nameById);
    }

    /**
     * 淘汰赛 BO 局分:本场 format 已写入时用本场;为空(尚未开赛)时用赛段默认。
     * 局分从每局判罚明细现算(不加字段)。左/右按场次槽位 0/1,胜局 = 该局该方得票多于对方;平局局双方都不计。
     */
    private void fillSeriesInfo(List<TMatchVo> matches) {
        if (matches == null || matches.isEmpty()) {
            return;
        }
        List<Long> stageIds = matches.stream().map(TMatchVo::getStageId).filter(Objects::nonNull).distinct().toList();
        if (stageIds.isEmpty()) {
            return;
        }
        Map<Long, TStage> stageById = stageMapper.selectByIds(stageIds).stream()
            .collect(Collectors.toMap(TStage::getId, s -> s, (a, b) -> a));
        List<TMatchVo> koMatches = matches.stream().filter(m -> {
            TStage stage = stageById.get(m.getStageId());
            return stage != null && StageModeEnum.require(stage.getStageMode()).knockout()
                && "STANDARD".equals(m.getMatchMode());
        }).toList();
        List<Long> matchIds = koMatches.stream().map(TMatchVo::getId).filter(Objects::nonNull).toList();
        List<TMatchRound> rounds = matchIds.isEmpty() ? List.of()
            : matchRoundMapper.selectList(Wrappers.<TMatchRound>lambdaQuery()
                .in(TMatchRound::getMatchId, matchIds)
                .orderByAsc(TMatchRound::getMatchId)
                .orderByAsc(TMatchRound::getRoundSequence));
        Map<Long, List<TMatchRound>> roundsByMatch = rounds.stream()
            .collect(Collectors.groupingBy(TMatchRound::getMatchId));
        List<Long> roundIds = rounds.stream().map(TMatchRound::getId).filter(Objects::nonNull).toList();
        Map<Long, List<TRoundScore>> votesByRound = roundIds.isEmpty() ? Map.of()
            : roundScoreMapper.selectList(Wrappers.<TRoundScore>lambdaQuery()
                    .in(TRoundScore::getRoundId, roundIds)
                    .eq(TRoundScore::getAction, StageConstants.SCORE_ACTION_VOTE))
                .stream().collect(Collectors.groupingBy(TRoundScore::getRoundId));
        for (TMatchVo vo : koMatches) {
            TStage stage = stageById.get(vo.getStageId());
            MatchFormat stageFmt = MatchFormat.of(stage.getRuleConfig());
            List<TMatchRound> roundList = roundsByMatch.getOrDefault(vo.getId(), List.of());
            MatchFormat fmt = MatchFormat.ofStored(vo.getFormat(), stageFmt);
            vo.setBestOf(fmt.maxGames());
            vo.setRequiredWins(fmt.requiredWins());
            int leftWins = 0;
            int rightWins = 0;
            for (TMatchRound r : roundList) {
                // 只有整局判完(所有应到裁判都判了)才计局分,避免一张票就把局分算进去
                if (!StageConstants.MATCH_SETTLED.equals(r.getStatus())) {
                    continue;
                }
                int lw = 0;
                int rw = 0;
                for (TRoundScore v : votesByRound.getOrDefault(r.getId(), List.of())) {
                    if (v.getScore() == null || v.getScore().compareTo(BigDecimal.ONE) != 0) {
                        continue;
                    }
                    if (Objects.equals(v.getCompetitorId(), vo.getLeftCompetitorId())) {
                        lw++;
                    } else if (Objects.equals(v.getCompetitorId(), vo.getRightCompetitorId())) {
                        rw++;
                    }
                }
                if (lw > rw) {
                    leftWins++;
                } else if (rw > lw) {
                    rightWins++;
                }
            }
            vo.setSeriesLeftWins(leftWins);
            vo.setSeriesRightWins(rightWins);
            // 整场胜负是否已定 + 当前局是否还在进行(提前确认可与"继续判下一局"并存)
            vo.setSeriesWinnerSide(leftWins >= fmt.requiredWins() ? "LEFT"
                : rightWins >= fmt.requiredWins() ? "RIGHT" : null);
            TMatchRound currentRound = AbstractStage.pickCurrentRound(roundList, vo.getStatus());
            vo.setCurrentGame(currentRound == null || currentRound.getRoundSequence() == null
                ? 1 : currentRound.getRoundSequence().intValue());
            vo.setCurrentRoundGaming(currentRound != null
                && StageConstants.MATCH_GAMING.equals(currentRound.getStatus()));
        }
    }

    /**
     * 参赛方是否本场胜者:显式判 WIN,或排名第 1 且已有分数。
     */
    private boolean isWinner(TMatchParticipant p) {
        if (p == null || p.getCompetitorId() == null) {
            return false;
        }
        return "WIN".equals(p.getOutcomeStatus())
            || (p.getRankInMatch() != null && p.getRankInMatch() == 1 && p.getScoreValue() != null);
    }

    /**
     * 逐选手赛制(海选/排名赛)场次补充上场名单与评分:每名选手一项,含累计总分与各裁判打分明细。
     * 非逐选手赛段不处理(避免多余查询)。
     *
     * <p>排名赛不分圈:整段只有一场,全员挂在该场;总分取参与方累计分
     * (由 {@code accumulateRankScores} 按多维度聚合的权威值),裁判明细按裁判汇总。</p>
     */
    private void fillPerCompetitorRoundScores(List<TMatchVo> matches,
                                              Map<Long, List<TMatchParticipant>> byMatch,
                                              Map<Long, String> nameById,
                                              Map<Long, String> numberById) {
        List<Long> stageIds = matches.stream().map(TMatchVo::getStageId).filter(Objects::nonNull).distinct().toList();
        if (stageIds.isEmpty()) {
            return;
        }
        List<TStage> stageList = stageMapper.selectByIds(stageIds);
        Map<Long, String> stageModeById = stageList.stream()
            .collect(Collectors.toMap(TStage::getId, TStage::getStageMode, (a, b) -> a));
        // 排名赛需要读本段评分维度配置(每维度一列展示);HashMap 允许 null 值
        Map<Long, String> stageRuleConfigById = new HashMap<>();
        for (TStage s : stageList) {
            stageRuleConfigById.put(s.getId(), s.getRuleConfig());
        }

        List<TMatchVo> perCompetitorMatches = matches.stream()
            .filter(m -> stageCap(stageModeById.get(m.getStageId())).perCompetitor())
            .toList();
        if (perCompetitorMatches.isEmpty()) {
            return;
        }
        List<Long> matchIds = perCompetitorMatches.stream().map(TMatchVo::getId).filter(Objects::nonNull).toList();

        // 本场当前回合:逐选手制一场一回合,全员共享;「谁在这场」由 participant(entry)承载
        List<TMatchRound> rounds = matchRoundMapper.selectList(
            Wrappers.<TMatchRound>lambdaQuery()
                .in(TMatchRound::getMatchId, matchIds)
                .orderByAsc(TMatchRound::getMatchId)
                .orderByAsc(TMatchRound::getRoundSequence));
        Map<Long, TMatchRound> roundByMatch = new HashMap<>();
        Map<Long, List<Long>> roundIdsByMatch = new HashMap<>();
        for (TMatchRound r : rounds) {
            roundByMatch.putIfAbsent(r.getMatchId(), r);
            roundIdsByMatch.computeIfAbsent(r.getMatchId(), k -> new ArrayList<>()).add(r.getId());
        }

        List<Long> roundIds = rounds.stream().map(TMatchRound::getId).filter(Objects::nonNull).toList();
        List<TRoundScore> allScores = roundIds.isEmpty() ? List.of()
            : roundScoreMapper.selectList(
                    Wrappers.<TRoundScore>lambdaQuery().in(TRoundScore::getRoundId, roundIds))
                .stream()
                .filter(s -> s.getCompetitorId() != null)
                .toList();
        // 打分明细按轮次归组,再按 competitor_id 区分到人
        Map<Long, List<TRoundScore>> scoresByRound = allScores.stream()
            .collect(Collectors.groupingBy(TRoundScore::getRoundId));

        // 应到评委:场次级绑定优先,没有时回落到赛段级。未开始打分也要作为列占位,
        // 不能等第一条 round_score 落库后才从实际分数里推断评委。
        Map<Long, List<Long>> stageRefereeIds = refereeStageService.getRefereeIdsByStageIds(stageIds);
        List<TMatchReferee> matchRefereeRows = matchIds.isEmpty() ? List.of()
            : matchRefereeMapper.selectList(Wrappers.<TMatchReferee>lambdaQuery()
                .in(TMatchReferee::getMatchId, matchIds));
        Map<Long, List<Long>> matchRefereeIdsByMatch = matchRefereeRows.stream()
            .filter(r -> r.getMatchId() != null && r.getRefereeId() != null)
            .collect(Collectors.groupingBy(TMatchReferee::getMatchId,
                Collectors.mapping(TMatchReferee::getRefereeId, Collectors.toList())));
        Map<Long, List<Long>> expectedRefereeIdsByMatch = new HashMap<>();
        for (TMatchVo vo : perCompetitorMatches) {
            List<Long> matchBound = matchRefereeIdsByMatch.getOrDefault(vo.getId(), List.of());
            List<Long> expected = matchBound.isEmpty()
                ? stageRefereeIds.getOrDefault(vo.getStageId(), List.of())
                : matchBound;
            expectedRefereeIdsByMatch.put(vo.getId(), expected.stream().filter(Objects::nonNull).distinct().toList());
        }

        Set<Long> refereeIds = new LinkedHashSet<>();
        allScores.stream().map(TRoundScore::getRefereeId).filter(Objects::nonNull).forEach(refereeIds::add);
        expectedRefereeIdsByMatch.values().forEach(refereeIds::addAll);
        Map<Long, String> refereeNameById = refereeIds.isEmpty() ? Map.of()
            : refereeMapper.selectByIds(refereeIds).stream()
                .collect(Collectors.toMap(TReferee::getId, TReferee::getName, (a, b) -> a));

        for (TMatchVo vo : perCompetitorMatches) {
            boolean rankStage = stageCap(stageModeById.get(vo.getStageId())).rank();
            RuleConfigHolder rankRc = rankStage ? RuleConfigParser.parse(stageRuleConfigById.get(vo.getStageId())) : null;
            // 上场名单 = 本场参赛行(按入场顺序),不再按「一人一轮」推导
            List<TMatchParticipant> partList = (byMatch.get(vo.getId()) == null
                ? List.<TMatchParticipant>of() : byMatch.get(vo.getId())).stream()
                .filter(p -> p.getCompetitorId() != null)
                .sorted(Comparator.comparingLong((TMatchParticipant p) ->
                    p.getDisplaySlotIndex() == null ? Long.MAX_VALUE : p.getDisplaySlotIndex())
                    .thenComparingLong(p -> p.getId() == null ? Long.MAX_VALUE : p.getId()))
                .toList();
            if (partList.isEmpty()) {
                continue;
            }
            TMatchRound round = roundByMatch.get(vo.getId());
            List<MatchRoundScoreVo> roundScores = new ArrayList<>();
            for (TMatchParticipant p : partList) {
                Long cid = p.getCompetitorId();
                // 本场所有回合里该选手的打分明细(正常一场一个回合;多回合残留时也不漏分)
                List<TRoundScore> rs = roundIdsByMatch.getOrDefault(vo.getId(), List.of()).stream()
                        .flatMap(rid -> scoresByRound.getOrDefault(rid, List.of()).stream())
                        .filter(s -> Objects.equals(s.getCompetitorId(), cid))
                        .toList();
                MatchRoundScoreVo item = buildPerCompetitorRoundItem(round, cid, rs,
                    nameById, numberById, p, refereeNameById,
                    expectedRefereeIdsByMatch.getOrDefault(vo.getId(), List.of()), rankStage, rankRc);
                // 展示序号取入场顺序(上场第几位),round 序号不再等于人
                item.setRoundSequence(p.getDisplaySlotIndex());
                roundScores.add(item);
            }
            vo.setRoundScores(roundScores);
        }
    }

    /**
     * 构建逐选手评分项:含累计总分与各裁判打分明细;结算后带出结果状态(晋级/淘汰)。
     *
     * <p>总分口径:<b>排名赛</b>取参与方累计分(多维度聚合的权威值,与结算/大屏同口径);
     * <b>海选</b>按打分明细现算(participant.score_value 只是提交时刷新的缓存,并发提交或
     * 一场残留多回合时可能只含部分裁判,不能作为展示口径)。</p>
     */
    private MatchRoundScoreVo buildPerCompetitorRoundItem(TMatchRound r, Long competitorId,
                                                          List<TRoundScore> scores,
                                                          Map<Long, String> nameById,
                                                          Map<Long, String> numberById,
                                                          TMatchParticipant p,
                                                          Map<Long, String> refereeNameById,
                                                          List<Long> expectedRefereeIds,
                                                          boolean rankStage,
                                                          RuleConfigHolder rankRc) {
        MatchRoundScoreVo item = new MatchRoundScoreVo();
        item.setRoundId(r == null ? null : r.getId());
        item.setRoundSequence(r == null ? null : r.getRoundSequence());
        item.setCompetitorId(competitorId);
        item.setCompetitorName(competitorId == null ? null : nameById.get(competitorId));
        item.setCompetitorNumber(competitorId == null ? null : numberById.get(competitorId));

        List<MatchRoundScoreVo.RefereeScore> refScores = new ArrayList<>();
        BigDecimal sum = BigDecimal.ZERO;
        if (scores != null) {
            if (rankStage) {
                // 排名赛:一个裁判有多个维度分 → 按裁判汇总(每个裁判一条),便于导播台看清谁还没交分
                Map<Long, BigDecimal> byReferee = new LinkedHashMap<>();
                for (TRoundScore s : scores) {
                    if (s.getScore() == null) {
                        continue;
                    }
                    byReferee.merge(s.getRefereeId() == null ? 0L : s.getRefereeId(), s.getScore(), BigDecimal::add);
                }
                LinkedHashSet<Long> orderedReferees = new LinkedHashSet<>(expectedRefereeIds);
                orderedReferees.addAll(byReferee.keySet());
                for (Long refId : orderedReferees) {
                    MatchRoundScoreVo.RefereeScore ref = new MatchRoundScoreVo.RefereeScore();
                    ref.setRefereeId(refId);
                    ref.setRefereeName(refereeNameById.get(refId));
                    ref.setScore(byReferee.get(refId));
                    ref.setScored(byReferee.containsKey(refId));
                    refScores.add(ref);
                }
            } else {
                for (TRoundScore s : scores) {
                    if (s.getScore() == null) {
                        continue;
                    }
                    sum = sum.add(s.getScore());
                    MatchRoundScoreVo.RefereeScore ref = new MatchRoundScoreVo.RefereeScore();
                    ref.setRefereeId(s.getRefereeId());
                    ref.setRefereeName(s.getRefereeId() == null ? null : refereeNameById.get(s.getRefereeId()));
                    ref.setScore(s.getScore());
                    ref.setScored(true);
                    refScores.add(ref);
                }
                Set<Long> scoredRefereeIds = refScores.stream()
                    .map(MatchRoundScoreVo.RefereeScore::getRefereeId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
                for (Long refId : expectedRefereeIds) {
                    if (refId == null || scoredRefereeIds.contains(refId)) {
                        continue;
                    }
                    MatchRoundScoreVo.RefereeScore ref = new MatchRoundScoreVo.RefereeScore();
                    ref.setRefereeId(refId);
                    ref.setRefereeName(refereeNameById.get(refId));
                    ref.setScored(false);
                    refScores.add(ref);
                }
            }
        }
        boolean hasSubmittedScore = refScores.stream().anyMatch(ref -> Boolean.TRUE.equals(ref.getScored()));
        item.setScore(rankStage
            ? (p == null ? null : p.getScoreValue())
            : (hasSubmittedScore ? sum : null));
        item.setRefereeScores(refScores.isEmpty() ? null : refScores);
        if (rankStage) {
            // 排名赛:按维度输出各子项聚合分(与 ScoreAggregator 第一步「同维度多裁判合并」同口径)
            item.setDimensions(buildDimensionScores(scores, rankRc, refereeNameById, expectedRefereeIds));
        }
        if (p != null && p.getOutcomeStatus() != null) {
            item.setOutcomeStatus(p.getOutcomeStatus());
        }
        return item;
    }

    /**
     * 排名赛单名选手的「各维度聚合分」:同维度多裁判先按 {@code refereeAggregateRule} 合并。
     * 按配置的维度顺序输出(未配置维度的历史数据按实际出现顺序追加);无人打分的维度为 null。
     */
    private List<MatchRoundScoreVo.DimensionScore> buildDimensionScores(List<TRoundScore> scores,
                                                                        RuleConfigHolder rc,
                                                                        Map<Long, String> refereeNameById,
                                                                        List<Long> expectedRefereeIds) {
        ScoringConfig sc = rc != null ? rc.getScoring() : null;
        AggregateRuleEnum refRule = AggregateRuleEnum.fromCode(sc != null ? sc.getRefereeAggregateRule() : null);
        BigDecimal trimRatio = sc != null ? sc.getTrimRatio() : null;
        List<DimensionConfig> dims = sc != null ? sc.getDimensions() : null;

        // 按维度分组(维度下可能有多名裁判的分)
        Map<String, List<TRoundScore>> byDim = new LinkedHashMap<>();
        if (scores != null) {
            for (TRoundScore s : scores) {
                if (s.getScore() == null) {
                    continue;
                }
                String dim = StringUtils.isNotBlank(s.getDimension()) ? s.getDimension() : StageConstants.DIMENSION_MAIN;
                byDim.computeIfAbsent(dim, k -> new ArrayList<>()).add(s);
            }
        }
        List<MatchRoundScoreVo.DimensionScore> out = new ArrayList<>();
        Set<String> used = new HashSet<>();
        if (dims != null) {
            for (DimensionConfig d : dims) {
                if (d == null || StringUtils.isBlank(d.getKey()) || !used.add(d.getKey())) {
                    continue;
                }
                out.add(dimensionItem(d.getKey(), d.getName(), byDim.get(d.getKey()), refRule, trimRatio,
                    refereeNameById, expectedRefereeIds));
            }
        }
        // 配置之外的维度(异常/旧数据)追加在末尾,避免丢分
        for (Map.Entry<String, List<TRoundScore>> e : byDim.entrySet()) {
            if (used.add(e.getKey())) {
                out.add(dimensionItem(e.getKey(), e.getKey(), e.getValue(), refRule, trimRatio,
                    refereeNameById, expectedRefereeIds));
            }
        }
        return out;
    }

    private MatchRoundScoreVo.DimensionScore dimensionItem(String key, String name, List<TRoundScore> rows,
                                                           AggregateRuleEnum refRule, BigDecimal trimRatio,
                                                           Map<Long, String> refereeNameById,
                                                           List<Long> expectedRefereeIds) {
        MatchRoundScoreVo.DimensionScore d = new MatchRoundScoreVo.DimensionScore();
        d.setKey(key);
        d.setName(name);
        // 同一裁判同一维度先合并(正常写路径已覆盖,这里兜底重复行)
        Map<Long, BigDecimal> byReferee = new LinkedHashMap<>();
        if (rows != null) {
            for (TRoundScore s : rows) {
                if (s.getScore() == null) {
                    continue;
                }
                byReferee.merge(s.getRefereeId() == null ? 0L : s.getRefereeId(), s.getScore(), BigDecimal::add);
            }
        }
        if (!byReferee.isEmpty()) {
            d.setScore(ScoreAggregator.aggregate(new ArrayList<>(byReferee.values()), refRule, trimRatio));
        }

        LinkedHashSet<Long> orderedReferees = new LinkedHashSet<>(expectedRefereeIds);
        orderedReferees.addAll(byReferee.keySet());
        List<MatchRoundScoreVo.RefereeScore> refScores = new ArrayList<>();
        for (Long refId : orderedReferees) {
            MatchRoundScoreVo.RefereeScore ref = new MatchRoundScoreVo.RefereeScore();
            ref.setRefereeId(refId);
            ref.setRefereeName(refereeNameById.get(refId));
            ref.setScore(byReferee.get(refId));
            ref.setScored(byReferee.containsKey(refId));
            refScores.add(ref);
        }
        d.setRefereeScores(refScores);
        return d;
    }

    /**
     * 填充公布模式与实时判罚投票(裁判端投票进度,供导播台实时查看)。
     */
    private void fillPublishInfo(List<TMatchVo> matches, Map<Long, List<TMatchParticipant>> byMatch) {
        if (matches == null || matches.isEmpty()) {
            return;
        }
        List<Long> stageIds = matches.stream().map(TMatchVo::getStageId).filter(Objects::nonNull).distinct().toList();
        Map<Long, String> publishModeByStage = new HashMap<>();
        Map<Long, String> stageModeById = new HashMap<>();
        if (!stageIds.isEmpty()) {
            for (TStage s : stageMapper.selectByIds(stageIds)) {
                publishModeByStage.put(s.getId(), readPublishMode(s));
                stageModeById.put(s.getId(), s.getStageMode());
            }
        }
        // 裁判分配一次批量取回:此前每个需要显示投票进度的场次都回查一次赛段裁判
        Map<Long, List<Long>> refereesByStage = stageIds.isEmpty() ? Map.of()
            : refereeStageService.getRefereeIdsByStageIds(stageIds);
        // 裁判姓名也一次批量取回(覆盖所有赛段),下面按场次填判罚明细时不再逐场 selectByIds
        Set<Long> allAssignedRefereeIds = refereesByStage.values().stream()
            .flatMap(List::stream).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> assignedRefereeNameById = allAssignedRefereeIds.isEmpty() ? Map.of()
            : refereeMapper.selectByIds(allAssignedRefereeIds).stream()
                .collect(Collectors.toMap(TReferee::getId, TReferee::getName, (a, b) -> a));
        // 需要统计投票的场次:STANDARD、进行中、公布模式非 DIRECTOR
        List<TMatchVo> votingMatches = matches.stream()
            .filter(m -> "STANDARD".equals(m.getMatchMode())
                && StageConstants.MATCH_GAMING.equals(m.getStatus())
                && !"DIRECTOR".equalsIgnoreCase(publishModeByStage.get(m.getStageId())))
            .toList();
        Set<Long> votingMatchIds = votingMatches.stream().map(TMatchVo::getId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, TMatchRound> latestRoundByMatch = new HashMap<>();
        Map<Long, List<TRoundScore>> votesByRound = Map.of();
        if (!votingMatches.isEmpty()) {
            List<TMatchRound> rounds = matchRoundMapper.selectList(
                Wrappers.<TMatchRound>lambdaQuery()
                    .in(TMatchRound::getMatchId, votingMatchIds)
                    .orderByAsc(TMatchRound::getMatchId)
                    .orderByAsc(TMatchRound::getRoundSequence));
            Map<Long, List<TMatchRound>> roundsByMatch = rounds.stream()
                .collect(Collectors.groupingBy(TMatchRound::getMatchId));
            for (var e : roundsByMatch.entrySet()) {
                latestRoundByMatch.put(e.getKey(), e.getValue().get(e.getValue().size() - 1));
            }
            List<Long> roundIds = latestRoundByMatch.values().stream().map(TMatchRound::getId).filter(Objects::nonNull).toList();
            if (!roundIds.isEmpty()) {
                votesByRound = roundScoreMapper.selectList(
                        Wrappers.<TRoundScore>lambdaQuery()
                            .in(TRoundScore::getRoundId, roundIds)
                            .eq(TRoundScore::getAction, StageConstants.SCORE_ACTION_VOTE))
                    .stream().collect(Collectors.groupingBy(TRoundScore::getRoundId));
            }
        }

        for (TMatchVo vo : matches) {
            vo.setPublishMode(publishModeByStage.get(vo.getStageId()));
            vo.setPendingPublish(ScorePublishState.pendingPublish(
                stageModeById.get(vo.getStageId()), vo.getStatus(), vo.getResultJson()));
            if (!votingMatchIds.contains(vo.getId())) {
                continue;
            }
            List<Long> assignedIds = refereesByStage.getOrDefault(vo.getStageId(), List.of());
            vo.setTotalReferees(assignedIds.size());
            if (assignedIds.isEmpty()) {
                continue;
            }
            TMatchRound round = latestRoundByMatch.get(vo.getId());
            if (round == null) {
                continue;
            }
            List<TRoundScore> votes = votesByRound.getOrDefault(round.getId(), List.of());
            long voted = votes.stream().map(TRoundScore::getRefereeId).filter(Objects::nonNull).distinct().count();
            vo.setVotedReferees((int) voted);
            List<TMatchParticipant> parts = byMatch.get(vo.getId());
            Long left = parts != null && parts.size() > 0 ? parts.get(0).getCompetitorId() : null;
            Long right = parts != null && parts.size() > 1 ? parts.get(1).getCompetitorId() : null;
            int leftVotes = 0, rightVotes = 0;
            Set<Long> drawReferees = new HashSet<>();
            for (TRoundScore v : votes) {
                if (v.getScore() == null) {
                    continue;
                }
                if (v.getScore().compareTo(java.math.BigDecimal.ONE) == 0) {
                    if (Objects.equals(v.getCompetitorId(), left)) {
                        leftVotes++;
                    } else if (Objects.equals(v.getCompetitorId(), right)) {
                        rightVotes++;
                    }
                } else if (v.getScore().compareTo(new java.math.BigDecimal("0.5")) == 0 && v.getRefereeId() != null) {
                    drawReferees.add(v.getRefereeId());
                }
            }
            vo.setLeftVotes(leftVotes);
            vo.setRightVotes(rightVotes);
            vo.setDrawVotes(drawReferees.size());

            // 各裁判判罚明细(一行一个裁判:红/蓝/平/未判)
            Map<Long, String> refNameById = assignedRefereeNameById;
            List<TMatchVo.RefereeVoteInfo> rvs = new ArrayList<>();
            for (Long rid : assignedIds) {
                TMatchVo.RefereeVoteInfo rv = new TMatchVo.RefereeVoteInfo();
                rv.setRefereeId(rid);
                rv.setRefereeName(refNameById.get(rid));
                String vote = null;
                for (TRoundScore v : votes) {
                    if (v.getRefereeId() == null || !v.getRefereeId().equals(rid) || v.getScore() == null) {
                        continue;
                    }
                    if (v.getScore().compareTo(java.math.BigDecimal.ONE) == 0) {
                        if (Objects.equals(v.getCompetitorId(), left)) {
                            vote = "LEFT";
                            break;
                        } else if (Objects.equals(v.getCompetitorId(), right)) {
                            vote = "RIGHT";
                            break;
                        }
                    } else if (v.getScore().compareTo(new java.math.BigDecimal("0.5")) == 0) {
                        vote = "DRAW";
                        break;
                    }
                }
                rv.setVote(vote);
                rv.setVoted(vote != null);
                rvs.add(rv);
            }
            vo.setRefereeVotes(rvs);
        }
    }

    private String readPublishMode(TStage stage) {
        RuleConfigHolder rc = RuleConfigParser.parse(stage.getRuleConfig());
        // 淘汰赛读 knockout.publishMode,擂台赛等读顶层 publishMode(统一在 RuleConfigHolder)
        return rc == null ? "AUTO" : rc.resolvePublishMode();
    }

    /**
     * 海选:给场次填「本场(本圈/加赛)晋级人数 / 本赛段共晋级人数 / 加赛轮次名」。
     *
     * <p>口径与结算一致(见 {@code AuditionSettler}):正式圈 = 本圈名额,
     * 加赛 = 本圈剩余名额。导播台要在圈卡片上直接告诉 MC "这一场晋级几个人"。</p>
     */
    /**
     * 海选加赛:晋级方式(SCORE=打分 / MANUAL=导播手动指定)与手动已指定人员,供导播台展示与指定。
     */
    private void fillAuditionTiebreakInfo(List<TMatchVo> matches) {
        List<TMatchVo> tbs = matches.stream()
            .filter(m -> StageConstants.MATCH_TYPE_TIEBREAKER.equals(m.getMatchType()))
            .toList();
        if (tbs.isEmpty()) {
            return;
        }
        List<Long> stageIds = tbs.stream().map(TMatchVo::getStageId).filter(Objects::nonNull).distinct().toList();
        Map<Long, TStage> stageById = stageIds.isEmpty() ? Map.of()
            : stageMapper.selectByIds(stageIds).stream()
                .collect(Collectors.toMap(TStage::getId, s -> s, (a, b) -> a));
        List<Long> matchIds = tbs.stream().map(TMatchVo::getId).filter(Objects::nonNull).toList();
        Map<Long, TMatch> matchById = matchIds.isEmpty() ? Map.of()
            : baseMapper.selectByIds(matchIds).stream()
                .collect(Collectors.toMap(TMatch::getId, m -> m, (a, b) -> a));
        for (TMatchVo vo : tbs) {
            TStage s = vo.getStageId() == null ? null : stageById.get(vo.getStageId());
            if (s == null || !StageModeEnum.AUDITION.getCode().equals(s.getStageMode())) {
                continue;
            }
            RuleConfigHolder rc = RuleConfigParser.parse(s.getRuleConfig());
            String mode = rc == null ? "SCORE" : rc.resolveTiebreakMode();
            vo.setTiebreakMode(mode);
            if ("MANUAL".equals(mode)) {
                TMatch m = matchById.get(vo.getId());
                vo.setDesignatedAdvanceIds(AuditionStage.readTiebreakResult(m == null ? null : m.getResultJson()));
            }
        }
    }

    private void fillAuditionAdvanceInfo(List<TMatchVo> matches) {
        if (matches == null || matches.isEmpty()) {
            return;
        }
        List<Long> stageIds = matches.stream().map(TMatchVo::getStageId)
            .filter(Objects::nonNull).distinct().toList();
        if (stageIds.isEmpty()) {
            return;
        }
        List<TStage> stages = stageMapper.selectByIds(stageIds);
        // 各海选赛段的全部场次一次取回后分组,替代逐赛段 selectList
        List<Long> auditionStageIds = stages.stream()
            .filter(s -> stageCap(s.getStageMode()).audition())
            .map(TStage::getId).toList();
        Map<Long, List<TMatch>> stageMatchesByStage = auditionStageIds.isEmpty() ? Map.of()
            : baseMapper.selectList(Wrappers.<TMatch>lambdaQuery()
                    .in(TMatch::getStageId, auditionStageIds))
                .stream()
                .filter(m -> m.getStageId() != null)
                .collect(Collectors.groupingBy(TMatch::getStageId));
        for (TStage stage : stages) {
            if (!stageCap(stage.getStageMode()).audition()) {
                continue;
            }
            List<TMatch> stageMatches = stageMatchesByStage.getOrDefault(stage.getId(), List.of());
            Map<Long, Integer> advanceByMatch = auditionStage.matchAdvanceCounts(stage, stageMatches);
            int stageTotal = auditionStage.stageAdvanceCount(stage);
            Map<Long, TMatch> matchById = stageMatches.stream()
                .collect(Collectors.toMap(TMatch::getId, m -> m, (a, b) -> a));
            for (TMatchVo vo : matches) {
                if (!stage.getId().equals(vo.getStageId())) {
                    continue;
                }
                vo.setStageAdvanceCount(stageTotal);
                vo.setAdvanceCount(advanceByMatch.getOrDefault(vo.getId(), 0));
                TMatch m = vo.getId() == null ? null : matchById.get(vo.getId());
                vo.setTiebreakerRound(m == null ? null : auditionStage.tiebreakerRoundName(m));
            }
        }
    }

    /**
     * 填充淘汰赛场次各轮判罚明细:每轮两名参赛者 + 每名裁判 LEFT/RIGHT/DRAW(未判为 null)。
     * 与 fillPublishInfo 的票型口径一致(1.0=判左/右胜,0.5=判平)。
     */
    private void fillKnockoutRoundVotes(List<TMatchVo> matches,
                                        Map<Long, List<TMatchParticipant>> byMatch,
                                        Map<Long, String> nameById) {
        if (matches == null || matches.isEmpty()) {
            return;
        }
        List<Long> stageIds = matches.stream().map(TMatchVo::getStageId).filter(Objects::nonNull).distinct().toList();
        if (stageIds.isEmpty()) {
            return;
        }
        Map<Long, String> stageModeById = stageMapper.selectByIds(stageIds).stream()
            .collect(Collectors.toMap(TStage::getId, TStage::getStageMode, (a, b) -> a));

        List<TMatchVo> koMatches = matches.stream()
            .filter(m -> stageCap(stageModeById.get(m.getStageId())).knockout()
                && "STANDARD".equals(m.getMatchMode()))
            .toList();
        if (koMatches.isEmpty()) {
            return;
        }
        List<Long> matchIds = koMatches.stream().map(TMatchVo::getId).filter(Objects::nonNull).toList();
        if (matchIds.isEmpty()) {
            return;
        }
        List<TMatchRound> rounds = matchRoundMapper.selectList(
            Wrappers.<TMatchRound>lambdaQuery()
                .in(TMatchRound::getMatchId, matchIds)
                .orderByAsc(TMatchRound::getMatchId)
                .orderByAsc(TMatchRound::getRoundSequence));
        if (rounds.isEmpty()) {
            return;
        }
        Map<Long, List<TMatchRound>> roundsByMatch = rounds.stream()
            .collect(Collectors.groupingBy(TMatchRound::getMatchId));
        List<Long> roundIds = rounds.stream().map(TMatchRound::getId).filter(Objects::nonNull).toList();
        Map<Long, List<TRoundScore>> votesByRound = roundIds.isEmpty() ? Map.of()
            : roundScoreMapper.selectList(
                    Wrappers.<TRoundScore>lambdaQuery()
                        .in(TRoundScore::getRoundId, roundIds)
                        .eq(TRoundScore::getAction, StageConstants.SCORE_ACTION_VOTE))
                .stream().collect(Collectors.groupingBy(TRoundScore::getRoundId));

        // 每赛段裁判名单 + 姓名
        Map<Long, List<Long>> refereeIdsByStage = new HashMap<>();
        for (TMatchVo vo : koMatches) {
            refereeIdsByStage.computeIfAbsent(vo.getStageId(),
                sid -> refereeStageService.getRefereeIdsByStageId(sid));
        }
        Set<Long> allRefereeIds = refereeIdsByStage.values().stream()
            .flatMap(List::stream).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> refNameById = allRefereeIds.isEmpty() ? Map.of()
            : refereeMapper.selectByIds(allRefereeIds).stream()
                .collect(Collectors.toMap(TReferee::getId, TReferee::getName, (a, b) -> a));

        for (TMatchVo vo : koMatches) {
            List<TMatchRound> roundList = roundsByMatch.get(vo.getId());
            if (roundList == null || roundList.isEmpty()) {
                continue;
            }
            List<TMatchParticipant> parts = byMatch.get(vo.getId());
            Long left = parts != null && !parts.isEmpty() ? parts.get(0).getCompetitorId() : null;
            Long right = parts != null && parts.size() > 1 ? parts.get(1).getCompetitorId() : null;
            List<Long> assigned = refereeIdsByStage.getOrDefault(vo.getStageId(), List.of());

            List<TMatchVo.RoundVoteInfo> roundVotes = new ArrayList<>();
            for (int i = 0; i < roundList.size(); i++) {
                TMatchRound r = roundList.get(i);
                List<TRoundScore> votes = votesByRound.getOrDefault(r.getId(), List.of());
                TMatchVo.RoundVoteInfo rv = new TMatchVo.RoundVoteInfo();
                rv.setRoundId(r.getId());
                rv.setRoundSequence(r.getRoundSequence());
                rv.setStatus(r.getStatus());
                // BO1 平局加赛轮:已结算且非最后一轮即平局局。
                // BO3/BO5 有胜局也会产生后续局,不能据此判平(局分见 seriesLeftWins/seriesRightWins)。
                boolean boSeries = vo.getBestOf() != null && vo.getBestOf() > 1;
                if (!boSeries && StageConstants.MATCH_SETTLED.equals(r.getStatus()) && i < roundList.size() - 1) {
                    rv.setOutcome("DRAW");
                }
                // 本轮实际参赛者:按设计取 round_score 中出现的 competitor(去重),
                // 尚无判罚记录时保底用场次左右参赛位
                List<Long> roundCompetitorIds = votes.stream()
                    .map(TRoundScore::getCompetitorId).filter(Objects::nonNull).distinct().toList();
                if (roundCompetitorIds.isEmpty()) {
                    List<Long> fallback = new ArrayList<>();
                    if (left != null) {
                        fallback.add(left);
                    }
                    if (right != null) {
                        fallback.add(right);
                    }
                    roundCompetitorIds = fallback;
                }
                // 按场次左右位排序(左→右),其余按出现顺序
                List<Long> ordered = new ArrayList<>(roundCompetitorIds);
                ordered.sort((a, b) -> {
                    int ra = Objects.equals(a, left) ? 0 : (Objects.equals(a, right) ? 1 : 2);
                    int rb = Objects.equals(b, left) ? 0 : (Objects.equals(b, right) ? 1 : 2);
                    return Integer.compare(ra, rb);
                });
                Long rLeft = ordered.isEmpty() ? null : ordered.get(0);
                Long rRight = ordered.size() > 1 ? ordered.get(1) : null;
                rv.setLeftName(rLeft == null ? null : nameById.get(rLeft));
                rv.setRightName(rRight == null ? null : nameById.get(rRight));
                // 单裁判赛事/历史数据:判罚可能未落库,已结算场次以场次胜者回显该裁判判罚,
                // 保证导播台展开后仍能看到红/蓝判定(DIRECTOR 模式由导播台判定,不回显)
                String fallbackVote = null;
                if (votes.isEmpty()
                    && StageConstants.MATCH_SETTLED.equals(vo.getStatus())
                    && assigned.size() == 1
                    && !"DIRECTOR".equalsIgnoreCase(vo.getPublishMode())) {
                    if (Boolean.TRUE.equals(vo.getLeftWin())) {
                        fallbackVote = "LEFT";
                    } else if (Boolean.TRUE.equals(vo.getRightWin())) {
                        fallbackVote = "RIGHT";
                    }
                }
                List<TMatchVo.RefereeVoteInfo> refVotes = new ArrayList<>();
                for (Long rid : assigned) {
                    TMatchVo.RefereeVoteInfo ref = new TMatchVo.RefereeVoteInfo();
                    ref.setRefereeId(rid);
                    ref.setRefereeName(refNameById.get(rid));
                    String v = interpretVote(votes, rid, rLeft, rRight);
                    String resolved = v != null ? v : fallbackVote;
                    ref.setVote(resolved);
                    ref.setVoted(resolved != null);
                    refVotes.add(ref);
                }
                rv.setRefereeVotes(refVotes);
                // 本轮胜方:与结算口径一致(左胜票>右胜票=LEFT,反之 RIGHT,否则 DRAW);
                // 全部裁判判完才定论;无判罚记录的已结算场次以场次胜者为该轮胜方
                int leftWins = 0, rightWins = 0;
                for (TRoundScore v : votes) {
                    if (v.getScore() == null) {
                        continue;
                    }
                    if (v.getScore().compareTo(java.math.BigDecimal.ONE) == 0) {
                        if (Objects.equals(v.getCompetitorId(), rLeft)) {
                            leftWins++;
                        } else if (Objects.equals(v.getCompetitorId(), rRight)) {
                            rightWins++;
                        }
                    }
                }
                long votedRefs = votes.stream().map(TRoundScore::getRefereeId)
                    .filter(Objects::nonNull).distinct().count();
                // 导播台直接判定(不经过裁判)会把本局判定写成 referee_id=0 的明细:
                // 这种局不能按"应到裁判是否投满"判断,只要有该明细就能定本局胜方。
                boolean directorJudged = votes.stream()
                    .anyMatch(v -> v.getRefereeId() != null && v.getRefereeId() == 0L);
                String winnerSide = null;
                if (directorJudged || (!assigned.isEmpty() && votedRefs >= assigned.size())) {
                    winnerSide = leftWins > rightWins ? "LEFT"
                        : rightWins > leftWins ? "RIGHT" : "DRAW";
                }
                // 兜底仅限 BO1:BO3/BO5 多局时不能用整场胜者给每一局贴上同一个结果
                if (winnerSide == null && StageConstants.MATCH_SETTLED.equals(vo.getStatus()) && !boSeries) {
                    if (Boolean.TRUE.equals(vo.getLeftWin())) {
                        winnerSide = "LEFT";
                    } else if (Boolean.TRUE.equals(vo.getRightWin())) {
                        winnerSide = "RIGHT";
                    }
                }
                rv.setWinnerSide(winnerSide);
                roundVotes.add(rv);
            }
            vo.setRoundVotes(roundVotes);
        }
    }

    /**
     * 单名裁判在某轮的判罚:1.0 且指向左/右参赛者 → LEFT/RIGHT;0.5 → DRAW;否则未判。
     */
    private String interpretVote(List<TRoundScore> votes, Long refereeId, Long left, Long right) {
        for (TRoundScore v : votes) {
            if (v.getRefereeId() == null || !v.getRefereeId().equals(refereeId) || v.getScore() == null) {
                continue;
            }
            if (v.getScore().compareTo(BigDecimal.ONE) == 0) {
                if (Objects.equals(v.getCompetitorId(), left)) {
                    return "LEFT";
                }
                if (Objects.equals(v.getCompetitorId(), right)) {
                    return "RIGHT";
                }
            } else if (v.getScore().compareTo(new BigDecimal("0.5")) == 0) {
                return "DRAW";
            }
        }
        return null;
    }

    private LambdaQueryWrapper<TMatch> buildQueryWrapper(TMatchBo bo) {
        Map<String, Object> params = bo.getParams();
        LambdaQueryWrapper<TMatch> lqw = Wrappers.lambdaQuery();
        lqw.orderByAsc(TMatch::getId);
        lqw.eq(bo.getTournamentId() != null, TMatch::getTournamentId, bo.getTournamentId());
        lqw.eq(bo.getStageId() != null, TMatch::getStageId, bo.getStageId());
        lqw.like(StringUtils.isNotBlank(bo.getName()), TMatch::getName, bo.getName());
        lqw.eq(StringUtils.isNotBlank(bo.getDisplayZone()), TMatch::getDisplayZone, bo.getDisplayZone());
        lqw.eq(bo.getDisplayRow() != null, TMatch::getDisplayRow, bo.getDisplayRow());
        lqw.eq(bo.getDisplayCol() != null, TMatch::getDisplayCol, bo.getDisplayCol());
        lqw.eq(StringUtils.isNotBlank(bo.getStatus()), TMatch::getStatus, bo.getStatus());
        lqw.eq(StringUtils.isNotBlank(bo.getMatchMode()), TMatch::getMatchMode, bo.getMatchMode());
        lqw.eq(StringUtils.isNotBlank(bo.getPromotionRule()), TMatch::getPromotionRule, bo.getPromotionRule());
        return lqw;
    }

    /**
     * 新增比赛场次
     *
     * @param bo 比赛场次
     * @return 新增后的比赛场次
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public TMatchVo insertByBo(TMatchBo bo) {
        TMatch add = MapstructUtils.convert(bo, TMatch.class);
        if (add.getTournamentId() == null || add.getStageId() == null) {
            throw new ServiceException("场次必须归属赛事和赛段");
        }
        TStage stage = stageMapper.selectById(add.getStageId());
        if (stage == null || !Objects.equals(stage.getTournamentId(), add.getTournamentId())) {
            throw new ServiceException("场次与赛段不属于同一赛事");
        }
        if (!StageConstants.STAGE_DRAFT.equals(stage.getStatus())) {
            throw new ServiceException("赛段[{}]已开始，不能通过通用 CRUD 新建场次；请使用对应赛制流程",
                stage.getName());
        }
        if (StringUtils.isBlank(add.getStatus())) {
            add.setStatus(StageConstants.MATCH_PENDING);
        }
        if (!StageConstants.MATCH_PENDING.equals(add.getStatus())) {
            throw new ServiceException("新建场次必须从 PENDING 开始");
        }
        if (StringUtils.isBlank(add.getMatchMode())) {
            add.setMatchMode("STANDARD");
        }
        validatePromotionRule(add.getStageId(), add.getPromotionRule());
        baseMapper.insert(add);
        bo.setId(add.getId());
        return MapstructUtils.convert(add, TMatchVo.class);
    }

    /**
     * 修改比赛场次
     *
     * @param bo 比赛场次
     * @return 修改后的比赛场次
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public TMatchVo updateByBo(TMatchBo bo) {
        TMatch update = MapstructUtils.convert(bo, TMatch.class);
        TMatch before = update.getId() == null ? null : baseMapper.selectById(update.getId());
        if (before == null) {
            throw new ServiceException("场次不存在: {}", update.getId());
        }
        if (update.getTournamentId() != null
            && !Objects.equals(before.getTournamentId(), update.getTournamentId())) {
            throw new ServiceException("场次不允许变更所属赛事");
        }
        if (update.getStageId() != null && !Objects.equals(before.getStageId(), update.getStageId())) {
            throw new ServiceException("场次不允许变更所属赛段");
        }
        if (update.getStatus() != null && !Objects.equals(before.getStatus(), update.getStatus())) {
            throw new ServiceException("场次状态只能通过开始、提交结果或重置流程变更，通用更新不能把 {} 改为 {}",
                before.getStatus(), update.getStatus());
        }
        guardMatchMutable(before.getStageId(), before.getId());
        validatePromotionRule(before.getStageId(), update.getPromotionRule());
        baseMapper.updateById(update);
        return MapstructUtils.convert(update, TMatchVo.class);
    }

    /**
     * 场次内部晋级路由必须指向本赛段现存场次。
     * 跨赛段流转只属于名单来源边，不能写进 promotion_rule。
     */
    private void validatePromotionRule(Long stageId, String promotionRule) {
        if (StringUtils.isBlank(promotionRule)) {
            return;
        }
        Map<String, PromotionTarget> rules = RuleConfigParser.parsePromotionRule(promotionRule);
        for (PromotionTarget target : rules.values()) {
            if (target == null || StringUtils.isBlank(target.getAction())) {
                continue;
            }
            if (StageConstants.ACTION_FINAL_ADVANCE.equals(target.getAction())) {
                continue;
            }
            if (!StageConstants.ACTION_ADVANCE.equals(target.getAction())
                || target.getTargetMatchId() == null || target.getTargetSlot() == null) {
                throw new ServiceException("场次晋级去向配置非法");
            }
            TMatch destination = baseMapper.selectById(target.getTargetMatchId());
            if (destination == null || !Objects.equals(destination.getStageId(), stageId)) {
                throw new ServiceException(
                    "场次晋级去向[{}]必须是本赛段内的现存场次", target.getTargetMatchId());
            }
        }
    }

    /**
     * 校验并批量删除比赛场次信息
     *
     * @param ids     待删除的主键集合
     * @param isValid 是否进行有效性校验
     * @return 是否删除成功
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean deleteWithValidByIds(Collection<Long> ids, Boolean isValid) {
        if (Boolean.TRUE.equals(isValid)) {
            if (ids == null || ids.isEmpty()) {
                throw new ServiceException("场次ID不能为空");
            }
            for (Long id : ids) {
                TMatch match = baseMapper.selectById(id);
                if (match == null) {
                    continue;
                }
                guardMatchMutable(match.getStageId(), id);
                long rounds = matchRoundMapper.selectCount(Wrappers.<TMatchRound>lambdaQuery()
                    .eq(TMatchRound::getMatchId, id));
                long participants = matchParticipantMapper.selectCount(Wrappers.<TMatchParticipant>lambdaQuery()
                    .eq(TMatchParticipant::getMatchId, id));
                if (rounds > 0 || participants > 0) {
                    throw new ServiceException(
                        "场次[{}]已包含轮次或参赛明细，不能通过通用 CRUD 删除；请重置并重新生成对阵",
                        match.getName());
                }
            }
        }
        return baseMapper.deleteByIds(ids) > 0;
    }

    private void guardMatchMutable(Long stageId, Long matchId) {
        TStage stage = stageMapper.selectById(stageId);
        if (stage == null || !StageConstants.STAGE_DRAFT.equals(stage.getStatus())) {
            throw new ServiceException("赛段已开始，场次结构已锁定；请使用场次生命周期或重置流程");
        }
        TMatch match = baseMapper.selectById(matchId);
        if (match == null || !StageConstants.MATCH_PENDING.equals(match.getStatus())) {
            throw new ServiceException("场次已开始，结构已锁定；请使用结果、重置或取消开始流程");
        }
    }

    /** 赛制画像(读模型里替代 mode 字符串/枚举比较)。 */
    private StageModeEnum stageCap(String stageMode) {
        return StageModeEnum.require(stageMode);
    }
}
