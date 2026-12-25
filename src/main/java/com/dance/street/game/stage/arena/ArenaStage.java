package com.dance.street.game.stage.arena;

import com.dance.street.game.stage.AbstractBattleStage;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TCompetitorMember;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TMatchRound;
import com.dance.street.game.domain.TPlayer;
import com.dance.street.game.domain.TRoundScore;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.bo.SubmitResultBo;
import com.dance.street.game.domain.vo.ArenaOverviewVo;
import com.dance.street.game.domain.vo.MatchResultVo;
import com.dance.street.game.domain.vo.StageCompleteVo;
import com.dance.street.game.common.RuleConfigHolder;
import com.dance.street.game.common.RuleConfigParser;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.common.enums.MatchModeEnum;
import com.dance.street.game.common.enums.MatchOutcomeEnum;
import com.dance.street.game.common.enums.OutcomeStatusEnum;
import com.dance.street.game.common.enums.StageModeEnum;
import com.dance.street.game.mapper.TCompetitorMemberMapper;
import com.dance.street.game.mapper.TPlayerMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongConsumer;
import java.util.stream.Collectors;

/**
 * 擂台赛黑盒实现:
 * 轮转队列回放与胜场积分计算、逐场开赛、永久/临时弃权同场补位、总览视图与擂主夺冠结算。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArenaStage extends AbstractBattleStage {

    public static final Comparator<TCompetitor> SEED_COMPARATOR = Comparator
        .comparing((TCompetitor c) -> c.getSeedRank() == null ? Long.MAX_VALUE : c.getSeedRank())
        .thenComparingInt(c -> parseCompetitorNumber(c.getNumber()));

    private static final String ARENA_SKIP_PREFIX = "ARENA_SKIP:";

    private final TCompetitorMemberMapper competitorMemberMapper;
    private final TPlayerMapper playerMapper;

    @Override
    public StageModeEnum mode() {
        return StageModeEnum.ARENA;
    }

    @Override
    protected Comparator<TCompetitor> seedComparator() {
        return SEED_COMPARATOR;
    }

    @Override
    public void generateMatches(TStage stage, String ruleConfigOverride, Runnable autoInit) {
        throw new ServiceException(StageModeEnum.ARENA_NO_BRACKET);
    }

    @Override
    public void onStageStarted(TStage stage) {
        startNextArenaMatch(stage.getId());
    }

    @Override
    public MatchResultVo submitMatchResult(TMatch match, TStage stage,
                                           SubmitResultBo bo, LongConsumer completeStageCallback) {
        if (bo.getOutcomes() == null || bo.getOutcomes().isEmpty()) {
            throw new ServiceException("擂台赛须提交胜负或平局判定");
        }
        return super.submitMatchResult(match, stage, bo, completeStageCallback);
    }

    @Override
    public StageCompleteVo settle(TStage stage) {
        long gaming = matchMapper.selectCount(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stage.getId())
            .eq(TMatch::getStatus, StageConstants.MATCH_GAMING));
        if (gaming > 0) {
            return StageCompleteVo.pending("仍有 " + gaming + " 场对决进行中,请先完成或重启后再结束赛段");
        }
        List<Long> queue = computeArenaQueue(stage.getId());
        if (queue.isEmpty()) {
            return StageCompleteVo.pending("擂台赛没有参赛者,无法完成赛段(请先让选手签到)");
        }
        long battles = matchMapper.selectCount(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stage.getId())
            .eq(TMatch::getStatus, StageConstants.MATCH_SETTLED));
        if (battles == 0) {
            return StageCompleteVo.pending("擂台赛尚未进行任何对决,无法完成赛段(请先创建并完成至少一场对决)");
        }
        Map<Long, Integer> points = arenaPoints(stage.getId());
        Long championId = queue.get(0);
        List<Long> rest = new ArrayList<>(queue.subList(1, queue.size()));
        rest.sort((a, b) -> {
            int cmp = Integer.compare(points.getOrDefault(b, 0), points.getOrDefault(a, 0));
            return cmp != 0 ? cmp : Long.compare(a, b);
        });
        writeCompetitorResult(championId, OutcomeStatusEnum.ADVANCE.getCode(), 1L);
        long rank = 2L;
        for (Long cid : rest) {
            writeCompetitorResult(cid, OutcomeStatusEnum.ELIMINATED.getCode(), rank++);
        }
        log.info("擂台赛[{}]完成:冠军[{}]({}胜),共{}场对决,{}名参赛者落库排名", stage.getId(),
            championId, points.getOrDefault(championId, 0), battles, queue.size());
        return StageCompleteVo.settled();
    }

    // ==================== 擂台专属业务操作 ====================

    @Transactional(rollbackFor = Exception.class)
    public void startNextArenaMatch(Long stageId) {
        TStage stage = requireModeStage(stageId, "仅擂台赛赛段支持逐场开赛");
        if (!StageConstants.STAGE_GAMING.equals(stage.getStatus())) {
            throw new ServiceException("赛段尚未开始,无法开始下一场对决");
        }
        long gaming = matchMapper.selectCount(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .eq(TMatch::getStatus, StageConstants.MATCH_GAMING));
        if (gaming > 0) {
            throw new ServiceException("已有进行中的对决,请先完成或重启当前对决");
        }
        List<Long> queue = computeArenaQueue(stageId);
        if (queue.size() < 2) {
            throw new ServiceException("擂台赛至少需要 2 名参赛者,当前 {} 名", queue.size());
        }

        long count = matchMapper.selectCount(Wrappers.<TMatch>lambdaQuery().eq(TMatch::getStageId, stageId));
        TMatch m = createMatchWithFirstRound(stage, "擂台-" + (count + 1), null,
            count + 1, 1L, MatchModeEnum.STANDARD.getCode(), StageConstants.MATCH_GAMING);
        insertParticipantSlot(m, 1L, queue.get(0), null);
        insertParticipantSlot(m, 2L, queue.get(1), null);

        log.info("擂台赛赛段[{}]创建第{}场对决:{} vs {}", stageId, count + 1, queue.get(0), queue.get(1));
        refereeSseNotifier.notifyStage(stageId, "stage");
        tournamentEventNotifier.notify(stage.getTournamentId(), stageId, null, "match");
    }

    @Transactional(rollbackFor = Exception.class)
    public void withdrawArenaCompetitor(Long stageId, Long competitorId) {
        TStage stage = requireModeStage(stageId, "仅擂台赛赛段支持参赛选手弃权");
        TCompetitor comp = competitorMapper.selectById(competitorId);
        if (comp == null || !Objects.equals(comp.getStageId(), stageId)) {
            throw new ServiceException("参赛选手不存在或不属于当前赛段");
        }
        if (OutcomeStatusEnum.WITHDRAWN.getCode().equals(comp.getOutcomeStatus())) {
            return;
        }
        writeCompetitorResult(competitorId, OutcomeStatusEnum.WITHDRAWN.getCode(), null);
        replaceArenaMatchParticipant(stageId, competitorId);
        log.info("擂台赛[{}]参赛选手[{}]弃权,不再参与排队", stageId, competitorId);
        tournamentEventNotifier.notify(stage.getTournamentId(), stageId, null, "stage");
    }

    @Transactional(rollbackFor = Exception.class)
    public void tempWithdrawArenaCompetitor(Long stageId, Long competitorId) {
        TStage stage = requireModeStage(stageId, "仅擂台赛赛段支持临时弃权");
        if (!StageConstants.STAGE_GAMING.equals(stage.getStatus())) {
            throw new ServiceException("赛段未在进行中,无法临时弃权");
        }
        TCompetitor comp = competitorMapper.selectById(competitorId);
        if (comp == null || !Objects.equals(comp.getStageId(), stageId)) {
            throw new ServiceException("参赛选手不存在或不属于当前赛段");
        }
        if (OutcomeStatusEnum.WITHDRAWN.getCode().equals(comp.getOutcomeStatus())) {
            throw new ServiceException("该选手已永久弃权,无法临时弃权");
        }
        long matchCount = matchMapper.selectCount(Wrappers.<TMatch>lambdaQuery().eq(TMatch::getStageId, stageId));
        TCompetitor upd = new TCompetitor();
        upd.setId(competitorId);
        upd.setRemark(appendArenaSkipMark(comp.getRemark(), matchCount));
        competitorMapper.updateById(upd);
        replaceArenaMatchParticipant(stageId, competitorId);
        log.info("擂台赛[{}]选手[{}]临时弃权,排到队尾,同场次下一位补位", stageId, competitorId);
        tournamentEventNotifier.notify(stage.getTournamentId(), stageId, null, "stage");
    }

    public ArenaOverviewVo getArenaOverview(Long stageId) {
        TStage stage = requireModeStage(stageId, "仅擂台赛赛段支持擂台总览");
        ArenaOverviewVo vo = new ArenaOverviewVo();
        vo.setStageId(stage.getId());
        vo.setStageName(stage.getName());
        vo.setStatus(stage.getStatus());

        List<TCompetitor> comps = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
            .eq(TCompetitor::getStageId, stageId)
            .orderByAsc(TCompetitor::getSeedRank)
            .orderByAsc(TCompetitor::getId));
        Map<Long, TCompetitor> compMap = comps.stream().collect(Collectors.toMap(TCompetitor::getId, c -> c));
        Map<Long, Integer> points = arenaPoints(stageId);
        List<Long> queue = computeArenaQueue(stageId);
        Map<Long, String> avatars = loadAvatarMap(new ArrayList<>(compMap.keySet()));

        List<ArenaOverviewVo.CompetitorInfo> queueList = new ArrayList<>();
        for (int i = 0; i < queue.size(); i++) {
            queueList.add(toArenaCompetitor(queue.get(i), compMap, avatars, points, i + 1));
        }
        vo.setQueue(queueList);

        List<TMatch> gaming = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .eq(TMatch::getStatus, StageConstants.MATCH_GAMING)
            .orderByAsc(TMatch::getId));
        if (!gaming.isEmpty()) {
            TMatch cur = gaming.get(0);
            List<TMatchParticipant> parts = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
                .eq(TMatchParticipant::getMatchId, cur.getId())
                .orderByAsc(TMatchParticipant::getDisplaySlotIndex));
            ArenaOverviewVo.MatchInfo mi = new ArenaOverviewVo.MatchInfo();
            mi.setMatchId(cur.getId());
            mi.setMatchName(cur.getName());
            if (!parts.isEmpty() && parts.get(0).getCompetitorId() != null) {
                mi.setDefender(toArenaCompetitor(parts.get(0).getCompetitorId(), compMap, avatars, points, 1));
            }
            if (parts.size() > 1 && parts.get(1).getCompetitorId() != null) {
                mi.setChallenger(toArenaCompetitor(parts.get(1).getCompetitorId(), compMap, avatars, points, 2));
            }
            vo.setCurrentMatch(mi);
        }

        vo.setBattleCount(matchMapper.selectCount(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .eq(TMatch::getStatus, StageConstants.MATCH_SETTLED)));
        return vo;
    }

    // ==================== 擂台轮转队列与积分回放 ====================

    public record ArenaSkipMark(long timestamp, int boundary) {
    }

    private record SkipEvent(Long competitorId, int applyAfter, long timestamp) {
    }

    public List<Long> computeArenaQueue(Long stageId) {
        List<TCompetitor> comps = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
            .eq(TCompetitor::getStageId, stageId)
            .ne(TCompetitor::getOutcomeStatus, OutcomeStatusEnum.WITHDRAWN.getCode())
            .orderByAsc(TCompetitor::getSeedRank)
            .orderByAsc(TCompetitor::getId));
        List<Long> queue = comps.stream().map(TCompetitor::getId)
            .collect(Collectors.toCollection(ArrayList::new));
        if (queue.isEmpty()) {
            return queue;
        }

        List<TMatch> settled = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .eq(TMatch::getStatus, StageConstants.MATCH_SETTLED)
            .orderByAsc(TMatch::getId));
        Map<Long, List<TMatchParticipant>> partsByMatch = new HashMap<>();
        if (!settled.isEmpty()) {
            List<Long> settledIds = settled.stream().map(TMatch::getId).toList();
            participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
                    .in(TMatchParticipant::getMatchId, settledIds)
                    .orderByAsc(TMatchParticipant::getDisplaySlotIndex))
                .forEach(p -> partsByMatch
                    .computeIfAbsent(p.getMatchId(), k -> new ArrayList<>())
                    .add(p));
        }

        long totalMatches = matchMapper.selectCount(Wrappers.<TMatch>lambdaQuery().eq(TMatch::getStageId, stageId));
        List<SkipEvent> skips = new ArrayList<>();
        for (TCompetitor c : comps) {
            ArenaSkipMark mark = arenaSkipMark(c);
            if (mark == null) {
                continue;
            }
            int boundary = mark.boundary() > totalMatches ? 0 : mark.boundary();
            skips.add(new SkipEvent(c.getId(), Math.min(boundary, settled.size()), mark.timestamp()));
        }
        skips.sort(Comparator.comparingInt(SkipEvent::applyAfter).thenComparingLong(SkipEvent::timestamp));

        int cursor = 0;
        for (int i = 0; i <= settled.size(); i++) {
            if (i > 0) {
                replaySettledMatch(queue, partsByMatch.getOrDefault(settled.get(i - 1).getId(), List.of()));
            }
            while (cursor < skips.size() && skips.get(cursor).applyAfter() <= i) {
                moveToTail(queue, skips.get(cursor).competitorId());
                cursor++;
            }
        }
        return queue;
    }

    private void replaySettledMatch(List<Long> queue, List<TMatchParticipant> parts) {
        boolean isDraw = parts.stream().anyMatch(p -> p.getCompetitorId() != null
            && MatchOutcomeEnum.DRAW.getCode().equals(p.getOutcomeStatus()));
        if (isDraw) {
            Long defender = null, challenger = null;
            for (TMatchParticipant p : parts) {
                if (p.getCompetitorId() == null) continue;
                if (Long.valueOf(1L).equals(p.getDisplaySlotIndex())) defender = p.getCompetitorId();
                else if (Long.valueOf(2L).equals(p.getDisplaySlotIndex())) challenger = p.getCompetitorId();
            }
            if (defender == null || challenger == null || !queue.contains(defender) || !queue.contains(challenger)) {
                return;
            }
            moveToTail(queue, defender);
            moveToTail(queue, challenger);
            return;
        }
        Long winner = null, loser = null;
        for (TMatchParticipant p : parts) {
            if (p.getCompetitorId() == null) continue;
            if (MatchOutcomeEnum.WIN.getCode().equals(p.getOutcomeStatus())) winner = p.getCompetitorId();
            else if (MatchOutcomeEnum.LOSS.getCode().equals(p.getOutcomeStatus())) loser = p.getCompetitorId();
        }
        if (winner == null || loser == null || !queue.contains(winner) || !queue.contains(loser)) {
            return;
        }
        moveToHead(queue, winner);
        moveToTail(queue, loser);
    }

    private static void moveToHead(List<Long> queue, Long competitorId) {
        if (queue.remove(competitorId)) {
            queue.add(0, competitorId);
        }
    }

    private static void moveToTail(List<Long> queue, Long competitorId) {
        if (queue.remove(competitorId)) {
            queue.add(competitorId);
        }
    }

    public Map<Long, Integer> arenaPoints(Long stageId) {
        Map<Long, Integer> wins = new HashMap<>();
        List<TMatch> matches = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery().eq(TMatch::getStageId, stageId));
        if (matches.isEmpty()) {
            return wins;
        }
        TStage stage = stageMapper.selectById(stageId);
        RuleConfigHolder rc = stage != null ? RuleConfigParser.parse(stage.getRuleConfig()) : null;
        boolean drawBothScore = rc == null || !Boolean.FALSE.equals(rc.getDrawBothScore());
        List<Long> matchIds = matches.stream().map(TMatch::getId).toList();
        for (TMatchParticipant p : participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
            .in(TMatchParticipant::getMatchId, matchIds)
            .eq(TMatchParticipant::getOutcomeStatus, MatchOutcomeEnum.WIN.getCode()))) {
            if (p.getCompetitorId() != null) {
                wins.merge(p.getCompetitorId(), 1, Integer::sum);
            }
        }
        if (drawBothScore) {
            for (TMatchParticipant p : participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
                .in(TMatchParticipant::getMatchId, matchIds)
                .eq(TMatchParticipant::getOutcomeStatus, MatchOutcomeEnum.DRAW.getCode()))) {
                if (p.getCompetitorId() != null) {
                    wins.merge(p.getCompetitorId(), 1, Integer::sum);
                }
            }
        }
        return wins;
    }

    public ArenaSkipMark arenaSkipMark(TCompetitor c) {
        String r = c.getRemark();
        if (r == null || r.isBlank()) {
            return null;
        }
        int idx = r.lastIndexOf(ARENA_SKIP_PREFIX);
        if (idx < 0) {
            return null;
        }
        try {
            String[] seg = r.substring(idx + ARENA_SKIP_PREFIX.length()).split(";")[0].trim().split(":");
            long ts = Long.parseLong(seg[0].trim());
            int boundary = seg.length > 1 ? Integer.parseInt(seg[1].trim()) : 0;
            return new ArenaSkipMark(ts, Math.max(0, boundary));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public String appendArenaSkipMark(String remark, long boundary) {
        String mark = ARENA_SKIP_PREFIX + System.currentTimeMillis() + ":" + Math.max(0L, boundary);
        return (remark == null || remark.isBlank()) ? mark : remark + ";" + mark;
    }

    private void replaceArenaMatchParticipant(Long stageId, Long withdrawnId) {
        List<Long> gamingMatchIds = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
                .eq(TMatch::getStageId, stageId)
                .eq(TMatch::getStatus, StageConstants.MATCH_GAMING)
                .select(TMatch::getId))
            .stream().map(TMatch::getId).toList();
        Map<Long, List<TMatchParticipant>> partsByMatch = gamingMatchIds.isEmpty() ? Map.of()
            : participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
                    .in(TMatchParticipant::getMatchId, gamingMatchIds)
                    .orderByAsc(TMatchParticipant::getDisplaySlotIndex))
                .stream()
                .filter(p -> p.getMatchId() != null)
                .collect(Collectors.groupingBy(TMatchParticipant::getMatchId));
        Long matchId = null, withdrawnSlot = null, otherId = null;
        for (Long mid : gamingMatchIds) {
            for (TMatchParticipant p : partsByMatch.getOrDefault(mid, List.of())) {
                if (p.getCompetitorId() == null) continue;
                if (p.getCompetitorId().equals(withdrawnId)) {
                    matchId = mid;
                    withdrawnSlot = p.getDisplaySlotIndex();
                } else {
                    otherId = p.getCompetitorId();
                }
            }
            if (matchId != null) break;
        }
        if (matchId == null || withdrawnSlot == null) {
            return;
        }
        List<Long> roundIds = matchRoundMapper.selectList(Wrappers.<TMatchRound>lambdaQuery()
                .eq(TMatchRound::getMatchId, matchId)
                .select(TMatchRound::getId))
            .stream().map(TMatchRound::getId).toList();
        if (!roundIds.isEmpty()) {
            roundScoreMapper.delete(Wrappers.<TRoundScore>lambdaQuery().in(TRoundScore::getRoundId, roundIds));
        }
        List<Long> queue = computeArenaQueue(stageId);
        Long otherFinal = otherId;
        Long replacement = queue.stream()
            .filter(id -> !id.equals(withdrawnId) && (otherFinal == null || !id.equals(otherFinal)))
            .findFirst().orElse(null);
        if (Long.valueOf(1L).equals(withdrawnSlot)) {
            if (otherId == null) {
                participantMapper.delete(Wrappers.<TMatchParticipant>lambdaQuery()
                    .eq(TMatchParticipant::getMatchId, matchId)
                    .eq(TMatchParticipant::getDisplaySlotIndex, 1L));
            } else {
                participantMapper.update(null, Wrappers.<TMatchParticipant>lambdaUpdate()
                    .set(TMatchParticipant::getCompetitorId, otherId)
                    .eq(TMatchParticipant::getMatchId, matchId)
                    .eq(TMatchParticipant::getDisplaySlotIndex, 1L));
                if (replacement != null) {
                    participantMapper.update(null, Wrappers.<TMatchParticipant>lambdaUpdate()
                        .set(TMatchParticipant::getCompetitorId, replacement)
                        .eq(TMatchParticipant::getMatchId, matchId)
                        .eq(TMatchParticipant::getDisplaySlotIndex, 2L));
                } else {
                    participantMapper.delete(Wrappers.<TMatchParticipant>lambdaQuery()
                        .eq(TMatchParticipant::getMatchId, matchId)
                        .eq(TMatchParticipant::getDisplaySlotIndex, 2L));
                }
            }
        } else {
            if (replacement != null) {
                participantMapper.update(null, Wrappers.<TMatchParticipant>lambdaUpdate()
                    .set(TMatchParticipant::getCompetitorId, replacement)
                    .eq(TMatchParticipant::getMatchId, matchId)
                    .eq(TMatchParticipant::getDisplaySlotIndex, 2L));
            } else {
                participantMapper.delete(Wrappers.<TMatchParticipant>lambdaQuery()
                    .eq(TMatchParticipant::getMatchId, matchId)
                    .eq(TMatchParticipant::getDisplaySlotIndex, 2L));
            }
        }
        participantMapper.update(null, Wrappers.<TMatchParticipant>lambdaUpdate()
            .set(TMatchParticipant::getOutcomeStatus, MatchOutcomeEnum.PENDING.getCode())
            .set(TMatchParticipant::getScoreValue, null)
            .eq(TMatchParticipant::getMatchId, matchId));
        log.info("擂台赛[{}]弃权选手[{}](slot{})由[{}]补位(同一场次,对手={})",
            stageId, withdrawnId, withdrawnSlot, replacement, otherId);
    }

    private ArenaOverviewVo.CompetitorInfo toArenaCompetitor(Long competitorId,
                                                             Map<Long, TCompetitor> compMap,
                                                             Map<Long, String> avatars,
                                                             Map<Long, Integer> points,
                                                             int queueIndex) {
        TCompetitor c = compMap.get(competitorId);
        ArenaOverviewVo.CompetitorInfo ci = new ArenaOverviewVo.CompetitorInfo();
        ci.setCompetitorId(competitorId);
        ci.setName(c != null ? c.getName() : null);
        ci.setNumber(c != null ? c.getNumber() : null);
        ci.setAvatar(avatars.get(competitorId));
        ci.setPoints(points.getOrDefault(competitorId, 0));
        ci.setQueueIndex(queueIndex);
        return ci;
    }

    private Map<Long, String> loadAvatarMap(List<Long> compIds) {
        Map<Long, String> map = new HashMap<>();
        if (compIds == null || compIds.isEmpty()) {
            return map;
        }
        List<TCompetitorMember> members = competitorMemberMapper.selectList(Wrappers.<TCompetitorMember>lambdaQuery()
            .in(TCompetitorMember::getCompetitorId, compIds));
        if (members.isEmpty()) {
            return map;
        }
        List<Long> playerIds = members.stream()
            .map(TCompetitorMember::getPlayerId).filter(Objects::nonNull).distinct().toList();
        if (playerIds.isEmpty()) {
            return map;
        }
        Map<Long, String> avatars = playerMapper.selectList(Wrappers.<TPlayer>lambdaQuery()
                .in(TPlayer::getId, playerIds))
            .stream()
            .filter(p -> StringUtils.isNotBlank(p.getAvatar()))
            .collect(Collectors.toMap(TPlayer::getId, TPlayer::getAvatar, (a, b) -> a));
        for (TCompetitorMember mem : members) {
            String av = avatars.get(mem.getPlayerId());
            if (StringUtils.isNotBlank(av)) {
                map.putIfAbsent(mem.getCompetitorId(), av);
            }
        }
        return map;
    }
}
