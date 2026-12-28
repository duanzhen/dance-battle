package com.dance.street.game.controller.stage;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.dance.street.game.auth.ApiAuth;
import com.dance.street.game.auth.AuthMode;
import com.dance.street.game.auth.DirectorScopeGuard;
import com.dance.street.game.match.MatchExecutionService;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 淘汰赛制专用接口(管理端与导播台共用):取消开始场次、BO 多局制重置单局与手动切换当前局。
 */
@ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY})
@RequiredArgsConstructor
@RestController
@RequestMapping("/game/match")
public class KnockoutStageController {

    private final MatchExecutionService matchExecutionService;
    private final DirectorScopeGuard directorScopeGuard;

    /**
     * 取消开始场次(误触回退):GAMING → PENDING,清空本场已提交分数/结果。仅淘汰赛支持。
     */
    @SaCheckPermission("game:match:edit")
    @Log(title = "取消开始场次", businessType = BusinessType.UPDATE)
    @PostMapping("/{id}/cancel-start")
    public R<Void> cancelStartMatch(@PathVariable("id") Long id) {
        directorScopeGuard.assertMatchInTournament(id);
        matchExecutionService.cancelStartMatch(id);
        return R.ok();
    }

    /**
     * 重置指定局(BO 多局制):清空该局及之后各局判罚,回退到该局继续打。
     */
    @SaCheckPermission("game:match:edit")
    @Log(title = "重置单局", businessType = BusinessType.UPDATE)
    @PostMapping("/{id}/round/{roundSequence}/reset")
    public R<Void> resetRound(@PathVariable("id") Long id,
                              @PathVariable("roundSequence") Long roundSequence) {
        directorScopeGuard.assertMatchInTournament(id);
        matchExecutionService.resetRound(id, roundSequence);
        return R.ok();
    }

    /**
     * 手动切换当前局(BO 多局制):不清空任何判罚,只把当前进行中轮次切到指定局。
     */
    @SaCheckPermission("game:match:edit")
    @Log(title = "切换当前局", businessType = BusinessType.UPDATE)
    @PostMapping("/{id}/round/{roundSequence}/current")
    public R<Void> switchRound(@PathVariable("id") Long id,
                               @PathVariable("roundSequence") Long roundSequence) {
        directorScopeGuard.assertMatchInTournament(id);
        matchExecutionService.switchCurrentRound(id, roundSequence);
        return R.ok();
    }
}
