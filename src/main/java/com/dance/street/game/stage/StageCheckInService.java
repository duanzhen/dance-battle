package com.dance.street.game.stage;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TMatchRound;
import com.dance.street.game.domain.TRoundScore;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.stage.audition.AuditionStage;
import com.dance.street.game.common.enums.MatchOutcomeEnum;
import com.dance.street.game.common.enums.StageModeEnum;
import com.dance.street.game.mapper.TCompetitorMapper;
import com.dance.street.game.mapper.TMatchMapper;
import com.dance.street.game.mapper.TMatchParticipantMapper;
import com.dance.street.game.mapper.TMatchRoundMapper;
import com.dance.street.game.mapper.TRoundScoreMapper;
import com.dance.street.game.mapper.TStageMapper;
import com.dance.street.game.service.RefereeSseNotifier;
import com.dance.street.game.service.TournamentEventNotifier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 现场签到落圈服务(海选 / 排名赛共用):补签到落圈、换圈改号、移除签到。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StageCheckInService {

    private final TStageMapper stageMapper;
    private final TMatchMapper matchMapper;
    private final TMatchParticipantMapper participantMapper;
    private final TMatchRoundMapper matchRoundMapper;
    private final TRoundScoreMapper roundScoreMapper;
    private final TCompetitorMapper competitorMapper;
    private final AuditionStage auditionStage;
    private final TournamentEventNotifier tournamentEventNotifier;
    private final RefereeSseNotifier refereeSseNotifier;



    @Transactional(rollbackFor = Exception.class)
    public void appendStageCompetitor(Long stageId, Long competitorId) {
        appendStageCompetitor(stageId, competitorId, null, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public void appendStageCompetitor(Long stageId, Long competitorId, Long targetMatchId) {
        appendStageCompetitor(stageId, competitorId, targetMatchId, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public void appendStageCompetitor(Long stageId, Long competitorId, Long targetMatchId, Integer zoneIndex) {
        if (stageId == null || competitorId == null) {
            return;
        }
        TStage stage = requireStage(stageId);
        StageModeEnum mode = StageModeEnum.require(stage.getStageMode());
        if (!mode.perCompetitor()) {
            return;
        }
        if (StageConstants.STAGE_SETTLED.equals(stage.getStatus())
            || StageConstants.STAGE_DISCARD.equals(stage.getStatus())) {
            return;
        }

        boolean auditionSplit = mode == StageModeEnum.AUDITION;
        if (auditionSplit && auditionStage.circles(stage).isEmpty()) {
            throw new ServiceException("海选赛段尚未建立圈场次,请先创建圈后再签到");
        }

        boolean attachable = StageConstants.STAGE_GAMING.equals(stage.getStatus())
            || StageConstants.STAGE_DRAFT.equals(stage.getStatus());
        if (!attachable) {
            return;
        }
        List<TMatch> matches = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .orderByAsc(TMatch::getDisplayRow)
            .orderByAsc(TMatch::getId));
        if (matches.isEmpty()) {
            return;
        }
        List<Long> matchIds = matches.stream().map(TMatch::getId).toList();
        long existed = participantMapper.selectCount(Wrappers.<TMatchParticipant>lambdaQuery()
            .in(TMatchParticipant::getMatchId, matchIds)
            .eq(TMatchParticipant::getCompetitorId, competitorId));
        if (existed > 0) {
            return;
        }
        List<TMatch> candidates = matches.stream()
            .filter(m -> !StageConstants.MATCH_SETTLED.equals(m.getStatus()))
            .filter(m -> !AuditionStage.isTiebreaker(m))
            .toList();
        if (candidates.isEmpty()) {
            if (auditionSplit) {
                throw new ServiceException("海选没有可落圈的圈场次(圈已结算或正在进行加赛),无法签到");
            }
            return;
        }
        TMatch target;
        if (targetMatchId != null) {
            target = candidates.stream()
                .filter(m -> m.getId().equals(targetMatchId))
                .findFirst()
                .orElseThrow(() -> new ServiceException(
                    "目标圈场次不存在、已结算或为加赛场次,无法加入;请选择其他圈"));
        } else if (zoneIndex != null) {
            if (zoneIndex <= 0 || candidates.size() < zoneIndex) {
                throw new ServiceException("目标圈[第{}圈]不存在或不可用", zoneIndex);
            }
            target = candidates.get(zoneIndex - 1);
        } else if (!auditionSplit) {
            target = candidates.get(0);
        } else if (candidates.size() == 1) {
            target = candidates.get(0);
        } else {
            throw new ServiceException(
                "请指定落圈:当前海选有 {} 圈,请传 matchId 或 zoneIndex=1..{}",
                candidates.size(), candidates.size());
        }
        appendParticipant(target, competitorId);
        log.info("海选/排名赛段[{}]补签到:参赛方[{}]挂入场次[{}]", stageId, competitorId, target.getId());
        tournamentEventNotifier.notify(stage.getTournamentId(), stageId, target.getId(), "stage");
        refereeSseNotifier.notifyMatch(stageId, target.getId(), "competitors");
    }

    /** 改圈/改号:把参赛方从原圈移到目标圈(不指定目标圈则只在原圈内按新号码重排)。 */
    @Transactional(rollbackFor = Exception.class)
    public void relocateCheckInCompetitor(Long stageId, Long competitorId, Long targetMatchId) {
        if (stageId == null || competitorId == null) {
            return;
        }
        TStage stage = requireStage(stageId);
        if (!StageModeEnum.require(stage.getStageMode()).perCompetitor()) {
            return;
        }
        if (StageConstants.STAGE_SETTLED.equals(stage.getStatus())
            || StageConstants.STAGE_DISCARD.equals(stage.getStatus())) {
            throw new ServiceException("赛段已结束,无法修改签到结果");
        }
        List<TMatch> matches = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .orderByAsc(TMatch::getDisplayRow)
            .orderByAsc(TMatch::getId));
        if (matches.isEmpty()) {
            return;
        }
        List<Long> matchIds = matches.stream().map(TMatch::getId).filter(Objects::nonNull).toList();
        Set<Long> attachedMatchIds = matchIds.isEmpty() ? Set.of()
            : participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
                    .in(TMatchParticipant::getMatchId, matchIds)
                    .eq(TMatchParticipant::getCompetitorId, competitorId)
                    .select(TMatchParticipant::getMatchId))
                .stream().map(TMatchParticipant::getMatchId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        TMatch source = matches.stream()
            .filter(m -> attachedMatchIds.contains(m.getId()))
            .findFirst().orElse(null);
        if (source == null) {
            appendStageCompetitor(stageId, competitorId, targetMatchId);
            return;
        }

        TMatch target;
        if (targetMatchId != null) {
            target = matches.stream().filter(m -> m.getId().equals(targetMatchId))
                .findFirst().orElse(null);
            if (target == null) {
                throw new ServiceException("目标圈场次不存在");
            }
            if (StageConstants.MATCH_SETTLED.equals(target.getStatus())
                || AuditionStage.isTiebreaker(target)) {
                throw new ServiceException("目标圈场次已结算或为加赛场次,无法改入");
            }
        } else {
            target = source;
        }

        removeParticipant(source, competitorId);
        appendParticipant(target, competitorId);
        tournamentEventNotifier.notify(stage.getTournamentId(), stageId, target.getId(), "stage");
        refereeSseNotifier.notifyMatch(stageId, target.getId(), "competitors");
        if (source.getId() != null && !source.getId().equals(target.getId())) {
            refereeSseNotifier.notifyMatch(stageId, source.getId(), "competitors");
        }
        log.info("海选/排名赛段[{}]编辑签到:参赛方[{}]从场次[{}]改入场次[{}]",
            stageId, competitorId, source.getId(), target.getId());
    }

    /** 解除签到:把参赛方从各个圈场次移除。 */
    @Transactional(rollbackFor = Exception.class)
    public void removeCheckInCompetitor(Long stageId, Long competitorId) {
        if (stageId == null || competitorId == null) {
            return;
        }
        TStage stage = requireStage(stageId);
        if (!StageModeEnum.require(stage.getStageMode()).perCompetitor()) {
            return;
        }
        if (StageConstants.STAGE_SETTLED.equals(stage.getStatus())
            || StageConstants.STAGE_DISCARD.equals(stage.getStatus())) {
            throw new ServiceException("赛段已结束,无法解除签到");
        }
        List<TMatch> matches = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .orderByAsc(TMatch::getDisplayRow)
            .orderByAsc(TMatch::getId));
        List<Long> matchIds = matches.stream().map(TMatch::getId).filter(Objects::nonNull).toList();
        Set<Long> attachedMatchIds = matchIds.isEmpty() ? Set.of()
            : participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
                    .in(TMatchParticipant::getMatchId, matchIds)
                    .eq(TMatchParticipant::getCompetitorId, competitorId)
                    .select(TMatchParticipant::getMatchId))
                .stream().map(TMatchParticipant::getMatchId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        boolean removed = false;
        for (TMatch m : matches) {
            if (attachedMatchIds.contains(m.getId())) {
                removeParticipant(m, competitorId);
                removed = true;
            }
        }
        if (removed) {
            tournamentEventNotifier.notify(stage.getTournamentId(), stageId, null, "stage");
            refereeSseNotifier.notifyStage(stageId, "competitors");
            log.info("海选/排名赛段[{}]解除签到:参赛方[{}]已移出圈场次", stageId, competitorId);
        }
    }

    private void removeParticipant(TMatch match, Long competitorId) {
        List<Long> roundIds = matchRoundMapper.selectList(Wrappers.<TMatchRound>lambdaQuery()
                .eq(TMatchRound::getMatchId, match.getId())
                .select(TMatchRound::getId))
            .stream().map(TMatchRound::getId).filter(Objects::nonNull).toList();
        if (!roundIds.isEmpty()) {
            long scored = roundScoreMapper.selectCount(Wrappers.<TRoundScore>lambdaQuery()
                .in(TRoundScore::getRoundId, roundIds)
                .eq(TRoundScore::getCompetitorId, competitorId));
            if (scored > 0) {
                throw new ServiceException(
                    "该选手在「{}」已有打分记录,无法修改/解除签到,请先处理该场次成绩", match.getName());
            }
            roundScoreMapper.delete(Wrappers.<TRoundScore>lambdaQuery()
                .in(TRoundScore::getRoundId, roundIds)
                .eq(TRoundScore::getCompetitorId, competitorId));
        }
        participantMapper.delete(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, match.getId())
            .eq(TMatchParticipant::getCompetitorId, competitorId));
        renumberMatchParticipants(match.getId());
    }

    private void renumberMatchParticipants(Long matchId) {
        List<TMatchParticipant> parts = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, matchId)
            .isNotNull(TMatchParticipant::getCompetitorId)
            .orderByAsc(TMatchParticipant::getDisplaySlotIndex));
        if (parts.isEmpty()) {
            return;
        }
        Map<Long, TCompetitor> compById = competitorMapper.selectByIds(parts.stream()
                .map(TMatchParticipant::getCompetitorId).filter(Objects::nonNull).distinct().toList())
            .stream().collect(Collectors.toMap(TCompetitor::getId, c -> c, (a, b) -> a));
        parts.sort(Comparator
            .comparingInt((TMatchParticipant p) -> {
                TCompetitor c = p.getCompetitorId() == null ? null : compById.get(p.getCompetitorId());
                return c == null ? Integer.MAX_VALUE : AbstractStage.parseCompetitorNumber(c.getNumber());
            })
            .thenComparingLong(TMatchParticipant::getId));

        for (int i = 0; i < parts.size(); i++) {
            TMatchParticipant p = parts.get(i);
            long targetSlot = i + 1L;
            if (p.getDisplaySlotIndex() == null || p.getDisplaySlotIndex() != targetSlot) {
                TMatchParticipant slotUpd = new TMatchParticipant();
                slotUpd.setId(p.getId());
                slotUpd.setDisplaySlotIndex(targetSlot);
                participantMapper.updateById(slotUpd);
            }
        }
    }

    private void appendParticipant(TMatch target, Long competitorId) {
        TCompetitor newcomer = competitorId == null ? null : competitorMapper.selectById(competitorId);
        List<TMatchParticipant> parts = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, target.getId())
            .isNotNull(TMatchParticipant::getCompetitorId)
            .orderByAsc(TMatchParticipant::getDisplaySlotIndex));
        Map<Long, TCompetitor> compById = parts.isEmpty() ? Map.of()
            : competitorMapper.selectByIds(parts.stream()
                    .map(TMatchParticipant::getCompetitorId).filter(Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(TCompetitor::getId, c -> c, (a, b) -> a));

        int insertIdx = 0;
        if (newcomer != null) {
            for (TMatchParticipant p : parts) {
                TCompetitor c = p.getCompetitorId() == null ? null : compById.get(p.getCompetitorId());
                if (c == null || AbstractStage.parseCompetitorNumber(c.getNumber()) < AbstractStage.parseCompetitorNumber(newcomer.getNumber())) {
                    insertIdx++;
                }
            }
        } else {
            insertIdx = parts.size();
        }
        long newSlot = insertIdx + 1L;

        if (newcomer != null) {
            Set<Long> shiftCompetitorIds = parts.stream()
                .filter(p -> {
                    TCompetitor c = p.getCompetitorId() == null ? null : compById.get(p.getCompetitorId());
                    return c != null
                        && AbstractStage.parseCompetitorNumber(c.getNumber()) >= AbstractStage.parseCompetitorNumber(newcomer.getNumber());
                })
                .map(TMatchParticipant::getCompetitorId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
            if (!shiftCompetitorIds.isEmpty()) {
                participantMapper.update(null, Wrappers.<TMatchParticipant>lambdaUpdate()
                    .eq(TMatchParticipant::getMatchId, target.getId())
                    .in(TMatchParticipant::getCompetitorId, shiftCompetitorIds)
                    .setSql("display_slot_index = display_slot_index + 1"));
            }
        }

        TMatchParticipant p = new TMatchParticipant();
        p.setTenantId(target.getTenantId());
        p.setTournamentId(target.getTournamentId());
        p.setMatchId(target.getId());
        p.setCompetitorId(competitorId);
        p.setDisplaySlotIndex(newSlot);
        p.setSlotKind(StageConstants.SLOT_PLAYER);
        p.setOutcomeStatus(MatchOutcomeEnum.PENDING.getCode());
        participantMapper.insert(p);

        log.info("参赛方[{}]落入场次[{}](slot={})", competitorId, target.getId(), newSlot);
    }

    private TStage requireStage(Long stageId) {
        TStage stage = stageMapper.selectById(stageId);
        if (stage == null) {
            throw new ServiceException("赛段不存在");
        }
        return stage;
    }

}
