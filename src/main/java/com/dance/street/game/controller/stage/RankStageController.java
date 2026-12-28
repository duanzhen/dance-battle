package com.dance.street.game.controller.stage;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.dance.street.game.auth.ApiAuth;
import com.dance.street.game.auth.AuthMode;
import com.dance.street.game.auth.DirectorScopeGuard;
import com.dance.street.game.domain.vo.RankDetailVo;
import com.dance.street.game.domain.vo.RankResultVo;
import com.dance.street.game.stage.rank.RankStage;
import jakarta.servlet.http.HttpServletResponse;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 排名赛制专用接口:同分晋级调整、排名明细(管理端/导播台/大屏共用)、排名总榜与原始数据导出。
 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/game/stage")
public class RankStageController extends BaseController {

    private final RankStage rankStage;
    private final DirectorScopeGuard directorScopeGuard;

    @SaCheckPermission("game:stage:edit")
    @Log(title = "同分晋级调整", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PostMapping("/{stageId}/adjust-advancement")
    public R<Integer> adjustAdvancement(@NotNull(message = "赛段ID不能为空") @PathVariable Long stageId,
                                        @RequestBody List<Long> competitorIds) {
        return R.ok(rankStage.adjustAdvancement(stageId, competitorIds));
    }

    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY, AuthMode.PUBLIC})
    @SaCheckPermission("game:stage:query")
    @GetMapping("/{id}/rank-detail")
    public R<RankDetailVo> rankDetail(@NotNull(message = "赛段ID不能为空") @PathVariable Long id) {
        directorScopeGuard.assertStageInTournament(id);
        return R.ok(rankStage.getRankDetail(id));
    }

    @SaCheckPermission("game:stage:query")
    @GetMapping("/{id}/rank-result")
    public R<RankResultVo> rankResult(@NotNull(message = "赛段ID不能为空") @PathVariable Long id) {
        return R.ok(rankStage.queryRankResult(id));
    }

    @SaCheckPermission("game:stage:query")
    @Log(title = "导出排名赛原始数据", businessType = BusinessType.EXPORT)
    @GetMapping("/{id}/export-rank-result")
    public void exportRankResult(@NotNull(message = "赛段ID不能为空") @PathVariable Long id,
                                 HttpServletResponse response) {
        rankStage.exportRankResult(id, response);
    }
}
