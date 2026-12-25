package com.dance.street.game.stage.freematch;

import com.dance.street.game.stage.AbstractBattleStage;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.common.enums.MatchModeEnum;
import com.dance.street.game.common.enums.OutcomeStatusEnum;
import com.dance.street.game.common.enums.StageModeEnum;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 自由对抗黑盒实现:导播台手动增删对战与手动勾选晋级名单,单场胜负与收口结算继承 {@link AbstractBattleStage}。
 */
@Slf4j
@Service
public class FreeMatchStage extends AbstractBattleStage {

    @Override
    public StageModeEnum mode() {
        return StageModeEnum.FREE_MATCH;
    }

    @Override
    public void generateMatches(TStage stage, String ruleConfigOverride, Runnable autoInit) {
        // 自由对抗不预生成对阵,由导播台现场手动添加
    }

    @Override
    protected boolean supportsPublishControl() {
        return false;
    }

    /** 自由对抗手动添加一场对战(新场次保持 PENDING,由导播台显式开始)。 */
    @Transactional(rollbackFor = Exception.class)
    public Long createFreeMatch(Long stageId, Long competitorAId, Long competitorBId) {
        TStage stage = requireModeStage(stageId, "仅自由对抗赛制支持此操作");
        if (!StageConstants.STAGE_GAMING.equals(stage.getStatus())) {
            throw new ServiceException("请先开始赛段后再添加对战");
        }
        if (competitorAId == null || competitorBId == null || Objects.equals(competitorAId, competitorBId)) {
            throw new ServiceException("请选择两名不同的选手");
        }
        TCompetitor compA = competitorMapper.selectById(competitorAId);
        TCompetitor compB = competitorMapper.selectById(competitorBId);
        if (compA == null || !Objects.equals(compA.getStageId(), stageId)
            || compB == null || !Objects.equals(compB.getStageId(), stageId)) {
            throw new ServiceException("所选选手不属于当前赛段");
        }
        if (OutcomeStatusEnum.WITHDRAWN.getCode().equals(compA.getOutcomeStatus())
            || OutcomeStatusEnum.WITHDRAWN.getCode().equals(compB.getOutcomeStatus())) {
            throw new ServiceException("已退赛的选手不能加入对战");
        }

        List<TMatch> existing = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .orderByDesc(TMatch::getDisplayRow)
            .orderByDesc(TMatch::getId));
        long seq = existing.isEmpty() || existing.get(0).getDisplayRow() == null
            ? existing.size() + 1L : existing.get(0).getDisplayRow() + 2L;
        long index = existing.size() + 1L;

        TMatch match = createMatchWithFirstRound(
            stage,
            "对战 #" + index + " " + compA.getName() + " vs " + compB.getName(),
            "FREE",
            seq - 1L,
            1L,
            MatchModeEnum.STANDARD.getCode(),
            StageConstants.MATCH_PENDING
        );
        insertParticipantSlot(match, 0L, compA.getId(), StageConstants.SLOT_PLAYER);
        insertParticipantSlot(match, 1L, compB.getId(), StageConstants.SLOT_PLAYER);

        refereeSseNotifier.notifyMatch(stageId, match.getId(), "match");
        tournamentEventNotifier.notify(stage.getTournamentId(), stageId, match.getId(), "match");
        return match.getId();
    }

    /** 自由对抗删除一场未结算的对战。 */
    @Transactional(rollbackFor = Exception.class)
    public void deleteFreeMatch(Long matchId) {
        TMatch match = matchMapper.selectById(matchId);
        if (match == null) {
            throw new ServiceException("场次不存在");
        }
        TStage stage = requireModeStage(match.getStageId(), "仅自由对抗赛制支持此操作");
        if (StageConstants.STAGE_SETTLED.equals(stage.getStatus())
            || StageConstants.STAGE_DISCARD.equals(stage.getStatus())) {
            throw new ServiceException("赛段已结束,无法删除场次");
        }
        if (StageConstants.MATCH_SETTLED.equals(match.getStatus())) {
            throw new ServiceException("该场已出结果,如需删除请先重置场次");
        }
        deleteMatches(List.of(matchId));
        refereeSseNotifier.notifyStage(stage.getId(), "match");
        tournamentEventNotifier.notify(stage.getTournamentId(), stage.getId(), matchId, "match");
    }

    /** 自由对抗手动勾选晋级名单(按勾选顺序赋 finalRank 1..k,未选中者标淘汰)。 */
    @Transactional(rollbackFor = Exception.class)
    public int selectFreeMatchAdvancers(Long stageId, List<Long> competitorIds) {
        TStage stage = requireModeStage(stageId, "仅自由对抗赛制支持此操作");
        if (StageConstants.STAGE_SETTLED.equals(stage.getStatus())
            || StageConstants.STAGE_DISCARD.equals(stage.getStatus())) {
            throw new ServiceException("赛段已结束,如需修改晋级者请先重置赛段");
        }
        List<TCompetitor> all = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
            .eq(TCompetitor::getStageId, stageId)
            .ne(TCompetitor::getOutcomeStatus, OutcomeStatusEnum.WITHDRAWN.getCode()));
        Set<Long> validIds = all.stream().map(TCompetitor::getId).collect(Collectors.toSet());

        LinkedHashSet<Long> chosen = new LinkedHashSet<>();
        if (competitorIds != null) {
            for (Long cid : competitorIds) {
                if (cid == null) {
                    continue;
                }
                if (!validIds.contains(cid)) {
                    throw new ServiceException("选手[{}]不属于当前赛段或已退赛", cid);
                }
                chosen.add(cid);
            }
        }
        long rank = 1L;
        for (Long cid : chosen) {
            writeCompetitorResult(cid, OutcomeStatusEnum.ADVANCE.getCode(), rank++);
        }
        for (TCompetitor c : all) {
            if (!chosen.contains(c.getId())) {
                TCompetitor clear = new TCompetitor();
                clear.setId(c.getId());
                clear.setOutcomeStatus(OutcomeStatusEnum.ELIMINATED.getCode());
                competitorMapper.update(clear, Wrappers.<TCompetitor>lambdaUpdate()
                    .eq(TCompetitor::getId, c.getId())
                    .set(TCompetitor::getOutcomeStatus, OutcomeStatusEnum.ELIMINATED.getCode())
                    .set(TCompetitor::getFinalRank, null));
            }
        }
        rosterService.syncPreAdvance(stageId, validIds);
        tournamentEventNotifier.notify(stage.getTournamentId(), stageId, null, "stage");
        return chosen.size();
    }
}
