package com.dance.street.game.controller;

import com.dance.street.game.domain.bo.FreeMatchAdvanceBo;
import com.dance.street.game.domain.bo.StartMatchBo;
import com.dance.street.game.domain.bo.FreeMatchBo;
import com.dance.street.game.domain.bo.SubmitResultBo;
import com.dance.street.game.stage.knockout.CaptureStage;
import com.dance.street.game.domain.bo.TMatchBo;
import com.dance.street.game.domain.bo.TStageBo;
import com.dance.street.game.domain.bo.TCompetitorBo;
import com.dance.street.game.domain.vo.MatchResultVo;
import com.dance.street.game.domain.vo.StageCompleteVo;
import com.dance.street.game.domain.vo.ArenaOverviewVo;
import com.dance.street.game.domain.vo.TCompetitorVo;
import com.dance.street.game.domain.vo.TMatchVo;
import com.dance.street.game.domain.vo.TStageVo;
import com.dance.street.game.domain.vo.ScoreDetailWidgetVo;
import com.dance.street.game.domain.vo.TTournamentVo;
import com.dance.street.game.domain.vo.WidgetScoreDetailTargetVo;
import com.dance.street.game.interceptor.DirectorAuthInterceptor;
import com.dance.street.game.match.MatchExecutionService;
import com.dance.street.game.roster.StageRosterService;
import com.dance.street.game.service.ITMatchService;
import com.dance.street.game.service.ITCompetitorService;
import com.dance.street.game.service.ITTournamentService;
import com.dance.street.game.service.impl.MatchCurrentCompetitorStore;
import com.dance.street.game.service.impl.WidgetScoreDetailService;
import com.dance.street.game.stage.arena.ArenaStage;
import com.dance.street.game.stage.audition.AuditionStage;
import com.dance.street.game.stage.freematch.FreeMatchStage;
import com.dance.street.game.stage.StageService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.springframework.web.bind.annotation.*;
import org.springframework.validation.annotation.Validated;

import java.util.List;
import java.util.Objects;

/**
 * 手机导播台接口：全部走赛事 auth_key 鉴权(DirectorAuthInterceptor),与管理员接口隔离。
 * 所有操作都校验资源归属当前赛事,防止越权操作其他赛事。
 *
 * @author duane
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/game/director")
public class DirectorController {

    private final ITTournamentService tournamentService;
    private final StageService stageService;
    private final StageRosterService rosterService;
    private final ArenaStage arenaStage;
    private final AuditionStage auditionStage;
    private final FreeMatchStage freeMatchStage;
    private final MatchCurrentCompetitorStore currentCompetitorStore;
    private final ITMatchService matchService;
    private final ITCompetitorService competitorService;
    private final CaptureStage captureStage;

    @Log(title = "导播台俘虏选人", businessType = BusinessType.UPDATE)
    @PostMapping("/match/{id}/capture/{playerId}")
    public R<Void> capture(@PathVariable Long id, @PathVariable Long playerId, HttpServletRequest request) {
        assertMatchInTournament(currentTournament(request), id);
        captureStage.capture(id, playerId);
        return R.ok();
    }

    private final MatchExecutionService matchResultService;
    private final WidgetScoreDetailService widgetScoreDetailService;

    /**
     * 获取当前认证赛事信息(名称等)
     */
    @GetMapping("/tournament")
    public R<TTournamentVo> tournament(HttpServletRequest request) {
        return R.ok(currentTournament(request));
    }

    /**
     * 赛段列表(仅当前赛事)
     */
    @GetMapping("/stage/list")
    public R<List<TStageVo>> stageList(@RequestParam("tournamentId") Long tournamentId,
                                       HttpServletRequest request) {
        TTournamentVo tournament = currentTournament(request);
        if (!Objects.equals(tournament.getId(), tournamentId)) {
            throw new ServiceException("赛事凭证与请求不匹配");
        }
        TStageBo bo = new TStageBo();
        bo.setTournamentId(tournamentId);
        List<TStageVo> stages = stageService.queryList(bo);
        stageService.fillAwaitingAdvancement(stages);
        return R.ok(stages);
    }

    /**
     * 跳过中间态确认(仅开启「跳过中间态确认阶段」配置时可用):
     * MC 导播台开始赛段时弹窗确认后调用,把<b>本赛段自己的</b>中间层名单整单物化。
     */
    @Log(title = "导播台确认晋级", businessType = BusinessType.UPDATE)
    @PostMapping("/stage/{id}/advance")
    public R<Integer> advanceStage(@PathVariable("id") Long id, HttpServletRequest request) {
        TTournamentVo tournament = currentTournament(request);
        assertStageInTournament(tournament, id);
        if (!stageService.isAutoConfirmAdvancement(tournament.getId())) {
            throw new ServiceException("未开启「跳过中间态确认阶段」配置,请先在管理端中间态确认晋级");
        }
        return R.ok(rosterService.applyRoster(id));
    }

    /**
     * 场次列表(按赛段,校验赛段属于当前赛事)
     */
    @GetMapping("/match/list")
    public R<List<TMatchVo>> matchList(@RequestParam("stageId") Long stageId,
                                       HttpServletRequest request) {
        TTournamentVo tournament = currentTournament(request);
        assertStageInTournament(tournament, stageId);
        TMatchBo bo = new TMatchBo();
        bo.setStageId(stageId);
        return R.ok(matchService.queryList(bo));
    }

    /**
     * 开始赛段:DRAFT→GAMING
     */
    @Log(title = "导播台开始赛段", businessType = BusinessType.UPDATE)
    @PutMapping("/stage/{id}/start")
    public R<Void> startStage(@PathVariable("id") Long id, HttpServletRequest request) {
        assertStageInTournament(currentTournament(request), id);
        stageService.startStage(id);
        return R.ok();
    }

    /**
     * 完成赛段:GAMING→SETTLED。
     */
    @Log(title = "导播台完成赛段", businessType = BusinessType.UPDATE)
    @PutMapping("/stage/{id}/complete")
    public R<StageCompleteVo> completeStage(@PathVariable("id") Long id, HttpServletRequest request) {
        assertStageInTournament(currentTournament(request), id);
        return R.ok(stageService.completeStage(id));
    }

    /**
     * 导播台重置赛段为草稿(排错/重抽签用):清除已生成对阵,参赛方回退待定,可重新生成。
     */
    @Log(title = "导播台重置赛段草稿", businessType = BusinessType.UPDATE)
    @PostMapping("/stage/{id}/reset-to-draft")
    public R<Void> resetStageToDraft(@PathVariable("id") Long id, HttpServletRequest request) {
        assertStageInTournament(currentTournament(request), id);
        stageService.resetStageToDraft(id);
        return R.ok();
    }

    /**
     * 擂台赛:创建并开始下一场对决
     */
    @Log(title = "导播台擂台下一场", businessType = BusinessType.UPDATE)
    @PostMapping("/stage/{id}/arena-next")
    public R<Void> arenaNext(@PathVariable("id") Long id, HttpServletRequest request) {
        assertStageInTournament(currentTournament(request), id);
        arenaStage.startNextArenaMatch(id);
        return R.ok();
    }

    /**
     * 擂台赛临时弃权:当前对决立即结算为对手胜但不计分,
     * 该选手排到队尾,后续仍参与轮转与排名
     */
    @Log(title = "导播台擂台临时弃权", businessType = BusinessType.UPDATE)
    @PostMapping("/stage/{id}/arena-temp-withdraw")
    public R<Void> arenaTempWithdraw(@PathVariable("id") Long id,
                                     @RequestParam Long competitorId,
                                     HttpServletRequest request) {
        assertStageInTournament(currentTournament(request), id);
        arenaStage.tempWithdrawArenaCompetitor(id, competitorId);
        return R.ok();
    }

    /**
     * 擂台赛总览:轮转队列(含每人积分)与当前对决。
     */
    @GetMapping("/stage/{id}/arena-overview")
    public R<ArenaOverviewVo> arenaOverview(@PathVariable("id") Long id, HttpServletRequest request) {
        assertStageInTournament(currentTournament(request), id);
        return R.ok(arenaStage.getArenaOverview(id));
    }

    /**
     * 自由对抗:本赛段参赛选手(供导播台选人对战 / 勾选晋级)
     */
    @GetMapping("/stage/{id}/competitors")
    public R<List<TCompetitorVo>> stageCompetitors(@PathVariable("id") Long id, HttpServletRequest request) {
        assertStageInTournament(currentTournament(request), id);
        TCompetitorBo bo = new TCompetitorBo();
        bo.setStageId(id);
        return R.ok(competitorService.queryList(bo));
    }

    /**
     * 自由对抗:手动添加一场对战(线下抽签/指认确定的两名选手),返回新建场次ID
     */
    @Log(title = "导播台自由对添加对战", businessType = BusinessType.INSERT)
    @PostMapping("/stage/{id}/free-match")
    public R<Long> createFreeMatch(@PathVariable("id") Long id,
                                   @Validated @RequestBody FreeMatchBo bo,
                                   HttpServletRequest request) {
        assertStageInTournament(currentTournament(request), id);
        return R.ok(freeMatchStage.createFreeMatch(id, bo.getCompetitorAId(), bo.getCompetitorBId()));
    }

    /**
     * 自由对抗:删除一场对战(误加时使用,已结算场次需先重置)
     */
    @Log(title = "导播台自由对删除对战", businessType = BusinessType.DELETE)
    @DeleteMapping("/match/{id}/free-match")
    public R<Void> deleteFreeMatch(@PathVariable("id") Long id, HttpServletRequest request) {
        assertMatchInTournament(currentTournament(request), id);
        freeMatchStage.deleteFreeMatch(id);
        return R.ok();
    }

    /**
     * 自由对抗:手动选择晋级者(任意人数),未选中的标记淘汰
     */
    @Log(title = "导播台自由对选择晋级", businessType = BusinessType.UPDATE)
    @PutMapping("/stage/{id}/free-match-advancers")
    public R<Integer> selectFreeMatchAdvancers(@PathVariable("id") Long id,
                                               @RequestBody FreeMatchAdvanceBo bo,
                                               HttpServletRequest request) {
        assertStageInTournament(currentTournament(request), id);
        return R.ok(freeMatchStage.selectFreeMatchAdvancers(id, bo.getCompetitorIds()));
    }

    /**
     * 开始指定场次
     */
    @Log(title = "导播台开始场次", businessType = BusinessType.UPDATE)
    @PostMapping("/match/{id}/start")
    public R<Void> startMatch(@PathVariable("id") Long id,
                              @RequestParam(value = "format", required = false) String format,
                              @RequestBody(required = false) StartMatchBo bo,
                              HttpServletRequest request) {
        assertMatchInTournament(currentTournament(request), id);
        String resolved = (bo != null && bo.getFormat() != null && !bo.getFormat().isBlank())
            ? bo.getFormat() : format;
        matchResultService.startMatch(id, resolved);
        return R.ok();
    }

    /**
     * 取消开始场次(误触回退):GAMING → PENDING,清空本场已提交分数/结果,
     * 用于导播台点错「开始」后还原为待开始。仅淘汰赛支持。
     */
    @Log(title = "导播台取消开始场次", businessType = BusinessType.UPDATE)
    @PostMapping("/match/{id}/cancel-start")
    public R<Void> cancelStartMatch(@PathVariable("id") Long id, HttpServletRequest request) {
        assertMatchInTournament(currentTournament(request), id);
        matchResultService.cancelStartMatch(id);
        return R.ok();
    }


    /**
     * 回退单场结算(调试用)
     */
    @Log(title = "导播台重置场次", businessType = BusinessType.UPDATE)
    @PostMapping("/match/{id}/reset")
    public R<Void> resetMatch(@PathVariable("id") Long id, HttpServletRequest request) {
        assertMatchInTournament(currentTournament(request), id);
        matchResultService.resetMatch(id);
        return R.ok();
    }

    /**
     * 重置指定局(BO 多局制):保留预建后续局、清空该局及之后判罚,场次回到该局进行中。
     */
    @Log(title = "导播台重置局", businessType = BusinessType.UPDATE)
    @PostMapping("/match/{id}/round/{roundSequence}/reset")
    public R<Void> resetRound(@PathVariable("id") Long id,
                              @PathVariable("roundSequence") Long roundSequence,
                              HttpServletRequest request) {
        assertMatchInTournament(currentTournament(request), id);
        matchResultService.resetRound(id, roundSequence);
        return R.ok();
    }

    /**
     * 手动切换当前局(BO 多局制):不清空判罚,只切换当前生效的 GAMING 轮。
     */
    @Log(title = "导播台切换当前局", businessType = BusinessType.UPDATE)
    @PostMapping("/match/{id}/round/{roundSequence}/current")
    public R<Void> switchCurrentRound(@PathVariable("id") Long id,
                                      @PathVariable("roundSequence") Long roundSequence,
                                      HttpServletRequest request) {
        assertMatchInTournament(currentTournament(request), id);
        matchResultService.switchCurrentRound(id, roundSequence);
        return R.ok();
    }

    /**
     * 提交比赛结果
     */
    @Log(title = "导播台提交结果", businessType = BusinessType.UPDATE)
    @PostMapping("/match/{id}/submit-result")
    public R<MatchResultVo> submitResult(@PathVariable("id") Long id,
                                         @RequestBody SubmitResultBo bo,
                                         HttpServletRequest request) {
        assertMatchInTournament(currentTournament(request), id);
        bo.setMatchId(id);
        return R.ok(matchResultService.submitResult(bo));
    }

    /**
     * 导播台确认公布结果(MANUAL 模式)
     */
    @Log(title = "导播台公布结果", businessType = BusinessType.UPDATE)
    @PostMapping("/match/{id}/publish-result")
    public R<MatchResultVo> publishResult(@PathVariable("id") Long id, HttpServletRequest request) {
        assertMatchInTournament(currentTournament(request), id);
        return R.ok(matchResultService.publishResult(id));
    }

    /**
     * 海选加赛「手动指定晋级」:仅加赛场次、且赛段配置为「指定晋级人员」时可用。
     * 指定的人由服务端按 seedRank 升序规范,后续「完成赛段」按此结算。
     */
    @Log(title = "导播台指定加赛晋级", businessType = BusinessType.UPDATE)
    @PostMapping("/match/{id}/tiebreak-advance")
    public R<Void> designateTiebreakAdvance(@PathVariable("id") Long id,
                                            @RequestBody(required = false) com.dance.street.game.domain.bo.TiebreakAdvanceBo bo,
                                            HttpServletRequest request) {
        assertMatchInTournament(currentTournament(request), id);
        auditionStage.designateTiebreakAdvance(id, bo == null ? null : bo.getCompetitorIds());
        return R.ok();
    }

    /**
     * 标记场次当前上场选手(海选大屏):MC 点击选手名字后调用,仅标记并广播,不参与结算。
     * competitorId 传 null 清除标记。
     */
    @Log(title = "标记当前上场选手", businessType = BusinessType.UPDATE)
    @PutMapping("/match/{id}/current-competitor")
    public R<Void> setCurrentCompetitor(@PathVariable("id") Long id,
                                        @RequestBody java.util.Map<String, Object> body,
                                        HttpServletRequest request) {
        assertMatchInTournament(currentTournament(request), id);
        Object cid = body.get("competitorId");
        Long competitorId = cid == null ? null : Long.valueOf(cid.toString());
        currentCompetitorStore.setMatchCurrentCompetitor(id, competitorId);
        return R.ok();
    }

    /** 查询场次当前标记的上场选手(导播台高亮用);未标记返回 null */
    @GetMapping("/match/{id}/current-competitor")
    public R<Long> getCurrentCompetitor(@PathVariable("id") Long id, HttpServletRequest request) {
        assertMatchInTournament(currentTournament(request), id);
        return R.ok(currentCompetitorStore.getMatchCurrentCompetitor(id));
    }

    /**
     * 当前赛事下全部「评分详情」组件(供 MC 选择推送到哪个 widgetId)。
     * 无此类组件时返回空列表,前端不应弹错误。
     */
    @GetMapping("/score-detail-widgets")
    public R<List<ScoreDetailWidgetVo>> listScoreDetailWidgets(HttpServletRequest request) {
        return R.ok(widgetScoreDetailService.listForTournament(currentTournament(request).getId()));
    }

    /**
     * 查询某个评分详情组件当前推送的场次/选手;未推送返回 null。
     */
    @GetMapping("/widget/{id}/score-detail")
    public R<WidgetScoreDetailTargetVo> getScoreDetailTarget(@PathVariable("id") Long id,
                                                             HttpServletRequest request) {
        return R.ok(widgetScoreDetailService.getTarget(currentTournament(request).getId(), id));
    }

    /**
     * 将指定场次选手的评分详情推到某个评分详情组件,或清除该组件当前推送。
     * body 中 matchId、competitorId 都为空(或省略)时清除;必须成对出现。
     */
    @Log(title = "推送评分详情", businessType = BusinessType.UPDATE)
    @PutMapping("/widget/{id}/score-detail")
    public R<Void> setScoreDetailTarget(@PathVariable("id") Long id,
                                        @RequestBody(required = false) java.util.Map<String, Object> body,
                                        HttpServletRequest request) {
        Long matchId = readLong(body, "matchId");
        Long competitorId = readLong(body, "competitorId");
        widgetScoreDetailService.setTarget(currentTournament(request).getId(), id, matchId, competitorId);
        return R.ok();
    }

    private Long readLong(java.util.Map<String, Object> body, String key) {
        if (body == null) {
            return null;
        }
        Object v = body.get(key);
        if (v == null || "".equals(v.toString().trim()) || "null".equalsIgnoreCase(v.toString().trim())) {
            return null;
        }
        try {
            return Long.valueOf(v.toString().trim());
        } catch (NumberFormatException e) {
            throw new ServiceException(key + " 格式不正确");
        }
    }

    private TTournamentVo currentTournament(HttpServletRequest request) {
        return (TTournamentVo) request.getAttribute(DirectorAuthInterceptor.DIRECTOR_ATTR);
    }

    private void assertStageInTournament(TTournamentVo tournament, Long stageId) {
        TStageVo stage = stageService.queryById(stageId);
        if (stage == null || !Objects.equals(stage.getTournamentId(), tournament.getId())) {
            throw new ServiceException("赛段不存在或不属于当前赛事");
        }
    }

    private void assertMatchInTournament(TTournamentVo tournament, Long matchId) {
        TMatchVo match = matchService.queryById(matchId);
        if (match == null || !Objects.equals(match.getTournamentId(), tournament.getId())) {
            throw new ServiceException("场次不存在或不属于当前赛事");
        }
    }
}
