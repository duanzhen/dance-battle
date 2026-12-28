package com.dance.street.game.controller;

import java.util.List;
import java.util.Map;

import com.dance.street.game.auth.ApiAuth;
import com.dance.street.game.auth.AuthMode;
import com.dance.street.game.auth.DirectorScopeGuard;
import com.dance.street.game.domain.vo.TTournamentVo;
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
import com.dance.street.game.excel.ExcelUtil;
import com.dance.street.game.domain.vo.TMatchVo;
import com.dance.street.game.domain.vo.MatchResultVo;
import com.dance.street.game.domain.bo.TMatchBo;
import com.dance.street.game.domain.bo.SubmitResultBo;
import com.dance.street.game.domain.bo.StartMatchBo;
import com.dance.street.game.match.MatchExecutionService;
import com.dance.street.game.service.ITMatchService;
import com.dance.street.game.service.impl.MatchCurrentCompetitorStore;
import org.dromara.common.mybatis.core.page.TableDataInfo;

/**
 * 比赛场次(管理端 / 导播台 / 大屏按 @ApiAuth 共享；公开访问由全局切面自动遮罩未公布成绩)
 *
 * @author duane
 * @date 2026-01-06
 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/game/match")
public class TMatchController extends BaseController {

    private final ITMatchService tMatchService;
    private final MatchExecutionService tMatchResultService;
    private final MatchCurrentCompetitorStore currentCompetitorStore;
    private final DirectorScopeGuard directorScopeGuard;

    /**
     * 查询比赛场次列表
     */
    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY, AuthMode.PUBLIC})
    @SaCheckPermission("game:match:list")
    @GetMapping("/list")
    public TableDataInfo<TMatchVo> list(TMatchBo bo, PageQuery pageQuery) {
        TTournamentVo dirTournament = directorScopeGuard.currentDirectorTournament();
        if (dirTournament != null) {
            if (bo.getStageId() != null) {
                directorScopeGuard.assertStageInTournament(bo.getStageId());
            }
            if (bo.getTournamentId() != null) {
                directorScopeGuard.assertTournament(bo.getTournamentId());
            }
            bo.setTournamentId(dirTournament.getId());
        }
        return tMatchService.queryPageList(bo, pageQuery);
    }

    /**
     * 导出比赛场次列表
     */
    @SaCheckPermission("game:match:export")
    @Log(title = "比赛场次", businessType = BusinessType.EXPORT)
    @PostMapping("/export")
    public void export(TMatchBo bo, HttpServletResponse response) {
        List<TMatchVo> list = tMatchService.queryList(bo);
        ExcelUtil.exportExcel(list, "比赛场次", TMatchVo.class, response);
    }

    /**
     * 获取比赛场次详细信息
     */
    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY, AuthMode.PUBLIC})
    @SaCheckPermission("game:match:query")
    @GetMapping("/{id}")
    public R<TMatchVo> getInfo(@NotNull(message = "主键不能为空") @PathVariable Long id) {
        directorScopeGuard.assertMatchInTournament(id);
        return R.ok(tMatchService.queryById(id));
    }

    /**
     * 新增比赛场次
     */
    @SaCheckPermission("game:match:add")
    @Log(title = "比赛场次", businessType = BusinessType.INSERT)
    @RepeatSubmit()
    @PostMapping()
    public R<TMatchVo> add(@Validated(AddGroup.class) @RequestBody TMatchBo bo) {
        return R.ok(tMatchService.insertByBo(bo));
    }

    /**
     * 修改比赛场次
     */
    @SaCheckPermission("game:match:edit")
    @Log(title = "比赛场次", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PutMapping()
    public R<TMatchVo> edit(@Validated(EditGroup.class) @RequestBody TMatchBo bo) {
        return R.ok(tMatchService.updateByBo(bo));
    }

    /**
     * 删除比赛场次
     */
    @SaCheckPermission("game:match:remove")
    @Log(title = "比赛场次", businessType = BusinessType.DELETE)
    @DeleteMapping("/{ids}")
    public R<Void> remove(@NotEmpty(message = "主键不能为空") @PathVariable Long[] ids) {
        return toAjax(tMatchService.deleteWithValidByIds(List.of(ids), true));
    }

    // ==================== 比赛执行与结果提交(管理端 / 导播台共用)====================

    /**
     * 提交比赛结果:写明细分 → 算分算排名 → 回写 → 赛制特有后处理 → 场次 SETTLED
     */
    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY})
    @SaCheckPermission("game:match:edit")
    @Log(title = "提交比赛结果", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PostMapping("/{id}/submit-result")
    public R<MatchResultVo> submitResult(@NotNull(message = "场次ID不能为空") @PathVariable Long id,
                                         @RequestBody SubmitResultBo bo) {
        directorScopeGuard.assertMatchInTournament(id);
        bo.setMatchId(id);
        return R.ok(tMatchResultService.submitResult(bo));
    }

    /**
     * 确认公布结果(MANUAL 模式):用裁判判完暂存的结果结算场次
     */
    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY})
    @SaCheckPermission("game:match:edit")
    @Log(title = "公布比赛结果", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PostMapping("/{id}/publish-result")
    public R<MatchResultVo> publishResult(@NotNull(message = "场次ID不能为空") @PathVariable Long id) {
        directorScopeGuard.assertMatchInTournament(id);
        return R.ok(tMatchResultService.publishResult(id));
    }

    /**
     * 开始指定场次:PENDING → GAMING(赛段未开始则随场次开始),其余场次保持 PENDING。
     */
    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY})
    @SaCheckPermission("game:match:edit")
    @Log(title = "开始场次", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PostMapping("/{id}/start")
    public R<Void> start(@NotNull(message = "场次ID不能为空") @PathVariable Long id,
                         @RequestParam(value = "format", required = false) String format,
                         @RequestBody(required = false) StartMatchBo bo) {
        directorScopeGuard.assertMatchInTournament(id);
        String resolved = (bo != null && bo.getFormat() != null && !bo.getFormat().isBlank())
            ? bo.getFormat() : format;
        tMatchResultService.startMatch(id, resolved);
        return R.ok();
    }

    /**
     * 查询场次当前标记的上场选手(管理端 / 导播台 / 大屏共用)
     */
    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY, AuthMode.PUBLIC})
    @SaCheckPermission("game:match:list")
    @GetMapping("/{id}/current-competitor")
    public R<Long> currentCompetitor(@NotNull(message = "场次ID不能为空") @PathVariable Long id) {
        directorScopeGuard.assertMatchInTournament(id);
        return R.ok(currentCompetitorStore.getMatchCurrentCompetitor(id));
    }

    /**
     * 标记场次当前上场选手(海选大屏):MC 点击选手名字后调用,仅标记并广播,不参与结算。
     * competitorId 传 null 清除标记。
     */
    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY})
    @SaCheckPermission("game:match:edit")
    @Log(title = "标记当前上场选手", businessType = BusinessType.UPDATE)
    @PutMapping("/{id}/current-competitor")
    public R<Void> setCurrentCompetitor(@NotNull(message = "场次ID不能为空") @PathVariable Long id,
                                        @RequestBody Map<String, Object> body) {
        directorScopeGuard.assertMatchInTournament(id);
        Object cid = body == null ? null : body.get("competitorId");
        Long competitorId = cid == null ? null : Long.valueOf(cid.toString());
        currentCompetitorStore.setMatchCurrentCompetitor(id, competitorId);
        return R.ok();
    }

    /**
     * 回退单场结算(调试用):级联清下游占位、清本场分数、场次回 GAMING
     */
    @ApiAuth({AuthMode.JWT, AuthMode.DIRECTOR_KEY})
    @SaCheckPermission("game:match:edit")
    @Log(title = "重置比赛结果", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PostMapping("/{id}/reset")
    public R<Void> reset(@NotNull(message = "场次ID不能为空") @PathVariable Long id) {
        directorScopeGuard.assertMatchInTournament(id);
        tMatchResultService.resetMatch(id);
        return R.ok();
    }
}
