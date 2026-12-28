package com.dance.street.game.controller;

import java.util.List;

import lombok.RequiredArgsConstructor;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.constraints.*;
import cn.dev33.satoken.annotation.SaCheckPermission;
import org.springframework.web.bind.annotation.*;
import org.springframework.validation.annotation.Validated;
import org.dromara.common.idempotent.annotation.RepeatSubmit;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.web.core.BaseController;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;
import org.dromara.common.log.enums.BusinessType;
import com.dance.street.game.auth.ApiAuth;
import com.dance.street.game.auth.AuthMode;
import com.dance.street.game.auth.DirectorScopeGuard;
import com.dance.street.game.excel.ExcelUtil;
import com.dance.street.game.domain.vo.TStageVo;
import com.dance.street.game.domain.vo.StageFlowVo;
import com.dance.street.game.domain.vo.PreBracketVo;
import com.dance.street.game.domain.vo.StageCompleteVo;
import com.dance.street.game.domain.bo.TStageBo;
import com.dance.street.game.domain.bo.TStageConfigBo;
import com.dance.street.game.domain.bo.GenerateMatchesBo;
import com.dance.street.game.domain.bo.InitializeStageBo;
import com.dance.street.game.domain.bo.SeedOrderBo;
import com.dance.street.game.stage.audition.AuditionStage;
import com.dance.street.game.stage.StageService;
import org.dromara.common.mybatis.core.page.TableDataInfo;

/**
 * 赛段通用接口(黑盒外部标准生命周期与赛段链 CRUD;管理端 / 导播台 / 大屏按 @ApiAuth 共享)。
 * 各赛制专用接口位于 {@code com.dance.street.game.controller.stage} 包。
 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/game/stage")
public class TStageController extends BaseController {

    private final StageService stageService;
    private final AuditionStage auditionStage;
    private final DirectorScopeGuard directorScopeGuard;

    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY, AuthMode.PUBLIC})
    @SaCheckPermission("game:stage:list")
    @GetMapping("/list")
    public TableDataInfo<TStageVo> list(TStageBo bo, PageQuery pageQuery) {
        directorScopeGuard.assertTournament(bo.getTournamentId());
        TableDataInfo<TStageVo> page = stageService.queryPageList(bo, pageQuery);
        List<TStageVo> stages = page.getData();
        if (bo.getTournamentId() != null && stages != null && !stages.isEmpty()) {
            stageService.fillAwaitingAdvancement(stages);
        }
        return page;
    }

    @SaCheckPermission("game:stage:export")
    @Log(title = "赛段流程", businessType = BusinessType.EXPORT)
    @PostMapping("/export")
    public void export(TStageBo bo, HttpServletResponse response) {
        List<TStageVo> list = stageService.queryList(bo);
        ExcelUtil.exportExcel(list, "赛段流程", TStageVo.class, response);
    }

    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY, AuthMode.PUBLIC})
    @SaCheckPermission("game:stage:query")
    @GetMapping("/{id}")
    public R<TStageVo> getInfo(@NotNull(message = "主键不能为空") @PathVariable Long id) {
        directorScopeGuard.assertStageInTournament(id);
        return R.ok(stageService.queryById(id));
    }

    @SaCheckPermission("game:stage:add")
    @Log(title = "赛段流程", businessType = BusinessType.INSERT)
    @RepeatSubmit()
    @PostMapping()
    public R<TStageVo> add(@Validated(AddGroup.class) @RequestBody TStageBo bo) {
        TStageVo created = stageService.insertByBo(bo);
        if (created != null && created.getId() != null) {
            auditionStage.ensureCircles(created.getId());
        }
        return R.ok(created);
    }

    /**
     * 修改赛段流程(兼容入口):只写配置字段,忽略请求中的链位置等控制字段。
     */
    @SaCheckPermission("game:stage:edit")
    @Log(title = "赛段流程", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PutMapping()
    public R<TStageVo> edit(@Validated(EditGroup.class) @RequestBody TStageBo bo) {
        TStageConfigBo config = new TStageConfigBo();
        config.setId(bo.getId());
        config.setTournamentId(bo.getTournamentId());
        config.setName(bo.getName());
        config.setStageMode(bo.getStageMode());
        config.setMembers(bo.getMembers());
        config.setVisualColIndex(bo.getVisualColIndex());
        config.setRuleConfig(bo.getRuleConfig());
        config.setStatus(bo.getStatus());
        config.setTeamCountStart(bo.getTeamCountStart());
        config.setTeamCountEnd(bo.getTeamCountEnd());
        config.setVisualConfig(bo.getVisualConfig());
        config.setRemark(bo.getRemark());
        return R.ok(stageService.updateConfig(config));
    }

    @SaCheckPermission("game:stage:edit")
    @Log(title = "赛段配置", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PutMapping("/{id}/config")
    public R<TStageVo> editConfig(@NotNull(message = "主键不能为空") @PathVariable Long id,
                                  @RequestBody TStageConfigBo bo) {
        bo.setId(id);
        return R.ok(stageService.updateConfig(bo));
    }

    @SaCheckPermission("game:stage:remove")
    @Log(title = "赛段流程", businessType = BusinessType.DELETE)
    @DeleteMapping("/{id}")
    public R<Void> remove(@NotNull(message = "主键不能为空") @PathVariable Long id) {
        return toAjax(stageService.deleteWithValidByIds(List.of(id), true));
    }

    @SaCheckPermission("game:stage:query")
    @GetMapping("/first/{tournamentId}")
    public R<TStageVo> getFirstStage(@NotNull(message = "比赛ID不能为空") @PathVariable Long tournamentId) {
        return R.ok(stageService.getFirstStageByTournamentId(tournamentId));
    }

    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY, AuthMode.PUBLIC})
    @SaCheckPermission("game:stage:query")
    @GetMapping("/flow/{tournamentId}")
    public R<StageFlowVo> flow(@NotNull(message = "比赛ID不能为空") @PathVariable Long tournamentId,
                               @RequestParam(value = "stageId", required = false) Long stageId) {
        directorScopeGuard.assertTournament(tournamentId);
        return R.ok(stageService.getFlowByTournamentId(tournamentId, stageId));
    }

    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY, AuthMode.PUBLIC})
    @SaCheckPermission("game:stage:query")
    @GetMapping("/prebracket/{stageId}")
    public R<PreBracketVo> prebracket(@NotNull(message = "赛段ID不能为空") @PathVariable Long stageId) {
        directorScopeGuard.assertStageInTournament(stageId);
        return R.ok(stageService.getPreBracket(stageId));
    }

    @SaCheckPermission("game:stage:edit")
    @Log(title = "赛段初始化", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PostMapping("/initialize")
    public R<Void> initialize(@Validated @RequestBody InitializeStageBo bo) {
        stageService.initialize(bo);
        return R.ok();
    }

    @SaCheckPermission("game:stage:edit")
    @Log(title = "生成对阵", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PostMapping("/generate-matches")
    public R<Void> generateMatches(@Validated @RequestBody GenerateMatchesBo bo) {
        stageService.generateMatches(bo);
        return R.ok();
    }

    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY})
    @SaCheckPermission("game:stage:edit")
    @Log(title = "开始赛段", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PutMapping("/{id}/start")
    public R<Void> start(@NotNull(message = "赛段ID不能为空") @PathVariable Long id) {
        directorScopeGuard.assertStageInTournament(id);
        stageService.startStage(id);
        return R.ok();
    }

    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY})
    @SaCheckPermission("game:stage:edit")
    @Log(title = "完成赛段", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PutMapping("/{id}/complete")
    public R<StageCompleteVo> complete(@NotNull(message = "赛段ID不能为空") @PathVariable Long id) {
        directorScopeGuard.assertStageInTournament(id);
        return R.ok(stageService.completeStage(id));
    }

    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY})
    @SaCheckPermission("game:stage:edit")
    @Log(title = "重置赛段草稿", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PostMapping("/{id}/reset-to-draft")
    public R<Void> resetToDraft(@NotNull(message = "赛段ID不能为空") @PathVariable Long id) {
        directorScopeGuard.assertStageInTournament(id);
        stageService.resetStageToDraft(id);
        return R.ok();
    }

    @SaCheckPermission("game:stage:edit")
    @Log(title = "设定种子顺序", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PostMapping("/{stageId}/seed-order")
    public R<Integer> setSeedOrder(@NotNull(message = "赛段ID不能为空") @PathVariable Long stageId,
                                   @Validated @RequestBody SeedOrderBo bo) {
        bo.setStageId(stageId);
        return R.ok(stageService.setSeedOrder(bo));
    }
}
