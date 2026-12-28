package com.dance.street.game.controller.stage;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.dance.street.game.auth.ApiAuth;
import com.dance.street.game.auth.AuthMode;
import com.dance.street.game.auth.DirectorScopeGuard;
import com.dance.street.game.domain.vo.ArenaOverviewVo;
import com.dance.street.game.stage.arena.ArenaStage;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.idempotent.annotation.RepeatSubmit;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.web.core.BaseController;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 擂台赛制专用接口(管理端 / 导播台 / 大屏共用):永久弃权、临时弃权、开始下一场与轮转队列总览。
 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/game/stage")
public class ArenaStageController extends BaseController {

    private final ArenaStage arenaStage;
    private final DirectorScopeGuard directorScopeGuard;

    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY})
    @SaCheckPermission("game:stage:edit")
    @Log(title = "擂台赛选手弃权", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PostMapping("/{id}/competitor/{competitorId}/withdraw")
    public R<Void> withdrawCompetitor(@NotNull(message = "赛段ID不能为空") @PathVariable Long id,
                                      @NotNull(message = "参赛选手ID不能为空") @PathVariable Long competitorId) {
        directorScopeGuard.assertStageInTournament(id);
        arenaStage.withdrawArenaCompetitor(id, competitorId);
        return R.ok();
    }

    /** 创建并开始下一场擂台对决(管理端与导播台共用) */
    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY})
    @SaCheckPermission("game:stage:edit")
    @Log(title = "擂台赛下一场", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PostMapping("/{id}/arena-next")
    public R<Void> arenaNext(@NotNull(message = "赛段ID不能为空") @PathVariable Long id) {
        directorScopeGuard.assertStageInTournament(id);
        arenaStage.startNextArenaMatch(id);
        return R.ok();
    }

    /** 擂台赛临时弃权(跳过本轮排到队尾,同场次下一位补位) */
    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY})
    @SaCheckPermission("game:stage:edit")
    @Log(title = "擂台赛临时弃权", businessType = BusinessType.UPDATE)
    @PostMapping("/{id}/arena-temp-withdraw")
    public R<Void> arenaTempWithdraw(@NotNull(message = "赛段ID不能为空") @PathVariable Long id,
                                     @RequestParam Long competitorId) {
        directorScopeGuard.assertStageInTournament(id);
        arenaStage.tempWithdrawArenaCompetitor(id, competitorId);
        return R.ok();
    }

    /** 擂台赛总览:轮转队列与当前对决(管理端 / 导播台 / 大屏共用) */
    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY, AuthMode.PUBLIC})
    @SaCheckPermission("game:stage:query")
    @GetMapping("/{id}/arena-overview")
    public R<ArenaOverviewVo> arenaOverview(@NotNull(message = "赛段ID不能为空") @PathVariable Long id) {
        directorScopeGuard.assertStageInTournament(id);
        return R.ok(arenaStage.getArenaOverview(id));
    }
}
