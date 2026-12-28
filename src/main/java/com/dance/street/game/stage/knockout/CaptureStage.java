package com.dance.street.game.stage.knockout;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.common.MatchScoreResult;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.common.enums.StageModeEnum;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TCompetitorMember;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.vo.StageCompleteVo;
import com.dance.street.game.mapper.TCompetitorMemberMapper;
import com.dance.street.game.service.TournamentEventNotifier;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/** 活动规则：一轮一个赛段，每个胜方只新增一名成员。 */
@Service
@RequiredArgsConstructor
public class CaptureStage extends KnockoutStage {
    private final TCompetitorMemberMapper members;
    private final TournamentEventNotifier events;

    @Override
    public StageModeEnum mode() {
        return StageModeEnum.CAPTURE;
    }

    @Override
    protected boolean afterBattleMatchSettled(TMatch match, List<MatchScoreResult> results) {
        boolean changed = super.afterBattleMatchSettled(match, results);
        pickSingle(match, results);
        return changed;
    }

    @Override
    protected void onScoredBattleMatchSettled(TMatch match, List<MatchScoreResult> results) {
        super.onScoredBattleMatchSettled(match, results);
        pickSingle(match, results);
    }

    private void pickSingle(TMatch match, List<MatchScoreResult> results) {
        if (results.size() != 2) return;
        MatchScoreResult winner = results.stream().filter(r -> Objects.equals(r.getRankInMatch(), 1))
            .findFirst().orElse(null);
        if (winner == null) return;
        Long loser = (results.getFirst() == winner ? results.getLast() : results.getFirst()).getCompetitorId();
        if (loser != null) pick(match, winner.getCompetitorId(), loser, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public void capture(Long matchId, Long playerId) {
        if (playerId == null || matchMapper.update(null, Wrappers.<TMatch>lambdaUpdate()
            .eq(TMatch::getId, matchId).eq(TMatch::getStatus, StageConstants.MATCH_SETTLED)
            .set(TMatch::getStatus, StageConstants.MATCH_SETTLED)) == 0) {
            throw new ServiceException("请在场次公布胜负后选人");
        }
        TMatch match = matchMapper.selectById(matchId);
        // 与结束赛段串行，避免改选与晋级复制交错。
        int locked = stageMapper.update(null, Wrappers.<TStage>lambdaUpdate()
            .eq(TStage::getId, match.getStageId()).eq(TStage::getStageMode, mode().getCode())
            .eq(TStage::getStatus, StageConstants.STAGE_GAMING).set(TStage::getStatus, StageConstants.STAGE_GAMING));
        if (locked == 0) throw new ServiceException("仅进行中的俘虏赛可选人");
        List<TMatchParticipant> sides = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, matchId).isNotNull(TMatchParticipant::getCompetitorId));
        if (sides.size() != 2) throw new ServiceException("轮空无需选人");
        Long winner = sides.stream().filter(p -> "WIN".equals(p.getOutcomeStatus()) || Objects.equals(p.getRankInMatch(), 1L))
            .map(TMatchParticipant::getCompetitorId).findFirst().orElseThrow(() -> new ServiceException("未确定胜方"));
        Long loser = sides.stream().map(TMatchParticipant::getCompetitorId).filter(id -> !id.equals(winner))
            .findFirst().orElseThrow(() -> new ServiceException("未确定败方"));
        pick(match, winner, loser, playerId);
        events.notify(match.getTournamentId(), match.getStageId(), matchId, "match");
    }

    private void pick(TMatch match, Long winner, Long loser, Long selected) {
        List<Long> choices = members.selectList(Wrappers.<TCompetitorMember>lambdaQuery()
                .eq(TCompetitorMember::getCompetitorId, loser)).stream()
            .filter(m -> !"CAPTURED".equals(m.getRole())).map(TCompetitorMember::getPlayerId).toList();
        if (selected == null && choices.size() != 1) return;
        Long player = selected == null ? choices.getFirst() : selected;
        if (!choices.contains(player)) throw new ServiceException("只能选择本场败方成员");
        clearPicks(List.of(winner));
        TCompetitorMember row = new TCompetitorMember();
        row.setTenantId(match.getTenantId());
        row.setTournamentId(match.getTournamentId());
        row.setCompetitorId(winner);
        row.setPlayerId(player);
        row.setRole("CAPTURED");
        members.insert(row);
    }

    public void clearPicks(List<Long> ids) {
        if (!ids.isEmpty()) members.delete(Wrappers.<TCompetitorMember>lambdaQuery()
            .in(TCompetitorMember::getCompetitorId, ids).eq(TCompetitorMember::getRole, "CAPTURED"));
    }

    @Override
    public void resetMatches(TStage stage, boolean entryStage, List<TMatch> matches) {
        clearPicks(competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
            .eq(TCompetitor::getStageId, stage.getId())).stream().map(TCompetitor::getId).toList());
        super.resetMatches(stage, entryStage, matches);
    }

    @Override
    public StageCompleteVo settle(TStage stage) {
        StageCompleteVo result = super.settle(stage);
        if (!Boolean.TRUE.equals(result.getCompleted())) return result;
        List<Long> ids = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stage.getId())).stream().map(TMatch::getId).toList();
        if (ids.isEmpty()) return result;
        var games = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
            .in(TMatchParticipant::getMatchId, ids).isNotNull(TMatchParticipant::getCompetitorId))
            .stream().collect(Collectors.groupingBy(TMatchParticipant::getMatchId));
        List<Long> winners = games.values().stream().filter(s -> s.size() == 2).flatMap(List::stream)
            .filter(p -> "WIN".equals(p.getOutcomeStatus()) || Objects.equals(p.getRankInMatch(), 1L))
            .map(TMatchParticipant::getCompetitorId).distinct().toList();
        if (!winners.isEmpty() && members.selectCount(Wrappers.<TCompetitorMember>lambdaQuery()
            .in(TCompetitorMember::getCompetitorId, winners).eq(TCompetitorMember::getRole, "CAPTURED")) < winners.size()) {
            return StageCompleteVo.pending("请在导播台完成所有场次的俘虏选择后再结束赛段");
        }
        return result;
    }
}
