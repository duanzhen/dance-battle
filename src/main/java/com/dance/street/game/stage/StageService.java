package com.dance.street.game.stage;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TCompetitorMember;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TRefereeStage;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.TStageRosterEntry;
import com.dance.street.game.domain.TTournament;
import com.dance.street.game.domain.TVisWidget;
import com.dance.street.game.domain.bo.GenerateMatchesBo;
import com.dance.street.game.domain.bo.InitializeStageBo;
import com.dance.street.game.domain.bo.SeedOrderBo;
import com.dance.street.game.domain.bo.TStageBo;
import com.dance.street.game.domain.bo.TStageConfigBo;
import com.dance.street.game.domain.bo.TStageRosterGroupBo;
import com.dance.street.game.domain.vo.PreBracketVo;
import com.dance.street.game.domain.vo.StageCompleteVo;
import com.dance.street.game.domain.vo.StageFlowVo;
import com.dance.street.game.domain.vo.TStageRosterVo;
import com.dance.street.game.domain.vo.TStageVo;
import com.dance.street.game.roster.RosterConstants;
import com.dance.street.game.common.SnowflakeJson;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.common.enums.OutcomeStatusEnum;
import com.dance.street.game.common.enums.StageModeEnum;
import com.dance.street.game.mapper.TCompetitorMapper;
import com.dance.street.game.mapper.TCompetitorMemberMapper;
import com.dance.street.game.mapper.TMatchMapper;
import com.dance.street.game.mapper.TMatchParticipantMapper;
import com.dance.street.game.mapper.TRefereeStageMapper;
import com.dance.street.game.mapper.TStageMapper;
import com.dance.street.game.mapper.TStageRosterEntryMapper;
import com.dance.street.game.mapper.TTournamentMapper;
import com.dance.street.game.mapper.TVisWidgetMapper;
import com.dance.street.game.roster.StageRosterService;
import com.dance.street.game.service.RefereeSseNotifier;
import com.dance.street.game.service.TournamentEventNotifier;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * 赛段黑盒外部标准服务:
 * 负责所有赛制共享的外壳逻辑——赛段 CRUD、链表与流程图查询、配置变更锁、空草稿删除,
 * 以及「输入有序名单 → 赛段黑盒运行 → 输出有序名单并驱动下游 Roster」的标准生命周期编排。
 *
 * <p>各赛制黑盒内部的建场、判分、结算及专属动作全部继承自 {@link AbstractStage},
 * 前端/控制器针对特定赛制的内部操作直接调用对应 Stage 子类,不绕经本服务。</p>
 */
@Slf4j
@Service
public class StageService {

    private final TStageMapper baseMapper;
    private final TTournamentMapper tournamentMapper;
    private final TMatchMapper matchMapper;
    private final TMatchParticipantMapper participantMapper;
    private final TCompetitorMapper competitorMapper;
    private final TCompetitorMemberMapper competitorMemberMapper;
    private final TRefereeStageMapper refereeStageMapper;
    private final TStageRosterEntryMapper rosterEntryMapper;
    private final TVisWidgetMapper visWidgetMapper;
    private final StageChain stageChain;
    private final StageFlowQuery stageFlowQuery;
    private final StageRosterService rosterService;
    private final RefereeSseNotifier refereeSseNotifier;
    private final TournamentEventNotifier tournamentEventNotifier;
    private final Map<StageModeEnum, AbstractStage> stagesByMode = new EnumMap<>(StageModeEnum.class);

    public StageService(TStageMapper baseMapper,
                        TTournamentMapper tournamentMapper,
                        TMatchMapper matchMapper,
                        TMatchParticipantMapper participantMapper,
                        TCompetitorMapper competitorMapper,
                        TCompetitorMemberMapper competitorMemberMapper,
                        TRefereeStageMapper refereeStageMapper,
                        TStageRosterEntryMapper rosterEntryMapper,
                        TVisWidgetMapper visWidgetMapper,
                        StageChain stageChain,
                        StageFlowQuery stageFlowQuery,
                        StageRosterService rosterService,
                        RefereeSseNotifier refereeSseNotifier,
                        TournamentEventNotifier tournamentEventNotifier,
                        List<AbstractStage> stageModes) {
        this.baseMapper = baseMapper;
        this.tournamentMapper = tournamentMapper;
        this.matchMapper = matchMapper;
        this.participantMapper = participantMapper;
        this.competitorMapper = competitorMapper;
        this.competitorMemberMapper = competitorMemberMapper;
        this.refereeStageMapper = refereeStageMapper;
        this.rosterEntryMapper = rosterEntryMapper;
        this.visWidgetMapper = visWidgetMapper;
        this.stageChain = stageChain;
        this.stageFlowQuery = stageFlowQuery;
        this.rosterService = rosterService;
        this.refereeSseNotifier = refereeSseNotifier;
        this.tournamentEventNotifier = tournamentEventNotifier;
        for (AbstractStage s : stageModes) {
            AbstractStage prev = this.stagesByMode.put(s.mode(), s);
            if (prev != null) {
                throw new IllegalStateException("赛制重复注册: " + s.mode());
            }
        }
    }

    /** 按赛制编码定位对应的赛段黑盒实现。 */
    public AbstractStage stageOf(String modeCode) {
        return stageOf(StageModeEnum.require(modeCode));
    }

    public AbstractStage stageOf(StageModeEnum mode) {
        AbstractStage impl = stagesByMode.get(mode);
        if (impl == null) {
            throw new ServiceException("未注册的赛段模式实现: {}", mode);
        }
        return impl;
    }

    /** 返回尚未绑定 AbstractStage 子类的赛制编码列表(供完整性单测校验)。 */
    public List<String> uncoveredModes() {
        List<String> uncovered = new ArrayList<>();
        for (StageModeEnum mode : StageModeEnum.values()) {
            if (!stagesByMode.containsKey(mode)) {
                uncovered.add(mode.getCode());
            }
        }
        return uncovered;
    }

    // ==================== 1. 查询、流程图与列表装配 ====================

    public TStage requireStage(Long stageId) {
        TStage stage = baseMapper.selectById(stageId);
        if (stage == null) {
            throw new ServiceException("赛段不存在");
        }
        return stage;
    }

    public TStageVo queryById(Long id) {
        TStageVo vo = baseMapper.selectVoById(id);
        fillChainPrev(vo);
        return vo;
    }

    public TableDataInfo<TStageVo> queryPageList(TStageBo bo, PageQuery pageQuery) {
        LambdaQueryWrapper<TStage> lqw = buildQueryWrapper(bo);
        Page<TStageVo> result = baseMapper.selectVoPage(pageQuery.build(), lqw);
        enrichIncoming(result.getRecords());
        return TableDataInfo.build(result);
    }

    public List<TStageVo> queryList(TStageBo bo) {
        List<TStageVo> list = baseMapper.selectVoList(buildQueryWrapper(bo));
        enrichIncoming(list);
        return list;
    }

    public TStageVo getFirstStageByTournamentId(Long tournamentId) {
        TStage head = stageChain.headOf(tournamentId);
        return head == null ? null : MapstructUtils.convert(head, TStageVo.class);
    }

    public StageFlowVo getFlowByTournamentId(Long tournamentId) {
        return stageFlowQuery.getFlowByTournamentId(tournamentId, null);
    }

    public StageFlowVo getFlowByTournamentId(Long tournamentId, Long stageId) {
        return stageFlowQuery.getFlowByTournamentId(tournamentId, stageId);
    }

    public PreBracketVo getPreBracket(Long stageId) {
        return stageFlowQuery.getPreBracket(stageId);
    }

    public boolean isAutoConfirmAdvancement(Long tournamentId) {
        if (tournamentId == null) {
            return false;
        }
        TTournament t = tournamentMapper.selectById(tournamentId);
        if (t == null || StringUtils.isBlank(t.getThemeConfig())) {
            return true;
        }
        try {
            return cn.hutool.json.JSONUtil.parseObj(t.getThemeConfig())
                .getBool("autoConfirmAdvancement", true);
        } catch (Exception e) {
            return true;
        }
    }

    public void fillAwaitingAdvancement(List<TStageVo> stages) {
        if (stages == null || stages.isEmpty()) {
            return;
        }
        Set<Long> tournamentIds = stages.stream()
            .map(TStageVo::getTournamentId).filter(Objects::nonNull).collect(Collectors.toSet());
        if (tournamentIds.isEmpty()) {
            return;
        }
        Map<Long, Boolean> skipConfirmByTid = new HashMap<>();
        for (Long tid : tournamentIds) {
            skipConfirmByTid.put(tid, isAutoConfirmAdvancement(tid));
        }

        List<TStage> allStages = baseMapper.selectList(Wrappers.<TStage>lambdaQuery()
            .in(TStage::getTournamentId, tournamentIds));
        Map<Long, TStage> stageById = allStages.stream()
            .collect(Collectors.toMap(TStage::getId, s -> s, (a, b) -> a));
        Map<Long, Long> prevByStage = new HashMap<>();
        for (Long tid : tournamentIds) {
            prevByStage.putAll(stageChain.prevIdsFromChain(tid));
        }
        Map<Long, List<Long>> sourcesByStage = new HashMap<>();
        rosterService.listByTargets(
            stages.stream().map(TStageVo::getId).filter(Objects::nonNull).toList()
        ).forEach((targetId, list) -> {
            List<TStageRosterGroupBo> groups = list.isEmpty() ? List.of() : list.get(0).getGroups();
            sourcesByStage.put(targetId, groups.stream()
                .map(TStageRosterGroupBo::getSourceStageId)
                .filter(Objects::nonNull).distinct().toList());
        });

        Set<Long> involved = new HashSet<>();
        for (TStageVo s : stages) {
            if (s.getId() != null) involved.add(s.getId());
            involved.addAll(sourcesByStage.getOrDefault(s.getId(), List.of()));
        }
        Map<Long, long[]> stats = new HashMap<>();
        if (!involved.isEmpty()) {
            for (TCompetitor c : competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
                .in(TCompetitor::getStageId, involved)
                .select(TCompetitor::getStageId, TCompetitor::getOutcomeStatus, TCompetitor::getSourceCompetitorId))) {
                long[] st = stats.computeIfAbsent(c.getStageId(), k -> new long[3]);
                if (c.getSourceCompetitorId() != null) st[0]++;
                if (OutcomeStatusEnum.ADVANCE.getCode().equals(c.getOutcomeStatus())) st[1]++;
                else if (OutcomeStatusEnum.PENDING.getCode().equals(c.getOutcomeStatus())) st[2]++;
            }
        }
        for (TStageVo stage : stages) {
            stage.setPrevStageId(prevByStage.get(stage.getId()));
            if (stage.getTournamentId() != null && skipConfirmByTid.containsKey(stage.getTournamentId())) {
                stage.setSkipConfirm(skipConfirmByTid.get(stage.getTournamentId()));
            }
            List<Long> sources = sourcesByStage.getOrDefault(stage.getId(), List.of());
            if (sources.isEmpty()) continue;
            boolean allSettled = sources.stream().allMatch(id -> {
                TStage src = stageById.get(id);
                return src != null && StageConstants.STAGE_SETTLED.equals(src.getStatus());
            });
            if (!allSettled || stats.getOrDefault(stage.getId(), new long[3])[0] > 0) {
                continue;
            }
            long candidates = sources.stream().mapToLong(id -> {
                long[] s = stats.getOrDefault(id, new long[3]);
                return s[1] + s[2];
            }).sum();
            stage.setAwaitingAdvancement(candidates > 0);
        }
    }

    // ==================== 2. 新建、配置保存与删除 ====================

    @Transactional(rollbackFor = Exception.class)
    public TStageVo insertByBo(TStageBo bo) {
        TStage add = MapstructUtils.convert(bo, TStage.class);
        if (add.getTournamentId() == null || tournamentMapper.selectById(add.getTournamentId()) == null) {
            throw new ServiceException("赛段必须归属一个有效赛事");
        }
        if (StringUtils.isBlank(add.getName())) {
            throw new ServiceException("赛段名称不能为空");
        }
        if (StringUtils.isBlank(add.getStageMode())) {
            throw new ServiceException("赛段模式不能为空");
        }
        StageModeEnum mode = StageModeEnum.require(add.getStageMode());
        AbstractStage impl = stageOf(mode);
        if (StringUtils.isBlank(add.getStatus())) {
            add.setStatus(StageConstants.STAGE_DRAFT);
        }
        if (!StageConstants.STAGE_DRAFT.equals(add.getStatus())) {
            throw new ServiceException("新建赛段必须从 DRAFT 开始，不能直接写入状态 {}", add.getStatus());
        }

        normalizeAndValidateConfig(add, null, mode, impl);

        Long afterStageId = bo.getAfterStageId();
        add.setNextStageId(null);
        baseMapper.insert(add);
        bo.setId(add.getId());
        stageChain.insertAfter(add, afterStageId);

        rosterService.ensureRosterForStage(add);
        if (add.getNextStageId() != null) {
            rosterService.reconcileAfterStageInsert(afterStageId, add.getId(), add.getNextStageId());
        }
        impl.onConfigSaved(add, true);

        TStageVo vo = MapstructUtils.convert(add, TStageVo.class);
        fillChainPrev(vo);
        return vo;
    }

    @Transactional(rollbackFor = Exception.class)
    public TStageVo updateConfig(TStageConfigBo bo) {
        TStage patch = new TStage();
        patch.setId(bo.getId());
        patch.setName(bo.getName());
        patch.setStageMode(bo.getStageMode());
        patch.setMembers(bo.getMembers());
        patch.setVisualColIndex(bo.getVisualColIndex());
        patch.setRuleConfig(bo.getRuleConfig());
        patch.setStatus(bo.getStatus());
        patch.setTeamCountStart(bo.getTeamCountStart());
        patch.setTeamCountEnd(bo.getTeamCountEnd());
        patch.setVisualConfig(bo.getVisualConfig());
        patch.setRemark(bo.getRemark());
        return applyConfigUpdate(patch);
    }

    private TStageVo applyConfigUpdate(TStage patch) {
        if (patch.getId() == null) {
            throw new ServiceException("赛段ID不能为空");
        }
        TStage oldStage = baseMapper.selectById(patch.getId());
        if (oldStage == null) {
            throw new ServiceException("赛段不存在: {}", patch.getId());
        }
        if (patch.getStatus() != null && !Objects.equals(oldStage.getStatus(), patch.getStatus())) {
            throw new ServiceException(
                "赛段状态只能通过开始、完成或重置流程变更，不能直接标记为 {}（当前 {}）",
                patch.getStatus(), oldStage.getStatus());
        }
        boolean ruleConfigChanged = changed(oldStage.getRuleConfig(), patch.getRuleConfig())
            && !onlyResultPublishConfigChanged(oldStage.getRuleConfig(), patch.getRuleConfig());
        if (!StageConstants.STAGE_DRAFT.equals(oldStage.getStatus())
            && (changed(oldStage.getStageMode(), patch.getStageMode())
            || changed(oldStage.getMembers(), patch.getMembers())
            || changed(oldStage.getTeamCountStart(), patch.getTeamCountStart())
            || changed(oldStage.getTeamCountEnd(), patch.getTeamCountEnd())
            || ruleConfigChanged)) {
            throw new ServiceException(
                "赛段[{}]已开始，赛制、人数及结果公布设置以外的规则已锁定；如需调整请先重置为草稿",
                oldStage.getName());
        }
        patch.setNextStageId(null);
        patch.setStatus(null);

        String effectiveMode = StringUtils.isNotBlank(patch.getStageMode())
            ? patch.getStageMode() : oldStage.getStageMode();
        StageModeEnum mode = StageModeEnum.require(effectiveMode);
        AbstractStage impl = stageOf(mode);
        normalizeAndValidateConfig(patch, oldStage, mode, impl);

        baseMapper.updateById(patch);

        TStage updated = baseMapper.selectById(patch.getId());
        impl.onConfigSaved(updated, false);
        if (liveConfigChanged(oldStage, updated)) {
            refereeSseNotifier.notifyStage(patch.getId(), "config");
            tournamentEventNotifier.notify(updated.getTournamentId(), updated.getId(), null, "config");
        }

        TStageVo vo = MapstructUtils.convert(updated, TStageVo.class);
        fillChainPrev(vo);
        return vo;
    }

    private void normalizeAndValidateConfig(TStage patch, TStage oldStage, StageModeEnum mode, AbstractStage impl) {
        if (patch.getMembers() != null && patch.getMembers() < 1) {
            throw new ServiceException("每队签到人数上限至少为 1");
        }
        if (oldStage != null && patch.getMembers() != null && changed(oldStage.getMembers(), patch.getMembers())
            && stageChain.isEntry(oldStage)) {
            List<TCompetitor> registered = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, oldStage.getId()));
            if (rosterService.memberPlayersOf(registered).values().stream().anyMatch(ids -> ids.size() > patch.getMembers())) {
                throw new ServiceException("已有队伍超过设置的人数上限，请先调整签到名单");
            }
        }
        Long start = patch.getTeamCountStart() != null
            ? patch.getTeamCountStart() : (oldStage == null ? null : oldStage.getTeamCountStart());
        Long end = patch.getTeamCountEnd() != null
            ? patch.getTeamCountEnd() : (oldStage == null ? null : oldStage.getTeamCountEnd());
        switch (mode) {
            case AUDITION, RANK -> mutateRuleConfig(patch, mode.getCode(), rc -> putIfMissing(rc, "advanceCount", end));
            case KNOCKOUT, CAPTURE -> mutateRuleConfig(patch, mode.getCode(), rc -> {
                Map<String, Object> ko = nestedMap(rc, "knockout");
                boolean c1 = putIfMissing(ko, "teamsCount", start);
                boolean c2 = putIfMissing(ko, "advanceCount", end);
                return c1 || c2;
            });
            case ARENA -> {
                if (end == null || end == 0L) {
                    patch.setTeamCountEnd(1L);
                }
                mutateRuleConfig(patch, mode.getCode(), null);
            }
            case FREE_MATCH -> mutateRuleConfig(patch, mode.getCode(), null);
        }
        impl.onConfigUpdating(patch, oldStage);
    }

    @Transactional(rollbackFor = Exception.class)
    public Boolean deleteWithValidByIds(Collection<Long> ids, Boolean isValid) {
        if (ids == null || ids.isEmpty()) {
            return false;
        }
        if (ids.size() > 1) {
            throw new ServiceException("一次只能删除一个赛段,请逐个删除");
        }
        List<TStage> deletingStages = baseMapper.selectList(Wrappers.<TStage>lambdaQuery().in(TStage::getId, ids));
        if (deletingStages.isEmpty()) {
            return false;
        }
        TStage deleted = deletingStages.getFirst();
        assertDeletableStage(deleted);
        if (baseMapper.selectCount(Wrappers.<TStage>lambdaQuery().eq(TStage::getParentStageId, deleted.getId())) > 0) {
            throw new ServiceException("赛段[{}]仍被子赛段引用,不能删除", deleted.getName());
        }

        List<Long> matchIds = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
                .eq(TMatch::getStageId, deleted.getId()))
            .stream().map(TMatch::getId).filter(Objects::nonNull).toList();
        if (!matchIds.isEmpty()) {
            long assigned = participantMapper.selectCount(Wrappers.<TMatchParticipant>lambdaQuery()
                .in(TMatchParticipant::getMatchId, matchIds)
                .eq(TMatchParticipant::getSlotKind, StageConstants.SLOT_PLAYER));
            if (assigned > 0) {
                throw new ServiceException("赛段场次已安排 {} 个参赛人员,不能删除", assigned);
            }
            assertNoExternalMatchReferences(deleted, matchIds);
        }

        Long successorId = successorOf(deleted);
        Set<Long> affectedTargets = rosterService.detachStageFromRosterGraph(deleted.getId(), successorId);

        stageOf(deleted.getStageMode()).deleteMatches(matchIds);
        deleteStageCompetitors(deleted.getId());
        refereeStageMapper.delete(Wrappers.<TRefereeStage>lambdaQuery().eq(TRefereeStage::getStageId, deleted.getId()));
        boolean removed = baseMapper.deleteById(deleted.getId()) > 0;

        stageChain.realignPointers(deleted.getTournamentId());
        if (deleted.getTournamentId() != null) {
            rosterService.ensureRosterForSurvivors(List.of(deleted.getTournamentId()));
        }
        rosterService.reconcileAfterStageDelete(affectedTargets);
        clearWidgetStageBindings(deleted, matchIds);
        if (deleted.getTournamentId() != null) {
            tournamentEventNotifier.notify(deleted.getTournamentId(), null, null, "stage");
        }
        return removed;
    }

    // ==================== 3. 黑盒外标准生命周期协议 ====================

    @Transactional(rollbackFor = Exception.class)
    public void initialize(InitializeStageBo bo) {
        TStage stage = requireStage(bo.getStageId());
        if (Long.valueOf(1L).equals(stage.getIsInitialized())) {
            throw new ServiceException("赛段已初始化,不可重复执行");
        }
        List<TCompetitor> comps = (bo.getCompetitorIds() != null && !bo.getCompetitorIds().isEmpty())
            ? competitorMapper.selectByIds(bo.getCompetitorIds())
            : competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stage.getId())
                .eq(TCompetitor::getOutcomeStatus, OutcomeStatusEnum.PENDING.getCode()));
        if (comps == null || comps.isEmpty()) {
            throw new ServiceException("赛段无可初始化的参赛方");
        }

        stageOf(stage.getStageMode()).initializeSeeds(comps);
        stage.setIsInitialized(1L);
        baseMapper.updateById(stage);
        tournamentEventNotifier.notify(stage.getTournamentId(), stage.getId(), null, "stage");
    }

    @Transactional(rollbackFor = Exception.class)
    public void generateMatches(GenerateMatchesBo bo) {
        TStage stage = requireStage(bo.getStageId());
        Long stageId = stage.getId();
        stageOf(stage.getStageMode()).generateMatches(stage, bo.getRuleConfig(), () -> autoInit(stageId));
        if (!StageModeEnum.FREE_MATCH.getCode().equals(stage.getStageMode())) {
            tournamentEventNotifier.notify(stage.getTournamentId(), stageId, null, "stage");
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void startStage(Long stageId) {
        TStage stage = requireStage(stageId);
        if (!StageConstants.STAGE_DRAFT.equals(stage.getStatus())) {
            throw new ServiceException("仅规划中(DRAFT)状态的赛段可开始,当前: {}", stage.getStatus());
        }
        StageModeEnum mode = StageModeEnum.require(stage.getStageMode());
        AbstractStage impl = stageOf(mode);
        impl.checkBeforeStart(stage);
        rosterService.assertStageStartable(stageId);

        long exist = matchMapper.selectCount(Wrappers.<TMatch>lambdaQuery().eq(TMatch::getStageId, stageId));
        if (exist == 0) {
            long entrants = competitorMapper.selectCount(Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stageId)
                .ne(TCompetitor::getOutcomeStatus, OutcomeStatusEnum.WITHDRAWN.getCode()));
            if (entrants > 0) {
                if (!Long.valueOf(1L).equals(stage.getIsInitialized())) {
                    autoInit(stageId);
                    stage = requireStage(stageId);
                }
                if (mode == StageModeEnum.AUDITION || mode == StageModeEnum.RANK || mode.knockout()) {
                    GenerateMatchesBo gm = new GenerateMatchesBo();
                    gm.setStageId(stageId);
                    generateMatches(gm);
                }
            }
        } else if (!Long.valueOf(1L).equals(stage.getIsInitialized())) {
            long pendingComps = competitorMapper.selectCount(Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stageId)
                .eq(TCompetitor::getOutcomeStatus, OutcomeStatusEnum.PENDING.getCode()));
            if (pendingComps > 0) {
                autoInit(stageId);
            }
        }

        stage = requireStage(stageId);
        impl.checkAfterMatchesReady(stage);
        ensureStageGaming(stageId);
        impl.onStageStarted(stage);
    }

    @Transactional(rollbackFor = Exception.class)
    public void ensureStageGaming(Long stageId) {
        TStage stage = requireStage(stageId);
        if (!StageConstants.STAGE_DRAFT.equals(stage.getStatus())) {
            return;
        }
        TStage upd = new TStage();
        upd.setId(stageId);
        upd.setStatus(StageConstants.STAGE_GAMING);
        baseMapper.updateById(upd);
        refereeSseNotifier.notifyStage(stageId, "stage");
        tournamentEventNotifier.notify(stage.getTournamentId(), stageId, null, "stage");
    }

    public void assertRefereesEditable(Long stageId) {
        if (stageId == null) {
            return;
        }
        TStage stage = baseMapper.selectById(stageId);
        if (stage == null || StageConstants.STAGE_DRAFT.equals(stage.getStatus())) {
            return;
        }
        throw new ServiceException("赛段[{}]已开始,裁判配置已锁定:如需调整请先重置赛段", stage.getName());
    }

    @Transactional(rollbackFor = Exception.class)
    public int setSeedOrder(SeedOrderBo bo) {
        TStage stage = requireStage(bo.getStageId());
        if (stageChain.isEntry(stage)) {
            throw new ServiceException("首赛段种子位由固定签到号决定，不能通过外部抽签重排");
        }
        if (Long.valueOf(1L).equals(stage.getIsInitialized())) {
            throw new ServiceException("赛段已初始化,种子已锁定;无法再按抽签结果调整顺序");
        }
        if (StageConstants.STAGE_SETTLED.equals(stage.getStatus())
            || StageConstants.STAGE_DISCARD.equals(stage.getStatus())) {
            throw new ServiceException("赛段已结束,无法调整种子顺序");
        }
        Set<Long> stageIds = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stage.getId()))
            .stream().map(TCompetitor::getId).collect(Collectors.toSet());
        List<Long> order = bo.getCompetitorIds();
        if (order.size() != stageIds.size()) {
            throw new ServiceException("参赛方数量不一致:赛段共{}人,提交顺序{}人", stageIds.size(), order.size());
        }
        for (Long cid : order) {
            if (cid == null || !stageIds.contains(cid)) {
                throw new ServiceException("参赛方[{}]不属于当前赛段", cid);
            }
        }
        List<Map<String, Object>> seedItems = new ArrayList<>(order.size());
        for (int i = 0; i < order.size(); i++) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", order.get(i));
            item.put("seedRank", (long) (i + 1));
            seedItems.add(item);
        }
        if (!seedItems.isEmpty()) {
            competitorMapper.batchUpdateSeedRank(seedItems);
        }
        tournamentEventNotifier.notify(stage.getTournamentId(), stage.getId(), null, "stage");
        return order.size();
    }

    @Transactional(rollbackFor = Exception.class)
    public StageCompleteVo completeStage(Long stageId) {
        TStage stage = requireStage(stageId);
        if (!StageConstants.STAGE_GAMING.equals(stage.getStatus())) {
            throw new ServiceException("仅 GAMING 状态的赛段可完成,当前: {}", stage.getStatus());
        }
        StageCompleteVo outcome = stageOf(stage.getStageMode()).settle(stage);
        if (!Boolean.TRUE.equals(outcome.getCompleted())) {
            return outcome;
        }
        TStage settled = new TStage();
        settled.setStatus(StageConstants.STAGE_SETTLED);
        int rows = baseMapper.update(settled, Wrappers.<TStage>lambdaUpdate()
            .eq(TStage::getId, stageId)
            .eq(TStage::getStatus, StageConstants.STAGE_GAMING));
        if (rows == 0) {
            throw new ServiceException("赛段[{}]状态已变化,无法完成,请刷新后重试", stageId);
        }
        rosterService.rebuildEntriesOfDownstream(stageId);
        rosterService.settlePendingSeatsOfDownstream(stageId);
        refereeSseNotifier.notifyStage(stageId, "stage");
        tournamentEventNotifier.notify(stage.getTournamentId(), stageId, null, "stage");
        return StageCompleteVo.settled();
    }

    @Transactional(rollbackFor = Exception.class)
    public void resetStageToDraft(Long stageId) {
        TStage stage = requireStage(stageId);
        if (StageConstants.STAGE_DISCARD.equals(stage.getStatus())) {
            throw new ServiceException("已取消的赛段不能撤销数据");
        }
        assertDownstreamRevertible(stage);

        boolean chainHead = baseMapper.selectCount(Wrappers.<TStage>lambdaQuery()
            .eq(TStage::getTournamentId, stage.getTournamentId())
            .eq(TStage::getNextStageId, stageId)) == 0;
        boolean noInternalSource = rosterService.groupsOfStage(stageId).stream()
            .noneMatch(g -> g.getSourceStageId() != null);
        boolean entryStage = chainHead || noInternalSource;

        List<TMatch> matches = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery().eq(TMatch::getStageId, stageId));
        if (!matches.isEmpty()) {
            stageOf(stage.getStageMode()).resetMatches(stage, entryStage, matches);
        }

        if (!entryStage) {
            List<TCompetitor> snapshotRows = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stageId)
                .eq(TCompetitor::getFromRoster, 1L)
                .and(w -> w.isNotNull(TCompetitor::getSourceStageId)
                    .or().eq(TCompetitor::getEntryTag, RosterConstants.ENTRY_GUEST)));
            if (!snapshotRows.isEmpty()) {
                List<Long> snapshotRowIds = snapshotRows.stream().map(TCompetitor::getId).toList();
                competitorMemberMapper.delete(Wrappers.<TCompetitorMember>lambdaQuery()
                    .in(TCompetitorMember::getCompetitorId, snapshotRowIds));
                competitorMapper.deleteByIds(snapshotRowIds);
            }
            rosterService.resetByTarget(stageId);
        }

        competitorMapper.update(null, Wrappers.<TCompetitor>lambdaUpdate()
            .eq(TCompetitor::getStageId, stageId)
            .set(TCompetitor::getOutcomeStatus, OutcomeStatusEnum.PENDING.getCode())
            .set(TCompetitor::getFinalRank, null));
        TStage upd = new TStage();
        upd.setId(stageId);
        upd.setIsInitialized(0L);
        upd.setStatus(StageConstants.STAGE_DRAFT);
        baseMapper.updateById(upd);

        rosterService.clearPreAdvanceFromSource(stageId);
        tournamentEventNotifier.notify(stage.getTournamentId(), stageId, null, "stage");
    }

    // ==================== 内部支撑方法 ====================

    private void autoInit(Long stageId) {
        InitializeStageBo initBo = new InitializeStageBo();
        initBo.setStageId(stageId);
        initialize(initBo);
    }

    @SuppressWarnings("unchecked")
    private void mutateRuleConfig(TStage patch, String modeCode, Predicate<Map<String, Object>> mutator) {
        if (StringUtils.isBlank(modeCode) || StringUtils.isBlank(patch.getRuleConfig())) {
            return;
        }
        try {
            ObjectMapper mapper = SnowflakeJson.mapper();
            Map<String, Object> rc = mapper.readValue(patch.getRuleConfig(), Map.class);
            if (rc == null) return;
            boolean changed = mutator != null && mutator.test(rc);
            if (rc.get("mode") == null) {
                rc.put("mode", modeCode);
                changed = true;
            }
            if (changed) {
                patch.setRuleConfig(mapper.writeValueAsString(rc));
            }
        } catch (Exception e) {
            log.warn("赛段[{}] ruleConfig 归一化失败,保留原配置: {}", patch.getId(), e.getMessage());
        }
    }

    private static boolean putIfMissing(Map<String, Object> map, String key, Long value) {
        if (value != null && value > 0 && map.get(key) == null) {
            map.put(key, value);
            return true;
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> nestedMap(Map<String, Object> rc, String key) {
        Object v = rc.get(key);
        if (v instanceof Map) {
            return (Map<String, Object>) v;
        }
        Map<String, Object> m = new HashMap<>();
        rc.put(key, m);
        return m;
    }

    private void assertDeletableStage(TStage stage) {
        if (StageConstants.STAGE_GAMING.equals(stage.getStatus())) {
            throw new ServiceException("赛段[{}]进行中,不可删除(已承载现场场次与判分数据)", stage.getName());
        }
        if (StageConstants.STAGE_SETTLED.equals(stage.getStatus())) {
            throw new ServiceException("赛段[{}]已结束,不可删除(已承载赛果数据)", stage.getName());
        }
        if (!StageConstants.STAGE_DRAFT.equals(stage.getStatus())) {
            throw new ServiceException("只有未开始的草稿赛段可以删除,赛段[{}]当前状态为[{}]",
                stage.getName(), stage.getStatus());
        }
        long competitors = competitorMapper.selectCount(
            Wrappers.<TCompetitor>lambdaQuery().eq(TCompetitor::getStageId, stage.getId()));
        if (competitors > 0) {
            throw new ServiceException("赛段[{}]已有 {} 个参赛方,不能删除", stage.getName(), competitors);
        }
        long rosterPeople = rosterEntryMapper.selectCount(Wrappers.<TStageRosterEntry>lambdaQuery()
            .eq(TStageRosterEntry::getTargetStageId, stage.getId())
            .eq(TStageRosterEntry::getSlotKind, StageConstants.SLOT_PLAYER));
        if (rosterPeople > 0) {
            throw new ServiceException("赛段[{}]的中间态名单已有 {} 人,不能删除", stage.getName(), rosterPeople);
        }
    }

    private Long successorOf(TStage deleted) {
        List<TStage> chain = stageChain.orderedChain(deleted.getTournamentId());
        for (int i = 0; i < chain.size(); i++) {
            if (Objects.equals(chain.get(i).getId(), deleted.getId())) {
                return i + 1 < chain.size() ? chain.get(i + 1).getId() : null;
            }
        }
        return null;
    }

    private void assertNoExternalMatchReferences(TStage deleted, List<Long> deletedMatchIds) {
        Set<Long> deletedMatches = new HashSet<>(deletedMatchIds);
        for (TMatch match : matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getTournamentId, deleted.getTournamentId())
            .ne(TMatch::getStageId, deleted.getId()))) {
            if (match.getParentMatchId() != null && deletedMatches.contains(match.getParentMatchId())) {
                throw new ServiceException("场次[{}]仍以被删赛段场次[{}]为父场次,不能删除",
                    match.getName(), match.getParentMatchId());
            }
            for (PromotionTarget target : RuleConfigParser.parsePromotionRule(match.getPromotionRule()).values()) {
                if (target != null && target.getTargetMatchId() != null
                    && deletedMatches.contains(target.getTargetMatchId())) {
                    throw new ServiceException("场次[{}]的晋级去向仍引用被删赛段场次[{}],不能删除",
                        match.getName(), target.getTargetMatchId());
                }
            }
        }
    }

    private void deleteStageCompetitors(Long stageId) {
        List<Long> competitorIds = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stageId).select(TCompetitor::getId))
            .stream().map(TCompetitor::getId).filter(Objects::nonNull).toList();
        if (!competitorIds.isEmpty()) {
            competitorMemberMapper.delete(Wrappers.<TCompetitorMember>lambdaQuery()
                .in(TCompetitorMember::getCompetitorId, competitorIds));
            competitorMapper.deleteByIds(competitorIds);
        }
    }

    private void clearWidgetStageBindings(TStage stage, List<Long> matchIds) {
        if (stage.getTournamentId() == null) return;
        Set<String> removedRefs = new HashSet<>();
        removedRefs.add(String.valueOf(stage.getId()));
        matchIds.forEach(id -> removedRefs.add(String.valueOf(id)));
        ObjectMapper mapper = SnowflakeJson.mapper();
        for (TVisWidget widget : visWidgetMapper.selectList(Wrappers.<TVisWidget>lambdaQuery()
            .eq(TVisWidget::getTournamentId, stage.getTournamentId()))) {
            if (StringUtils.isBlank(widget.getDataConfig())) continue;
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> config = mapper.readValue(widget.getDataConfig(), Map.class);
                if (config == null) continue;
                boolean changed = false;
                for (String key : List.of("stageId", "targetStageId", "matchId")) {
                    Object value = config.get(key);
                    if (value != null && removedRefs.contains(String.valueOf(value))) {
                        config.put(key, null);
                        changed = true;
                    }
                }
                if (changed) {
                    TVisWidget update = new TVisWidget();
                    update.setId(widget.getId());
                    update.setDataConfig(mapper.writeValueAsString(config));
                    visWidgetMapper.updateById(update);
                }
            } catch (Exception e) {
                log.warn("赛段删除联动:组件[{}] dataConfig 解析失败,跳过: {}", widget.getId(), e.getMessage());
            }
        }
    }

    private void assertDownstreamRevertible(TStage stage) {
        List<Long> targets = rosterService.listBySource(stage.getId()).stream()
            .map(TStageRosterVo::getTargetStageId)
            .filter(Objects::nonNull)
            .filter(id -> !Objects.equals(id, stage.getId()))
            .distinct().toList();
        if (targets.isEmpty()) return;

        List<TStage> targetStages = baseMapper.selectByIds(targets);
        List<Long> needMatchCheck = targetStages.stream()
            .filter(t -> StageConstants.STAGE_DRAFT.equals(t.getStatus())
                && !Long.valueOf(1L).equals(t.getRosterApplied())
                && !Long.valueOf(1L).equals(t.getRosterSkipped()))
            .map(TStage::getId).filter(Objects::nonNull).toList();
        Set<Long> stagesWithMatches = needMatchCheck.isEmpty() ? Set.of()
            : matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
                    .in(TMatch::getStageId, needMatchCheck).select(TMatch::getStageId))
                .stream().map(TMatch::getStageId).filter(Objects::nonNull).collect(Collectors.toSet());
        List<String> blocked = new ArrayList<>();
        for (TStage target : targetStages) {
            boolean consumed = !StageConstants.STAGE_DRAFT.equals(target.getStatus())
                || Long.valueOf(1L).equals(target.getRosterApplied())
                || Long.valueOf(1L).equals(target.getRosterSkipped())
                || stagesWithMatches.contains(target.getId());
            if (consumed) blocked.add(target.getName());
        }
        if (!blocked.isEmpty()) {
            throw new ServiceException("下游赛段[{}]已确认名单或已开赛,请先撤销它再撤销本赛段", String.join("、", blocked));
        }
    }

    private void fillChainPrev(TStageVo vo) {
        if (vo == null || vo.getId() == null) return;
        TStage self = baseMapper.selectById(vo.getId());
        if (self == null) return;
        TStage prev = stageChain.prevOf(self);
        vo.setPrevStageId(prev == null ? null : prev.getId());
    }

    private void enrichIncoming(List<TStageVo> stages) {
        if (stages == null || stages.isEmpty()) return;
        Set<Long> tournamentIds = stages.stream()
            .map(TStageVo::getTournamentId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, Long> prevByStageId = new HashMap<>();
        for (Long tid : tournamentIds) {
            prevByStageId.putAll(stageChain.prevIdsFromChain(tid));
        }
        Map<Long, List<TStageRosterVo>> rostersByStage = rosterService.listByTargets(
            stages.stream().map(TStageVo::getId).filter(Objects::nonNull).toList());
        for (TStageVo stage : stages) {
            if (stage.getId() != null) {
                if (stage.getTournamentId() != null && tournamentIds.contains(stage.getTournamentId())) {
                    stage.setPrevStageId(prevByStageId.get(stage.getId()));
                }
                List<TStageRosterVo> rosters = rostersByStage.getOrDefault(stage.getId(), List.of());
                stage.setIncoming(rosters.isEmpty() ? null : rosters);
            }
        }
    }

    private LambdaQueryWrapper<TStage> buildQueryWrapper(TStageBo bo) {
        LambdaQueryWrapper<TStage> lqw = Wrappers.lambdaQuery();
        lqw.orderByAsc(TStage::getId);
        lqw.eq(bo.getTournamentId() != null, TStage::getTournamentId, bo.getTournamentId());
        lqw.eq(bo.getParentStageId() != null, TStage::getParentStageId, bo.getParentStageId());
        lqw.like(StringUtils.isNotBlank(bo.getName()), TStage::getName, bo.getName());
        lqw.eq(StringUtils.isNotBlank(bo.getStageMode()), TStage::getStageMode, bo.getStageMode());
        lqw.eq(bo.getVisualColIndex() != null, TStage::getVisualColIndex, bo.getVisualColIndex());
        lqw.eq(StringUtils.isNotBlank(bo.getRuleConfig()), TStage::getRuleConfig, bo.getRuleConfig());
        lqw.eq(StringUtils.isNotBlank(bo.getStatus()), TStage::getStatus, bo.getStatus());
        return lqw;
    }

    private static boolean changed(Object before, Object requested) {
        return requested != null && !Objects.equals(before, requested);
    }

    private boolean liveConfigChanged(TStage oldStage, TStage updated) {
        if (oldStage == null || updated == null) return false;
        RuleConfigHolder oldRc = RuleConfigParser.parse(oldStage.getRuleConfig());
        RuleConfigHolder newRc = RuleConfigParser.parse(updated.getRuleConfig());
        if (oldRc == null || newRc == null) {
            return oldRc != newRc && !Objects.equals(oldStage.getRuleConfig(), updated.getRuleConfig());
        }
        return !Objects.equals(oldRc.resolvePublishMode(), newRc.resolvePublishMode())
            || !Objects.equals(oldRc.getPublishScope(), newRc.getPublishScope())
            || !Objects.equals(oldRc.getShowScore(), newRc.getShowScore())
            || !Objects.equals(oldRc.getScoreDisplay(), newRc.getScoreDisplay())
            || !Objects.equals(oldRc.getMaxScore(), newRc.getMaxScore())
            || !Objects.equals(oldRc.getScoring(), newRc.getScoring());
    }

    private boolean onlyResultPublishConfigChanged(String beforeJson, String afterJson) {
        if (Objects.equals(beforeJson, afterJson)) return true;
        if (StringUtils.isBlank(beforeJson) || StringUtils.isBlank(afterJson)) return false;
        try {
            ObjectMapper mapper = SnowflakeJson.mapper();
            JsonNode before = mapper.readTree(beforeJson);
            JsonNode after = mapper.readTree(afterJson);
            stripResultPublishSettings(before);
            stripResultPublishSettings(after);
            return Objects.equals(before, after);
        } catch (Exception e) {
            return false;
        }
    }

    private static void stripResultPublishSettings(JsonNode root) {
        if (!(root instanceof ObjectNode config)) return;
        config.remove("publishMode");
        config.remove("publishScope");
        config.remove("showScore");
        config.remove("scoreDisplay");
        JsonNode knockout = config.get("knockout");
        if (knockout instanceof ObjectNode knockoutConfig) {
            knockoutConfig.remove("publishMode");
        }
    }
}
