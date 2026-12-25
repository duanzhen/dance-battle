package com.dance.street.game.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.mapper.TMatchMapper;
import com.dance.street.game.mapper.TMatchParticipantMapper;
import com.dance.street.game.service.TournamentEventNotifier;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.redis.utils.RedisUtils;
import org.springframework.stereotype.Component;

/**
 * 大屏/导播台「当前上场选手」标记的跨实例存储与业务守卫。
 */
@Component
@RequiredArgsConstructor
public class MatchCurrentCompetitorStore {

    /** 缓存键前缀(供测试与运维排查引用) */
    public static final String KEY_PREFIX = "game:match:current-competitor:";

    private final TMatchMapper matchMapper;
    private final TMatchParticipantMapper participantMapper;
    private final TournamentEventNotifier tournamentEventNotifier;

    /** 校验场次及参赛方归属后标记当前上场选手并广播事件(competitorId=null 表示清除)。 */
    public void setMatchCurrentCompetitor(Long matchId, Long competitorId) {
        TMatch match = matchMapper.selectById(matchId);
        if (match == null) {
            throw new ServiceException("场次不存在");
        }
        if (competitorId != null) {
            long attached = participantMapper.selectCount(Wrappers.<TMatchParticipant>lambdaQuery()
                .eq(TMatchParticipant::getMatchId, match.getId())
                .eq(TMatchParticipant::getCompetitorId, competitorId)
                .eq(TMatchParticipant::getTournamentId, match.getTournamentId()));
            if (attached == 0) {
                throw new ServiceException("参赛方[{}]不属于场次[{}]，不能标记为当前上场选手",
                    competitorId, match.getId());
            }
        }
        mark(matchId, competitorId);
        tournamentEventNotifier.notify(match.getTournamentId(), match.getStageId(), matchId, "stage");
    }

    /** 查询当前上场选手;未标记返回 null */
    public Long getMatchCurrentCompetitor(Long matchId) {
        return current(matchId);
    }

    /** 底层缓存写入(competitorId 传 null 表示清除标记)。 */
    public void mark(Long matchId, Long competitorId) {
        if (matchId == null) {
            return;
        }
        String key = KEY_PREFIX + matchId;
        if (competitorId == null) {
            RedisUtils.deleteObject(key);
        } else {
            RedisUtils.setCacheObject(key, String.valueOf(competitorId));
        }
    }

    /** 底层缓存读取;未标记返回 null */
    public Long current(Long matchId) {
        if (matchId == null) {
            return null;
        }
        String raw = RedisUtils.getCacheObject(KEY_PREFIX + matchId);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
