package com.dance.street.game.auth;

import com.dance.street.game.domain.vo.TMatchVo;
import com.dance.street.game.domain.vo.TStageVo;
import com.dance.street.game.domain.vo.TTournamentVo;
import com.dance.street.game.interceptor.DirectorAuthInterceptor;
import com.dance.street.game.interceptor.UnifiedAuthInterceptor;
import com.dance.street.game.service.ITMatchService;
import com.dance.street.game.stage.StageService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Objects;

/**
 * 导播台 {@link AuthMode#DIRECTOR_KEY} 的单赛事归属校验器。
 *
 * <p>在多鉴权共享接口（如 {@code @ApiAuth({JWT, DIRECTOR_KEY})} 或 {@code @ApiAuth({JWT, DIRECTOR_KEY, PUBLIC})}）中：
 * <ul>
 *     <li>仅当本次请求以 {@link AuthMode#DIRECTOR_KEY} 身份通过时，强制校验目标赛事/赛段/场次归属当前赛事凭证；</li>
 *     <li>管理员 {@link AuthMode#JWT}、公开只读 {@link AuthMode#PUBLIC} 或非 HTTP 直接单测调用时自动放行。</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class DirectorScopeGuard {

    private final StageService stageService;
    private final ITMatchService matchService;

    /** 若当前为 DIRECTOR_KEY 请求，返回绑定的赛事；否则返回 null。 */
    public TTournamentVo currentDirectorTournament() {
        HttpServletRequest request = currentRequest();
        if (request == null || request.getAttribute(UnifiedAuthInterceptor.AUTH_MODE_ATTR) != AuthMode.DIRECTOR_KEY) {
            return null;
        }
        return (TTournamentVo) request.getAttribute(DirectorAuthInterceptor.DIRECTOR_ATTR);
    }

    public void assertTournament(Long tournamentId) {
        TTournamentVo tournament = currentDirectorTournament();
        if (tournament == null) {
            return;
        }
        if (tournamentId == null || !Objects.equals(tournament.getId(), tournamentId)) {
            throw new ServiceException("赛事凭证与请求不匹配");
        }
    }

    public void assertStageInTournament(Long stageId) {
        TTournamentVo tournament = currentDirectorTournament();
        if (tournament == null) {
            return;
        }
        TStageVo stage = stageService.queryById(stageId);
        if (stage == null || !Objects.equals(stage.getTournamentId(), tournament.getId())) {
            throw new ServiceException("赛段不存在或不属于当前赛事");
        }
    }

    public void assertMatchInTournament(Long matchId) {
        TTournamentVo tournament = currentDirectorTournament();
        if (tournament == null) {
            return;
        }
        TMatchVo match = matchService.queryById(matchId);
        if (match == null || !Objects.equals(match.getTournamentId(), tournament.getId())) {
            throw new ServiceException("场次不存在或不属于当前赛事");
        }
    }

    private static HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            return attrs.getRequest();
        }
        return null;
    }
}
