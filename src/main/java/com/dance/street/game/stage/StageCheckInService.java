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
import com.dance.street.game.common.enums.OutcomeStatusEnum;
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

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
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

    /**
     * 校验当前赛段是否允许“先签到拿号、稍后分圈”。
     *
     * <p>仅多圈海选草稿期允许；赛段开始后必须立即指定目标圈。</p>
     */
    public void assertDeferCircleAllowed(Long stageId) {
        TStage stage = requireStage(stageId);
        if (!StageModeEnum.AUDITION.getCode().equals(stage.getStageMode())) {
            throw new ServiceException("仅多圈海选支持暂不分圈");
        }
        if (!StageConstants.STAGE_DRAFT.equals(stage.getStatus())) {
            if (StageConstants.STAGE_GAMING.equals(stage.getStatus())) {
                throw new ServiceException("赛段已开始，签到必须选择目标圈");
            }
            throw new ServiceException("赛段已结束，无法继续签到");
        }
        if (auditionStage.plannedCircleCount(stage) <= 1) {
            throw new ServiceException("单圈海选会直接落圈，不支持暂不分圈");
        }
    }

    /**
     * 当前海选中已签到但尚未落入普通圈的参赛方 ID。
     *
     * <p>这是“待分圈”的唯一业务口径：有效参赛方存在，但没有任何普通圈 Participant。</p>
     */
    public List<Long> pendingCircleCompetitorIds(Long stageId) {
        TStage stage = requireStage(stageId);
        if (!StageModeEnum.AUDITION.getCode().equals(stage.getStageMode())) {
            return List.of();
        }
        List<Long> activeIds = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stageId)
                .orderByAsc(TCompetitor::getId)
                .select(TCompetitor::getId, TCompetitor::getOutcomeStatus))
            .stream()
            .filter(c -> c.getId() != null
                && !OutcomeStatusEnum.WITHDRAWN.getCode().equals(c.getOutcomeStatus()))
            .map(TCompetitor::getId)
            .toList();
        if (activeIds.isEmpty()) {
            return List.of();
        }
        List<Long> circleIds = auditionStage.circles(stage).stream()
            .map(TMatch::getId).filter(Objects::nonNull).toList();
        if (circleIds.isEmpty()) {
            return activeIds;
        }
        Set<Long> attached = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
                .in(TMatchParticipant::getMatchId, circleIds)
                .isNotNull(TMatchParticipant::getCompetitorId)
                .select(TMatchParticipant::getCompetitorId))
            .stream()
            .map(TMatchParticipant::getCompetitorId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        return activeIds.stream().filter(id -> !attached.contains(id)).toList();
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
            String prefix = StageConstants.STAGE_GAMING.equals(stage.getStatus())
                ? "赛段已开始，签到必须选择目标圈；" : "";
            throw new ServiceException(
                "{}请指定落圈:当前海选有 {} 圈,请传 matchId 或 zoneIndex=1..{}",
                prefix,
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
            // 待分圈选手只改号码时没有原圈可迁，保持待分圈状态即可。
            if (targetMatchId == null) {
                return;
            }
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

    /**
     * 将一批待分圈参赛方统一分配到目标圈。
     *
     * <p>只接受 DRAFT 状态的普通海选圈，并校验所有参赛方都处于待分圈状态；
     * 任一项不合法时整批回滚。</p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void assignStageCompetitorsToCircle(Long stageId, Collection<Long> competitorIds,
                                               Long targetMatchId, Integer zoneIndex) {
        if (competitorIds == null || competitorIds.isEmpty()) {
            throw new ServiceException("请选择待分圈的参赛方");
        }
        if (competitorIds.stream().anyMatch(Objects::isNull)) {
            throw new ServiceException("参赛方ID不能为空");
        }
        List<Long> ids = competitorIds.stream().distinct().toList();
        if (ids.size() != competitorIds.size()) {
            throw new ServiceException("参赛方ID不能重复");
        }
        TStage stage = requireStage(stageId);
        if (!StageModeEnum.AUDITION.getCode().equals(stage.getStageMode())) {
            throw new ServiceException("仅海选赛支持批量分圈");
        }
        if (!StageConstants.STAGE_DRAFT.equals(stage.getStatus())) {
            throw new ServiceException("仅规划中(DRAFT)状态的赛段可批量分圈");
        }
        List<TMatch> matches = auditionStage.circles(stage);
        if (matches.isEmpty()) {
            throw new ServiceException("海选赛段尚未建立圈场次，请先创建圈");
        }
        List<TMatch> candidates = matches.stream()
            .filter(m -> !StageConstants.MATCH_SETTLED.equals(m.getStatus()))
            .toList();
        if (candidates.isEmpty()) {
            throw new ServiceException("当前没有可用的圈场次");
        }
        TMatch target;
        if (targetMatchId != null) {
            target = candidates.stream().filter(m -> m.getId().equals(targetMatchId)).findFirst()
                .orElseThrow(() -> new ServiceException("目标圈场次不存在或已结算，无法分圈"));
        } else if (zoneIndex != null) {
            if (zoneIndex <= 0 || zoneIndex > candidates.size()) {
                throw new ServiceException("目标圈[第{}圈]不存在或不可用", zoneIndex);
            }
            target = candidates.get(zoneIndex - 1);
        } else {
            throw new ServiceException("请指定目标圈");
        }

        Map<Long, TCompetitor> active = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stageId))
            .stream()
            .filter(c -> c.getId() != null
                && !OutcomeStatusEnum.WITHDRAWN.getCode().equals(c.getOutcomeStatus()))
            .collect(Collectors.toMap(TCompetitor::getId, c -> c, (a, b) -> a));
        List<Long> unknown = ids.stream().filter(id -> !active.containsKey(id)).toList();
        if (!unknown.isEmpty()) {
            throw new ServiceException("以下参赛方不属于当前赛段或已退赛: {}",
                unknown.stream().map(String::valueOf).collect(Collectors.joining("、")));
        }
        Set<Long> pending = new HashSet<>(pendingCircleCompetitorIds(stageId));
        List<Long> alreadyAssigned = ids.stream().filter(id -> !pending.contains(id)).toList();
        if (!alreadyAssigned.isEmpty()) {
            List<String> labels = alreadyAssigned.stream()
                .map(active::get)
                .filter(Objects::nonNull)
                .map(c -> c.getName() == null ? String.valueOf(c.getId()) : c.getName())
                .toList();
            throw new ServiceException("以下参赛方已经分圈，不能重复批量分圈: {}", String.join("、", labels));
        }

        appendParticipants(target, ids);
        tournamentEventNotifier.notify(stage.getTournamentId(), stageId, target.getId(), "stage");
        refereeSseNotifier.notifyMatch(stageId, target.getId(), "competitors");
        log.info("海选赛段[{}]批量分圈: {} 名参赛方落入场次[{}]", stageId, ids.size(), target.getId());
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
                return orderKey(c);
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
                if (c == null || orderKey(c) < orderKey(newcomer)) {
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
                        && orderKey(c) >= orderKey(newcomer);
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

    /** 批量插入并一次性重排目标圈，避免逐个插入时反复平移槽位。 */
    private void appendParticipants(TMatch target, List<Long> newcomerIds) {
        List<TMatchParticipant> parts = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, target.getId())
            .isNotNull(TMatchParticipant::getCompetitorId)
            .orderByAsc(TMatchParticipant::getDisplaySlotIndex)
            .orderByAsc(TMatchParticipant::getId));
        Set<Long> existingIds = parts.stream()
            .map(TMatchParticipant::getCompetitorId).filter(Objects::nonNull).collect(Collectors.toSet());
        List<Long> addIds = newcomerIds.stream().filter(id -> !existingIds.contains(id)).distinct().toList();
        if (addIds.isEmpty()) {
            return;
        }

        // 先按原槽位保留已落圈选手，再追加新选手；稳定排序保证同号时已有选手在前。
        LinkedHashSet<Long> ordered = new LinkedHashSet<>();
        parts.stream().map(TMatchParticipant::getCompetitorId).filter(Objects::nonNull).forEach(ordered::add);
        ordered.addAll(addIds);
        List<Long> finalOrder = new ArrayList<>(ordered);
        Map<Long, TCompetitor> compById = competitorMapper.selectByIds(finalOrder).stream()
            .collect(Collectors.toMap(TCompetitor::getId, c -> c, (a, b) -> a));
        finalOrder.sort(Comparator.comparingInt(id -> {
            TCompetitor c = compById.get(id);
            return orderKey(c);
        }));

        Map<Long, TMatchParticipant> existingByCompetitor = parts.stream()
            .filter(p -> p.getCompetitorId() != null)
            .collect(Collectors.toMap(TMatchParticipant::getCompetitorId, p -> p, (a, b) -> a));
        for (int i = 0; i < finalOrder.size(); i++) {
            Long competitorId = finalOrder.get(i);
            long targetSlot = i + 1L;
            TMatchParticipant existing = existingByCompetitor.get(competitorId);
            if (existing != null) {
                if (existing.getDisplaySlotIndex() == null || existing.getDisplaySlotIndex() != targetSlot) {
                    TMatchParticipant slotUpd = new TMatchParticipant();
                    slotUpd.setId(existing.getId());
                    slotUpd.setDisplaySlotIndex(targetSlot);
                    participantMapper.updateById(slotUpd);
                }
                continue;
            }
            TMatchParticipant p = new TMatchParticipant();
            p.setTenantId(target.getTenantId());
            p.setTournamentId(target.getTournamentId());
            p.setMatchId(target.getId());
            p.setCompetitorId(competitorId);
            p.setDisplaySlotIndex(targetSlot);
            p.setSlotKind(StageConstants.SLOT_PLAYER);
            p.setOutcomeStatus(MatchOutcomeEnum.PENDING.getCode());
            participantMapper.insert(p);
        }
        log.info("参赛方{}批量落入场次[{}],共{}人", addIds, target.getId(), addIds.size());
    }

    /** 所有业务顺序统一按 seedRank；无 seedRank 的旧直接构造数据才回退参赛号。 */
    private static int orderKey(TCompetitor competitor) {
        if (competitor == null) {
            return Integer.MAX_VALUE;
        }
        if (competitor.getSeedRank() != null) {
            return competitor.getSeedRank() > Integer.MAX_VALUE
                ? Integer.MAX_VALUE : competitor.getSeedRank().intValue();
        }
        return AbstractStage.parseCompetitorNumber(competitor.getNumber());
    }

    private TStage requireStage(Long stageId) {
        TStage stage = stageMapper.selectById(stageId);
        if (stage == null) {
            throw new ServiceException("赛段不存在");
        }
        return stage;
    }

}
