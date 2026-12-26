package com.dance.street.game.stage;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TCompetitorMember;
import com.dance.street.game.domain.TPlayer;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.mapper.TCompetitorMapper;
import com.dance.street.game.mapper.TCompetitorMemberMapper;
import com.dance.street.game.mapper.TPlayerMapper;
import com.dance.street.game.mapper.TStageMapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * 首赛段签到号与成员 Player.checkInNumber 的一致性服务。
 */
@Service
@RequiredArgsConstructor
public class FirstStageNumberService {

    private final TStageMapper stageMapper;
    private final StageChain stageChain;
    private final TCompetitorMapper competitorMapper;
    private final TCompetitorMemberMapper memberMapper;
    private final TPlayerMapper playerMapper;

    /** 校验赛段确实是当前赛段链的入口赛段。 */
    public TStage requireEntryStage(Long stageId) {
        TStage stage = stageId == null ? null : stageMapper.selectById(stageId);
        if (stage == null) {
            throw new ServiceException("赛段不存在");
        }
        if (!stageChain.isEntry(stage)) {
            throw new ServiceException("只有首个赛段可以写入签到号");
        }
        return stage;
    }

    public boolean isEntryStage(TStage stage) {
        return stage != null && stageChain.isEntry(stage);
    }

    /** 解析并校验首赛段签到号：必须是正整数。 */
    public int parseEntryNumber(TStage stage, String raw) {
        if (stage == null || raw == null || raw.isBlank()) {
            throw new ServiceException("首赛段签到号不能为空");
        }
        int number;
        try {
            number = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new ServiceException("首赛段签到号必须为正整数");
        }
        if (number <= 0) {
            throw new ServiceException("首赛段签到号必须为正整数");
        }
        return number;
    }

    /** 校验号码未被其他首赛段参赛单位占用。 */
    public void validateAvailable(TStage stage, int number, Long excludeCompetitorId) {
        long occupied = competitorMapper.selectCount(Wrappers.<TCompetitor>lambdaQuery()
            .eq(TCompetitor::getStageId, stage.getId())
            .eq(TCompetitor::getNumber, String.valueOf(number))
            .ne(excludeCompetitorId != null, TCompetitor::getId, excludeCompetitorId));
        if (occupied > 0) {
            throw new ServiceException("号码 {} 已被占用,请选择其他号码", number);
        }
    }

    /** 队伍参赛单位的全部成员共享同一个 Player.checkInNumber。 */
    @Transactional(rollbackFor = Exception.class)
    public void syncMemberPlayers(Long competitorId, Integer number) {
        List<Long> playerIds = memberMapper.selectList(Wrappers.<TCompetitorMember>lambdaQuery()
                .eq(TCompetitorMember::getCompetitorId, competitorId)
                .select(TCompetitorMember::getPlayerId))
            .stream().map(TCompetitorMember::getPlayerId).filter(Objects::nonNull).distinct().toList();
        if (playerIds.isEmpty()) {
            return;
        }
        playerMapper.update(null, Wrappers.<TPlayer>lambdaUpdate()
            .in(TPlayer::getId, playerIds)
            .set(TPlayer::getCheckInNumber, number));
    }

}
