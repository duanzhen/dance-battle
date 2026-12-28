package com.dance.street.game.match;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TMatchRound;
import com.dance.street.game.domain.TRoundScore;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.bo.ScoreEntryBo;
import com.dance.street.game.domain.bo.SubmitResultBo;
import com.dance.street.game.stage.knockout.CaptureStage;
import com.dance.street.game.domain.vo.MatchResultVo;
import com.dance.street.game.stage.PromotionTarget;
import com.dance.street.game.stage.RuleConfigParser;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.common.enums.MatchOutcomeEnum;
import com.dance.street.game.common.enums.OutcomeStatusEnum;
import com.dance.street.game.mapper.TCompetitorMapper;
import com.dance.street.game.mapper.TMatchMapper;
import com.dance.street.game.mapper.TMatchParticipantMapper;
import com.dance.street.game.mapper.TMatchRoundMapper;
import com.dance.street.game.mapper.TRoundScoreMapper;
import com.dance.street.game.mapper.TStageMapper;
import com.dance.street.game.roster.StageRosterService;
import com.dance.street.game.service.RefereeSseNotifier;
import com.dance.street.game.service.TournamentEventNotifier;
import com.dance.street.game.common.enums.StageModeEnum;
import com.dance.street.game.stage.AbstractStage;
import com.dance.street.game.stage.StageService;
import com.dance.street.game.stage.knockout.KnockoutStage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.constant.GlobalConstants;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.redis.utils.RedisUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 场次通用状态控制服务:
 * 负责跨赛制通用的场次开赛、取消开始、重置场次、重置/切换单局,
 * 并把具体赛制的判分提交与结果公布直接转交该场次所属的 {@link AbstractStage} 子类处理。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MatchExecutionService {

    private final TMatchMapper matchMapper;
    private final TMatchParticipantMapper participantMapper;
    private final TMatchRoundMapper matchRoundMapper;
    private final TRoundScoreMapper roundScoreMapper;
    private final TStageMapper stageMapper;
    private final TCompetitorMapper competitorMapper;
    private final StageService stageService;
    private final KnockoutStage knockoutStage;
    private final StageRosterService rosterService;
    private final RefereeSseNotifier refereeSseNotifier;
    private final TournamentEventNotifier tournamentEventNotifier;

    @Transactional(rollbackFor = Exception.class)
    public MatchResultVo submitResult(SubmitResultBo bo) {
        TMatch match = loadGamingMatch(bo.getMatchId());
        TStage stage = stageMapper.selectById(match.getStageId());
        stripClientRefereeIds(bo);
        return stageService.stageOf(stage.getStageMode())
            .submitMatchResult(match, stage, bo, stageService::completeStage);
    }

    @Transactional(rollbackFor = Exception.class)
    public MatchResultVo publishResult(Long matchId) {
        TMatch match = matchMapper.selectById(matchId);
        if (match == null) {
            throw new ServiceException("场次不存在");
        }
        if (!StageConstants.MATCH_GAMING.equals(match.getStatus())) {
            throw new ServiceException("仅进行中场次可公布结果,当前: {}", match.getStatus());
        }
        if (StringUtils.isBlank(match.getResultJson())) {
            throw new ServiceException("该场暂无待公布结果,请等待裁判判罚完成");
        }
        TStage stage = stageMapper.selectById(match.getStageId());
        if (stage == null) {
            throw new ServiceException("赛段不存在");
        }
        return stageService.stageOf(stage.getStageMode()).publishMatchResult(match, stage);
    }

    @Transactional(rollbackFor = Exception.class)
    public void startMatch(Long matchId) {
        startMatch(matchId, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public void startMatch(Long matchId, String format) {
        TMatch match = matchMapper.selectById(matchId);
        if (match == null) {
            throw new ServiceException("场次不存在");
        }
        if (!StageConstants.MATCH_PENDING.equals(match.getStatus())) {
            throw new ServiceException("仅 PENDING 场次可开始,当前: {}", match.getStatus());
        }
        TStage stage = stageMapper.selectById(match.getStageId());
        if (stage == null
            || StageConstants.STAGE_SETTLED.equals(stage.getStatus())
            || StageConstants.STAGE_DISCARD.equals(stage.getStatus())) {
            throw new ServiceException("赛段状态不允许开始场次");
        }
        AbstractStage stageImpl = stageService.stageOf(stage.getStageMode());
        long realCount = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
                .eq(TMatchParticipant::getMatchId, matchId))
            .stream().filter(p -> p.getCompetitorId() != null).count();
        boolean isKnockout = StageModeEnum.require(stage.getStageMode()).knockout();
        if (realCount <= 1) {
            stageService.ensureStageGaming(stage.getId());
            if (!isKnockout || !knockoutStage.settleByeMatch(matchId)) {
                throw new ServiceException("该场次还有座位待定(上一轮或上一赛段还没打完),等参赛方到齐后再开始");
            }
            return;
        }
        MatchFormat resolved = resolveStartFormat(stage, format);
        if (isKnockout) {
            knockoutStage.beforeStartKnockoutMatch(match, stage, resolved, other -> {
                clearMatchState(stageImpl, other, StageConstants.MATCH_PENDING);
                refereeSseNotifier.notifyMatch(other.getStageId(), other.getId(), "match");
                tournamentEventNotifier.notify(other.getTournamentId(), other.getStageId(), other.getId(), "match");
            });
        }
        stageService.ensureStageGaming(stage.getId());
        stageImpl.setMatchStatus(match.getId(), StageConstants.MATCH_GAMING);
        if (isKnockout) {
            knockoutStage.prepareSeriesRounds(match, resolved);
        }
        refereeSseNotifier.notifyMatch(stage.getId(), match.getId(), "match");
        tournamentEventNotifier.notify(stage.getTournamentId(), stage.getId(), match.getId(), "match");
    }

    @Transactional(rollbackFor = Exception.class)
    public void cancelStartMatch(Long matchId) {
        TMatch match = matchMapper.selectById(matchId);
        if (match == null) {
            throw new ServiceException("场次不存在");
        }
        if (!StageConstants.MATCH_GAMING.equals(match.getStatus())) {
            throw new ServiceException("仅进行中的场次可取消开始,当前: {}", match.getStatus());
        }
        TStage stage = stageMapper.selectById(match.getStageId());
        if (stage == null
            || StageConstants.STAGE_SETTLED.equals(stage.getStatus())
            || StageConstants.STAGE_DISCARD.equals(stage.getStatus())) {
            throw new ServiceException("赛段状态不允许取消开始场次");
        }
        if (!StageModeEnum.require(stage.getStageMode()).knockout()) {
            throw new ServiceException("仅淘汰赛支持取消开始场次");
        }
        AbstractStage stageImpl = stageService.stageOf(stage.getStageMode());
        clearMatchState(stageImpl, match, StageConstants.MATCH_PENDING);
        refereeSseNotifier.notifyMatch(match.getStageId(), matchId, "reset");
        tournamentEventNotifier.notify(match.getTournamentId(), match.getStageId(), matchId, "reset");
    }

    @Transactional(rollbackFor = Exception.class)
    public void resetMatch(Long matchId) {
        TMatch match = matchMapper.selectById(matchId);
        if (match == null) {
            throw new ServiceException("场次不存在");
        }
        TStage stage = stageMapper.selectById(match.getStageId());
        if (stage != null && (StageConstants.STAGE_SETTLED.equals(stage.getStatus())
            || StageConstants.STAGE_DISCARD.equals(stage.getStatus()))) {
            throw new ServiceException("赛段[{}]已结束,无法重启场次", stage.getName());
        }
        if (!StageConstants.MATCH_SETTLED.equals(match.getStatus())
            && !StageConstants.MATCH_GAMING.equals(match.getStatus())) {
            throw new ServiceException("仅已结算或进行中的场次可重启,当前[{}]", match.getStatus());
        }
        AbstractStage stageImpl = stage != null ? stageService.stageOf(stage.getStageMode()) : null;
        MatchFormat series = seriesFormatOf(match, stage);
        rollbackDownstreamIfSettled(match);
        if (stage != null && StageModeEnum.CAPTURE.getCode().equals(stage.getStageMode())) {
            ((CaptureStage) stageService.stageOf(StageModeEnum.CAPTURE)).clearPicks(competitorIdsOf(matchId));
        }
        clearMatchState(stageImpl, match, StageConstants.MATCH_GAMING);
        if (stage != null && StageModeEnum.require(stage.getStageMode()).knockout()) {
            knockoutStage.prepareSeriesRounds(match, series);
        }
        rosterService.syncPreAdvance(match.getStageId(), competitorIdsOf(matchId));
        refereeSseNotifier.notifyMatch(match.getStageId(), matchId, "reset");
        tournamentEventNotifier.notify(match.getTournamentId(), match.getStageId(), matchId, "reset");
    }

    @Transactional(rollbackFor = Exception.class)
    public void resetRound(Long matchId, Long roundSequence) {
        if (roundSequence == null || roundSequence < 1) {
            throw new ServiceException("局序号非法");
        }
        TMatch match = matchMapper.selectById(matchId);
        if (match == null) {
            throw new ServiceException("场次不存在");
        }
        TStage stage = stageMapper.selectById(match.getStageId());
        if (stage != null && (StageConstants.STAGE_SETTLED.equals(stage.getStatus())
            || StageConstants.STAGE_DISCARD.equals(stage.getStatus()))) {
            throw new ServiceException("赛段[{}]已结束,无法重置局", stage.getName());
        }
        if (!StageConstants.MATCH_SETTLED.equals(match.getStatus())
            && !StageConstants.MATCH_GAMING.equals(match.getStatus())) {
            throw new ServiceException("仅已结算或进行中的场次可重置局,当前[{}]", match.getStatus());
        }
        List<TMatchRound> rounds = matchRoundMapper.selectList(Wrappers.<TMatchRound>lambdaQuery()
            .eq(TMatchRound::getMatchId, matchId)
            .orderByAsc(TMatchRound::getRoundSequence));
        if (rounds.stream().noneMatch(r -> roundSequence.equals(r.getRoundSequence()))) {
            throw new ServiceException("第{}局不存在", roundSequence);
        }
        rollbackDownstreamIfSettled(match);
        if (stage != null && StageModeEnum.CAPTURE.getCode().equals(stage.getStageMode())) {
            ((CaptureStage) stageService.stageOf(StageModeEnum.CAPTURE)).clearPicks(competitorIdsOf(matchId));
        }
        long keepThrough = Math.max(seriesFormatOf(match, stage).maxGames(), roundSequence);
        List<Long> dropRoundIds = rounds.stream()
            .filter(r -> r.getRoundSequence() != null && r.getRoundSequence() > keepThrough)
            .map(TMatchRound::getId).filter(Objects::nonNull).toList();
        if (!dropRoundIds.isEmpty()) {
            roundScoreMapper.delete(Wrappers.<TRoundScore>lambdaQuery().in(TRoundScore::getRoundId, dropRoundIds));
            matchRoundMapper.delete(Wrappers.<TMatchRound>lambdaQuery().in(TMatchRound::getId, dropRoundIds));
        }
        List<Long> resetRoundIds = rounds.stream()
            .filter(r -> r.getRoundSequence() != null && r.getRoundSequence() >= roundSequence)
            .map(TMatchRound::getId).filter(Objects::nonNull).toList();
        if (!resetRoundIds.isEmpty()) {
            roundScoreMapper.delete(Wrappers.<TRoundScore>lambdaQuery().in(TRoundScore::getRoundId, resetRoundIds));
        }
        for (TMatchRound r : rounds) {
            if (r.getRoundSequence() == null || r.getRoundSequence() < roundSequence || r.getRoundSequence() > keepThrough) {
                continue;
            }
            TMatchRound upd = new TMatchRound();
            upd.setId(r.getId());
            upd.setStatus(r.getRoundSequence().equals(roundSequence)
                ? StageConstants.MATCH_GAMING : StageConstants.MATCH_PENDING);
            matchRoundMapper.updateById(upd);
        }
        participantMapper.update(null, Wrappers.<TMatchParticipant>lambdaUpdate()
            .set(TMatchParticipant::getScoreValue, null)
            .set(TMatchParticipant::getRankInMatch, null)
            .set(TMatchParticipant::getOutcomeStatus, MatchOutcomeEnum.PENDING.getCode())
            .eq(TMatchParticipant::getMatchId, matchId));
        List<Long> affected = competitorIdsOf(matchId);
        for (Long cid : affected) {
            competitorMapper.update(null, Wrappers.<TCompetitor>lambdaUpdate()
                .set(TCompetitor::getOutcomeStatus, OutcomeStatusEnum.PENDING.getCode())
                .set(TCompetitor::getFinalRank, null)
                .eq(TCompetitor::getId, cid));
        }
        matchMapper.update(null, Wrappers.<TMatch>lambdaUpdate()
            .eq(TMatch::getId, matchId)
            .set(TMatch::getResultJson, null)
            .set(TMatch::getStatus, StageConstants.MATCH_GAMING));
        RedisUtils.deleteKeys(GlobalConstants.REPEAT_SUBMIT_KEY + "/game/match/" + matchId + "/submit-result*");
        RedisUtils.deleteObject("arena:revote:" + matchId);
        if (!affected.isEmpty()) {
            rosterService.syncPreAdvance(match.getStageId(), affected);
        }
        refereeSseNotifier.notifyMatch(match.getStageId(), matchId, "reset");
        tournamentEventNotifier.notify(match.getTournamentId(), match.getStageId(), matchId, "reset");
    }

    @Transactional(rollbackFor = Exception.class)
    public void switchCurrentRound(Long matchId, Long roundSequence) {
        if (roundSequence == null || roundSequence < 1) {
            throw new ServiceException("局序号非法");
        }
        TMatch match = matchMapper.selectById(matchId);
        if (match == null) {
            throw new ServiceException("场次不存在");
        }
        if (!StageConstants.MATCH_GAMING.equals(match.getStatus())) {
            throw new ServiceException("仅进行中的场次可切换当前局,当前: {}", match.getStatus());
        }
        TStage stage = stageMapper.selectById(match.getStageId());
        if (stage == null) {
            throw new ServiceException("赛段不存在");
        }
        if (StageConstants.STAGE_SETTLED.equals(stage.getStatus())
            || StageConstants.STAGE_DISCARD.equals(stage.getStatus())) {
            throw new ServiceException("赛段[{}]已结束,无法切换当前局", stage.getName());
        }
        List<TMatchRound> rounds = matchRoundMapper.selectList(Wrappers.<TMatchRound>lambdaQuery()
            .eq(TMatchRound::getMatchId, matchId)
            .orderByAsc(TMatchRound::getRoundSequence));
        TMatchRound target = rounds.stream()
            .filter(r -> roundSequence.equals(r.getRoundSequence()))
            .findFirst().orElse(null);
        if (target == null) {
            throw new ServiceException("第{}局不存在", roundSequence);
        }
        if (StageConstants.MATCH_SETTLED.equals(target.getStatus())) {
            throw new ServiceException("第{}局已结算,请先重置该局再切换", roundSequence);
        }
        TMatchRound current = AbstractStage.pickCurrentRound(rounds, match.getStatus());
        if (current != null && Objects.equals(current.getId(), target.getId())) {
            return;
        }
        if (current != null && current.getId() != null
            && roundScoreMapper.selectCount(Wrappers.<TRoundScore>lambdaQuery()
                .eq(TRoundScore::getRoundId, current.getId())) > 0) {
            throw new ServiceException("第{}局已有判罚,请先重置或完成后再切换当前局", current.getRoundSequence());
        }
        for (TMatchRound round : rounds) {
            if (round.getId() != null && StageConstants.MATCH_GAMING.equals(round.getStatus())) {
                TMatchRound upd = new TMatchRound();
                upd.setId(round.getId());
                upd.setStatus(StageConstants.MATCH_PENDING);
                matchRoundMapper.updateById(upd);
            }
        }
        TMatchRound targetUpdate = new TMatchRound();
        targetUpdate.setId(target.getId());
        targetUpdate.setStatus(StageConstants.MATCH_GAMING);
        matchRoundMapper.updateById(targetUpdate);
        matchMapper.update(null, Wrappers.<TMatch>lambdaUpdate()
            .eq(TMatch::getId, matchId)
            .set(TMatch::getResultJson, null));
        refereeSseNotifier.notifyMatch(match.getStageId(), matchId, "round-manual");
        tournamentEventNotifier.notify(match.getTournamentId(), match.getStageId(), matchId, "match");
    }

    private TMatch loadGamingMatch(Long matchId) {
        TMatch match = matchMapper.selectById(matchId);
        if (match == null) {
            throw new ServiceException("场次不存在");
        }
        if (!StageConstants.MATCH_GAMING.equals(match.getStatus())) {
            throw new ServiceException("场次当前状态[{}]不可提交结果,仅 GAMING 可提交", match.getStatus());
        }
        return match;
    }

    private static void stripClientRefereeIds(SubmitResultBo bo) {
        if (bo.getScores() != null) {
            for (ScoreEntryBo se : bo.getScores()) {
                se.setRefereeId(null);
            }
        }
    }

    private List<Long> competitorIdsOf(Long matchId) {
        return participantMapper.selectList(
                Wrappers.<TMatchParticipant>lambdaQuery().eq(TMatchParticipant::getMatchId, matchId))
            .stream().map(TMatchParticipant::getCompetitorId).filter(Objects::nonNull).toList();
    }

    private void rollbackDownstreamIfSettled(TMatch match) {
        if (match == null || !StageConstants.MATCH_SETTLED.equals(match.getStatus())) {
            return;
        }
        Map<String, PromotionTarget> rule = RuleConfigParser.parsePromotionRule(match.getPromotionRule());
        rollbackPromotionSlot(rule.get("1"), "下游场次已开赛,无法 reset");
        rollbackPromotionSlot(rule.get("2"), "季军赛场次已开赛,无法 reset");
    }

    private void rollbackPromotionSlot(PromotionTarget target, String errorMessage) {
        if (target == null || !StageConstants.ACTION_ADVANCE.equals(target.getAction())
            || target.getTargetMatchId() == null || target.getTargetSlot() == null) {
            return;
        }
        TMatch downstream = matchMapper.selectById(target.getTargetMatchId());
        if (downstream != null && !StageConstants.MATCH_PENDING.equals(downstream.getStatus())) {
            throw new ServiceException(errorMessage);
        }
        participantMapper.delete(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, target.getTargetMatchId())
            .eq(TMatchParticipant::getDisplaySlotIndex, target.getTargetSlot().longValue()));
    }

    private void clearMatchState(AbstractStage stageImpl, TMatch match, String targetStatus) {
        Long matchId = match.getId();
        List<TMatchRound> rounds = matchRoundMapper.selectList(
            Wrappers.<TMatchRound>lambdaQuery().eq(TMatchRound::getMatchId, matchId));
        if (!rounds.isEmpty()) {
            List<Long> roundIds = rounds.stream().map(TMatchRound::getId).toList();
            roundScoreMapper.delete(Wrappers.<TRoundScore>lambdaQuery().in(TRoundScore::getRoundId, roundIds));
        }
        participantMapper.update(null, Wrappers.<TMatchParticipant>lambdaUpdate()
            .set(TMatchParticipant::getScoreValue, null)
            .set(TMatchParticipant::getRankInMatch, null)
            .set(TMatchParticipant::getOutcomeStatus, MatchOutcomeEnum.PENDING.getCode())
            .eq(TMatchParticipant::getMatchId, matchId));
        for (TMatchParticipant p : participantMapper.selectList(
            Wrappers.<TMatchParticipant>lambdaQuery().eq(TMatchParticipant::getMatchId, matchId))) {
            if (p.getCompetitorId() != null) {
                competitorMapper.update(null, Wrappers.<TCompetitor>lambdaUpdate()
                    .set(TCompetitor::getOutcomeStatus, OutcomeStatusEnum.PENDING.getCode())
                    .set(TCompetitor::getFinalRank, null)
                    .eq(TCompetitor::getId, p.getCompetitorId()));
            }
        }
        RedisUtils.deleteKeys(GlobalConstants.REPEAT_SUBMIT_KEY + "/game/match/" + matchId + "/submit-result*");
        RedisUtils.deleteObject("arena:revote:" + matchId);
        matchMapper.update(null, Wrappers.<TMatch>lambdaUpdate()
            .eq(TMatch::getId, matchId)
            .set(TMatch::getResultJson, null)
            .set(stageImpl == null, TMatch::getStatus, targetStatus));
        if (stageImpl != null) {
            stageImpl.setMatchStatus(matchId, targetStatus);
        } else {
            TMatchRound roundUpd = new TMatchRound();
            roundUpd.setStatus(targetStatus);
            matchRoundMapper.update(roundUpd, Wrappers.<TMatchRound>lambdaUpdate()
                .eq(TMatchRound::getMatchId, matchId));
        }
    }

    private static MatchFormat resolveStartFormat(TStage stage, String format) {
        if (format == null || format.isBlank()) {
            return MatchFormat.of(stage == null ? null : stage.getRuleConfig());
        }
        if (!MatchFormat.isValidCode(format)) {
            throw new ServiceException("局数格式仅支持 BO1/BO3/BO5");
        }
        return MatchFormat.fromCode(format);
    }

    private static MatchFormat seriesFormatOf(TMatch match, TStage stage) {
        return MatchFormat.ofStored(match == null ? null : match.getFormat(),
            MatchFormat.of(stage == null ? null : stage.getRuleConfig()));
    }
}
