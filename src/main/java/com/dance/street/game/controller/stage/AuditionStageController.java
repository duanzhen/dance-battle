package com.dance.street.game.controller.stage;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.dance.street.game.auth.ApiAuth;
import com.dance.street.game.auth.AuthMode;
import com.dance.street.game.auth.DirectorScopeGuard;
import com.dance.street.game.domain.bo.AssignCircleBatchBo;
import com.dance.street.game.domain.bo.AssignCircleBo;
import com.dance.street.game.domain.bo.TiebreakAdvanceBo;
import com.dance.street.game.domain.vo.AuditionResultVo;
import com.dance.street.game.domain.vo.StageCircleLabelsVo;
import com.dance.street.game.stage.StageCheckInService;
import com.dance.street.game.stage.audition.AuditionStage;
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

/**
 * 海选赛制专用接口(管理端 / 导播台 / 大屏共用):分圈、落圈、加赛指定晋级、海选结果查询与导出。
 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/game")
public class AuditionStageController extends BaseController {

    private final AuditionStage auditionStage;
    private final StageCheckInService checkInService;
    private final DirectorScopeGuard directorScopeGuard;

    @SaCheckPermission("game:stage:query")
    @GetMapping("/stage/{id}/circle-labels")
    public R<StageCircleLabelsVo> circleLabels(@NotNull(message = "赛段ID不能为空") @PathVariable Long id) {
        return R.ok(auditionStage.labels(id));
    }

    @SaCheckPermission("game:stage:edit")
    @Log(title = "确保海选圈场次", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PostMapping("/stage/{id}/ensure-circle-slots")
    public R<Void> ensureCircleSlots(@NotNull(message = "赛段ID不能为空") @PathVariable Long id) {
        auditionStage.ensureCircles(id);
        return R.ok();
    }

    @SaCheckPermission("game:stage:edit")
    @Log(title = "参赛方落圈", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PostMapping("/stage/{id}/competitor/{competitorId}/circle")
    public R<Void> assignCompetitorCircle(@NotNull(message = "赛段ID不能为空") @PathVariable Long id,
                                          @NotNull(message = "参赛选手ID不能为空") @PathVariable Long competitorId,
                                          @RequestBody(required = false) AssignCircleBo bo) {
        checkInService.appendStageCompetitor(id, competitorId,
            bo == null ? null : bo.getMatchId(),
            bo == null ? null : bo.getZoneIndex());
        return R.ok();
    }

    @SaCheckPermission("game:stage:edit")
    @Log(title = "参赛方批量分圈", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PostMapping("/stage/{id}/circle-assignments")
    public R<Void> assignCompetitorCircles(@NotNull(message = "赛段ID不能为空") @PathVariable Long id,
                                           @Validated @RequestBody AssignCircleBatchBo bo) {
        checkInService.assignStageCompetitorsToCircle(id, bo.getCompetitorIds(),
            bo.getMatchId(), bo.getZoneIndex());
        return R.ok();
    }

    @SaCheckPermission("game:stage:query")
    @Log(title = "导出海选结果", businessType = BusinessType.EXPORT)
    @GetMapping("/stage/{id}/export-audition-result")
    public void exportAuditionResult(@NotNull(message = "赛段ID不能为空") @PathVariable Long id,
                                     HttpServletResponse response) {
        auditionStage.exportAuditionResult(id, response);
    }

    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY, AuthMode.PUBLIC})
    @SaCheckPermission("game:stage:list")
    @GetMapping("/stage/{id}/audition-result")
    public R<AuditionResultVo> auditionResult(@NotNull(message = "赛段ID不能为空") @PathVariable Long id) {
        directorScopeGuard.assertStageInTournament(id);
        return R.ok(auditionStage.queryAuditionResult(id));
    }

    /**
     * 海选加赛「手动指定晋级」:仅加赛场次、且赛段配置为「指定晋级人员」时可用。
     */
    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY})
    @SaCheckPermission("game:match:edit")
    @Log(title = "指定加赛晋级", businessType = BusinessType.UPDATE)
    @PostMapping("/match/{id}/tiebreak-advance")
    public R<Void> designateTiebreakAdvance(@PathVariable("id") Long id,
                                            @RequestBody(required = false) TiebreakAdvanceBo bo) {
        directorScopeGuard.assertMatchInTournament(id);
        auditionStage.designateTiebreakAdvance(id, bo == null ? null : bo.getCompetitorIds());
        return R.ok();
    }
}
