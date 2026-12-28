package com.dance.street.game.controller.stage;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.dance.street.game.auth.ApiAuth;
import com.dance.street.game.auth.AuthMode;
import com.dance.street.game.auth.DirectorScopeGuard;
import com.dance.street.game.domain.bo.FreeMatchAdvanceBo;
import com.dance.street.game.domain.bo.FreeMatchBo;
import com.dance.street.game.stage.freematch.FreeMatchStage;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 自由对抗赛制专用接口(管理端与导播台共用):手动增删对战与选定晋级名单。
 */
@ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY})
@RequiredArgsConstructor
@RestController
@RequestMapping("/game")
public class FreeMatchStageController {

    private final FreeMatchStage freeMatchStage;
    private final DirectorScopeGuard directorScopeGuard;

    /** 自由对抗:手动添加一场对战(线下抽签/指认确定的两名选手),返回新建场次ID */
    @SaCheckPermission("game:stage:edit")
    @Log(title = "自由对抗添加对战", businessType = BusinessType.INSERT)
    @PostMapping("/stage/{id}/free-match")
    public R<Long> createFreeMatch(@PathVariable("id") Long id,
                                   @Validated @RequestBody FreeMatchBo bo) {
        directorScopeGuard.assertStageInTournament(id);
        return R.ok(freeMatchStage.createFreeMatch(id, bo.getCompetitorAId(), bo.getCompetitorBId()));
    }

    /** 自由对抗:删除一场未结算的对战(误加时使用) */
    @SaCheckPermission("game:match:remove")
    @Log(title = "自由对抗删除对战", businessType = BusinessType.DELETE)
    @DeleteMapping("/match/{id}/free-match")
    public R<Void> deleteFreeMatch(@PathVariable("id") Long id) {
        directorScopeGuard.assertMatchInTournament(id);
        freeMatchStage.deleteFreeMatch(id);
        return R.ok();
    }

    /** 自由对抗:手动选定晋级名单(任意人数),未选中的标记淘汰 */
    @SaCheckPermission("game:stage:edit")
    @Log(title = "自由对抗选定晋级", businessType = BusinessType.UPDATE)
    @PutMapping("/stage/{id}/free-match-advancers")
    public R<Void> saveFreeMatchAdvancers(@PathVariable("id") Long id,
                                          @RequestBody(required = false) FreeMatchAdvanceBo bo) {
        directorScopeGuard.assertStageInTournament(id);
        freeMatchStage.saveFreeMatchAdvancers(id, bo == null ? null : bo.getCompetitorIds());
        return R.ok();
    }
}
