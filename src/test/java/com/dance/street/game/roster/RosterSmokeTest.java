package com.dance.street.game.roster;

import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TMatchReferee;
import com.dance.street.game.domain.TPlayer;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.TStageRosterEntry;
import com.dance.street.game.domain.vo.TStageRosterOverrideVo;
import com.dance.street.game.domain.TTournament;
import com.dance.street.game.domain.bo.ScoreEntryBo;
import com.dance.street.game.domain.bo.SubmitResultBo;
import com.dance.street.game.domain.bo.TStageBo;
import com.dance.street.game.domain.bo.TStageRosterBo;
import com.dance.street.game.domain.bo.TStageRosterGroupBo;
import com.dance.street.game.domain.bo.TStageRosterOrderBo;
import com.dance.street.game.domain.bo.TStageRosterOverrideBo;
import com.dance.street.game.domain.vo.RosterPreviewItemVo;
import com.dance.street.game.domain.vo.TStageRosterVo;
import com.dance.street.game.domain.vo.TStageVo;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.common.RosterConstants;
import com.dance.street.game.common.enums.OutcomeStatusEnum;
import com.dance.street.game.mapper.TCompetitorMapper;
import com.dance.street.game.mapper.TMatchMapper;
import com.dance.street.game.mapper.TMatchParticipantMapper;
import com.dance.street.game.mapper.TMatchRefereeMapper;
import com.dance.street.game.mapper.TPlayerMapper;
import com.dance.street.game.mapper.TStageMapper;
import com.dance.street.game.mapper.TTournamentMapper;
import com.dance.street.game.stage.StageService;
import com.dance.street.game.stage.audition.AuditionStage;
import com.dance.street.game.stage.StageCheckInService;
import com.dance.street.game.match.MatchExecutionService;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 名单流转冒烟测试:SQLite 全量上下文 + 真实建表。
 * 覆盖:新建赛段自动合成默认名单 → 源赛段结算后名单就绪 →
 * applyRoster 复制行/种子/溯源/applied → 幂等。
 */
@SpringBootTest(properties = {
    "app.redis.enabled=false",
    "app.schema-init.enabled=true"
})
class RosterSmokeTest {

    private static final String DB_PATH = "target/roster-smoke.db";

    @DynamicPropertySource
    static void sqliteProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () ->
            "jdbc:sqlite:" + DB_PATH
                + "?date_class=text&date_string_format=yyyy-MM-dd HH:mm:ss.SSS");
    }

    @BeforeAll
    static void cleanDb() throws Exception {
        for (String suffix : new String[]{"", "-wal", "-shm"}) {
            Files.deleteIfExists(Path.of(DB_PATH + suffix));
        }
    }

    @Autowired
    private TTournamentMapper tournamentMapper;
    @Autowired
    private TStageMapper stageMapper;
    @Autowired
    private TCompetitorMapper competitorMapper;
    @Autowired
    private javax.sql.DataSource dataSource;
    @Autowired
    private StageService stageService;
    @Autowired
    private StageService stageFlowQueryService;
    @Autowired
    private AuditionStage auditionCircleService;
    @Autowired
    private StageCheckInService perCompetitorCheckInService;
    @Autowired
    private StageRosterService rosterGroupService;
    @Autowired
    private StageRosterService rosterGroupStore;
    @Autowired
    private StageRosterService rosterEntryStore;
    @Autowired
    private StageRosterService rosterOverrideService;
    @Autowired
    private StageRosterService rosterConfirmationService;
    @Autowired
    private StageRosterService rosterViewService;
    @Autowired
    private MatchExecutionService matchResultService;
    @Autowired
    private TMatchMapper matchMapper;
    @Autowired
    private TMatchParticipantMapper participantMapper;
    @Autowired
    private TMatchRefereeMapper matchRefereeMapper;
    @Autowired
    private TPlayerMapper playerMapper;

    @Test
    void defaultRosterSynthesisAndApplyRoster() {
        TTournament tournament = new TTournament();
        tournament.setName("名单冒烟赛事");
        tournamentMapper.insert(tournament);

        TStageVo stage1 = stageService.insertByBo(baseStage(tournament.getId(), "海选", "AUDITION", 0L, 2L, null));
        TStageVo stage2 = stageService.insertByBo(
            baseStage(tournament.getId(), "32强", "KNOCKOUT", 2L, 1L, stage1.getId()));
        // 直接用 mapper 补 ruleConfig,避免 updateByBo 因缺 prev/next 指针清理链表
        TStage stage2Rule = new TStage();
        stage2Rule.setId(stage2.getId());
        stage2Rule.setRuleConfig(
            "{\"mode\":\"KNOCKOUT\",\"knockout\":{\"template\":\"FINAL\",\"teamsCount\":2,\"advanceCount\":1,\"format\":\"BO1\",\"pairingMode\":\"SEQUENTIAL\"}}");
        stageMapper.updateById(stage2Rule);

        // 1) 建赛段自动合成默认名单(source=stage1, ADVANCE, AUTO)
        List<TStageRosterVo> rosters = rosterGroupService.listByTarget(stage2.getId());
        assertEquals(1, rosters.size(), "目标赛段应有 1 条默认名单");
        TStageRosterVo roster = rosters.get(0);
        assertEquals(stage1.getId(), roster.getSourceStageId());
        assertEquals(OutcomeStatusEnum.ADVANCE.getCode(), roster.getResultFilter());
        assertEquals(RosterConstants.FILL_AUTO, roster.getFillMode());
        assertEquals(RosterConstants.ROSTER_WAIT_SOURCE, roster.getState(), "源赛段未结算时应为 WAIT_SOURCE");

        // 1b) stage list 返回 incoming 摘要
        TStageBo query = new TStageBo();
        query.setTournamentId(tournament.getId());
        TStageVo stage2WithIncoming = stageService.queryList(query).stream()
            .filter(s -> s.getId().equals(stage2.getId()))
            .findFirst()
            .orElseThrow();
        assertNotNull(stage2WithIncoming.getIncoming());
        assertEquals(1, stage2WithIncoming.getIncoming().size());
        assertEquals(stage1.getId(), stage2WithIncoming.getIncoming().get(0).getSourceStageId());

        // 2) 源赛段产生两名晋级者并结算
        insertCompetitor(tournament.getId(), stage1.getId(), "选手A", "1", 1L);
        insertCompetitor(tournament.getId(), stage1.getId(), "选手B", "2", 2L);
        placeAuditionAdvancersInZone1(tournament.getId(), stage1.getId());
        TStage settled = new TStage();
        settled.setId(stage1.getId());
        settled.setStatus(StageConstants.STAGE_SETTLED);
        stageMapper.updateById(settled);

        // 3) apply 整单装配
        int created = rosterConfirmationService.applyRoster(stage2.getId());
        assertEquals(2, created, "应复制 2 名晋级者到目标赛段");

        List<TCompetitor> rows = competitorMapper.selectList(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stage2.getId())
                .orderByAsc(TCompetitor::getSeedRank));
        assertEquals(2, rows.size());
        assertEquals(RosterConstants.ROSTER_CONFIRMED, rosterGroupService.listByTarget(stage2.getId()).get(0).getState());
        for (TCompetitor row : rows) {
            assertEquals(stage1.getId(), row.getSourceStageId());
            assertEquals(1L, row.getFromRoster().longValue());
            assertEquals(RosterConstants.ENTRY_ADVANCE, row.getEntryTag());
            assertEquals(OutcomeStatusEnum.PENDING.getCode(), row.getOutcomeStatus());
            assertNotNull(row.getSourceCompetitorId());
            assertTrue(row.getSeedRank() == 1L || row.getSeedRank() == 2L);
        }

        // 4) 幂等:再次 apply 不新增
        assertEquals(0, rosterConfirmationService.applyRoster(stage2.getId()));
        assertEquals(2, competitorMapper.selectCount(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stage2.getId())));

        // 5) 默认来源组不应重复合成
        rosterGroupService.ensureRosterForStage(stageMapper.selectById(stage2.getId()));
        assertEquals(1, rosterGroupService.listByTarget(stage2.getId()).get(0).getGroups().size());

        // 6) reset 语义:删除名单快照行,applied 回退
        stageService.resetStageToDraft(stage2.getId());
        assertEquals(0, competitorMapper.selectCount(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stage2.getId())));
        assertEquals(RosterConstants.ROSTER_READY, rosterGroupService.listByTarget(stage2.getId()).get(0).getState());

        // 7a) 名单守卫:未确认时开赛被拦
        ServiceException blocked = assertThrows(ServiceException.class,
            () -> stageService.startStage(stage2.getId()));
        assertTrue(blocked.getMessage().contains("名单尚未确认"));

        // 7b) 写穿路径:导播台「跳过中间态确认」= 只装配本赛段自己的中间层并置 applied
        assertEquals(2, rosterConfirmationService.applyRoster(stage2.getId()));
        List<TCompetitor> advRows = competitorMapper.selectList(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stage2.getId()));
        assertEquals(2, advRows.size());
        TStageRosterVo rosterAfter = rosterGroupService.listByTarget(stage2.getId()).get(0);
        assertEquals(RosterConstants.ROSTER_CONFIRMED, rosterAfter.getState());
        for (TCompetitor row : advRows) {
            assertEquals(stage1.getId(), row.getSourceStageId());
            assertEquals(1L, row.getFromRoster().longValue());
            assertEquals(RosterConstants.ENTRY_ADVANCE, row.getEntryTag());
        }
        // 写穿后的行同样满足 apply 幂等
        assertEquals(0, rosterConfirmationService.applyRoster(stage2.getId()));

        // 8) 名单守卫放行:名单已确认后 startStage 可正常开赛并生成对阵
        stageService.startStage(stage2.getId());
        assertEquals(StageConstants.STAGE_GAMING, stageMapper.selectById(stage2.getId()).getStatus());
    }

    @Test
    void createRosterDagGuardAndMultiSourceApply() {
        TTournament tournament = new TTournament();
        tournament.setName("多来源装配赛事");
        tournamentMapper.insert(tournament);

        TStageVo stageA = stageService.insertByBo(baseStage(tournament.getId(), "海选", "AUDITION", 0L, 3L, null));
        TStageVo stageB = stageService.insertByBo(
            baseStage(tournament.getId(), "16强", "KNOCKOUT", 3L, 1L, stageA.getId()));
        TStage stageBRule = new TStage();
        stageBRule.setId(stageB.getId());
        stageBRule.setRuleConfig(
            "{\"mode\":\"KNOCKOUT\",\"knockout\":{\"template\":\"ROUND_8\",\"teamsCount\":4,\"advanceCount\":2,\"format\":\"BO1\"}}");
        stageMapper.updateById(stageBRule);

        // 连边方向:只能往后连,Z 作为 A 的来源属于反向,a 必须拦下
        TStageRosterBo invalid = new TStageRosterBo();
        invalid.setSourceStageId(stageB.getId());
        invalid.setResultFilter(OutcomeStatusEnum.ELIMINATED.getCode());
        ServiceException dagBlocked = assertThrows(ServiceException.class,
            () -> rosterGroupService.addGroups(stageA.getId(), invalid));
        assertTrue(dagBlocked.getMessage().contains("必须排在"),
            "应拦反向来源,实际: " + dagBlocked.getMessage());

        // 复活名单:target=B, source=A, ELIMINATED
        TStageRosterBo revive = new TStageRosterBo();
        revive.setSourceStageId(stageA.getId());
        revive.setResultFilter(OutcomeStatusEnum.ELIMINATED.getCode());
        revive.setFillMode(RosterConstants.FILL_AUTO);
        revive.setQuota(0);
        rosterGroupService.addGroups(stageB.getId(), revive);
        // 收敛模型:同一目标只有一条名单行,新增来源 = 往 groups 追加组
        assertEquals(1, rosterGroupService.listByTarget(stageB.getId()).size());

        // 源赛段:2 名晋级 + 1 名落选
        insertCompetitor(tournament.getId(), stageA.getId(), "晋级A", "1", 1L);
        insertCompetitor(tournament.getId(), stageA.getId(), "晋级B", "2", 2L);
        TCompetitor loser = new TCompetitor();
        loser.setTournamentId(tournament.getId());
        loser.setStageId(stageA.getId());
        loser.setType(0L);
        loser.setName("落选C");
        loser.setNumber("3");
        loser.setSeedRank(3L);
        loser.setFinalRank(3L);
        loser.setOutcomeStatus(OutcomeStatusEnum.ELIMINATED.getCode());
        competitorMapper.insert(loser);
        placeAuditionAdvancersInZone1(tournament.getId(), stageA.getId());

        // 源结算 → 两来源组就绪 → 整单装配:2 主晋级 + 1 复活
        TStage settled = new TStage();
        settled.setId(stageA.getId());
        settled.setStatus(StageConstants.STAGE_SETTLED);
        stageMapper.updateById(settled);

        placeAllHolding(stageB.getId());
        int created = rosterConfirmationService.applyRoster(stageB.getId());
        assertEquals(3, created);
        List<TCompetitor> rows = competitorMapper.selectList(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stageB.getId()));
        assertEquals(3, rows.size());
        long advanceTags = rows.stream().filter(r -> RosterConstants.ENTRY_ADVANCE.equals(r.getEntryTag())).count();
        long reviveTags = rows.stream().filter(r -> RosterConstants.ENTRY_REVIVE.equals(r.getEntryTag())).count();
        assertEquals(2, advanceTags);
        assertEquals(1, reviveTags);
        assertTrue(rosterGroupService.listByTarget(stageB.getId()).stream()
            .allMatch(p -> RosterConstants.ROSTER_CONFIRMED.equals(p.getState())));
    }

    @Test
    void endToEndRosterFlowAcrossStages() {
        TTournament tournament = new TTournament();
        tournament.setName("端到端名单流转赛事");
        tournamentMapper.insert(tournament);

        final String KNOCKOUT_FINAL =
            "{\"mode\":\"KNOCKOUT\",\"knockout\":{\"template\":\"FINAL\",\"teamsCount\":2,"
                + "\"advanceCount\":1,\"format\":\"BO1\",\"publishMode\":\"AUTO\",\"pairingMode\":\"SEQUENTIAL\"},"
                + "\"scoring\":{\"matchMode\":\"STANDARD\"}}";
        final String AUDITION_REVIVE =
            "{\"mode\":\"AUDITION\",\"advanceCount\":1,\"format\":\"BO1\",\"maxScore\":10,\"circles\":1}";

        TStageVo pre = createStage(tournament.getId(), "预选", "KNOCKOUT", 2L, 1L, null, KNOCKOUT_FINAL);
        TStageVo revive = createStage(tournament.getId(), "复活海选", "AUDITION", 0L, 1L, pre.getId(), AUDITION_REVIVE);
        TStageVo finals = createStage(tournament.getId(), "决赛", "KNOCKOUT", 2L, 1L, revive.getId(), KNOCKOUT_FINAL);

        // 复活赛不接收主晋级:先在唯一名单行追加 ELIMINATED 来源组,再删默认 ADVANCE 组
        TStageRosterVo reviveRoster = rosterGroupService.listByTarget(revive.getId()).get(0);
        TStageRosterBo reviveGroups = new TStageRosterBo();
        reviveGroups.setSourceStageId(pre.getId());
        reviveGroups.setResultFilter(OutcomeStatusEnum.ELIMINATED.getCode());
        reviveGroups.setFillMode(RosterConstants.FILL_AUTO);
        reviveGroups.setQuota(0);
        rosterGroupService.addGroups(revive.getId(), reviveGroups);
        // 去掉建段自动补的默认衔接边(按行 ID 定位)
        rosterGroupService.removeGroup(reviveRoster.getId(), defaultGroupIdOf(reviveRoster.getId()));

        // 决赛先接收"预选晋级直入"来源(跨级来源),之后还会接收复活赛胜者 —— 开赛前配好
        TStageRosterBo directRoster = new TStageRosterBo();
        directRoster.setSourceStageId(pre.getId());
        directRoster.setResultFilter(OutcomeStatusEnum.ADVANCE.getCode());
        directRoster.setFillMode(RosterConstants.FILL_AUTO);
        directRoster.setQuota(0);
        rosterGroupService.addGroups(finals.getId(), directRoster);

        // 预选:两名待赛选手 → 开赛 → 判一场 → 完成(产出 1 晋级 + 1 落选)
        insertPendingCompetitor(tournament.getId(), pre.getId(), "正赛A", "1");
        insertPendingCompetitor(tournament.getId(), pre.getId(), "正赛B", "2");
        stageService.startStage(pre.getId());
        finishKnockoutStage(pre.getId());
        stageService.completeStage(pre.getId());
        assertEquals(StageConstants.STAGE_SETTLED, stageMapper.selectById(pre.getId()).getStatus());
        assertEquals(1, countOutcome(pre.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
        assertEquals(1, countOutcome(pre.getId(), OutcomeStatusEnum.ELIMINATED.getCode()));

        // 复活海选:落选者经复活名单进入 → 打分 → 完成
        assertEquals(1, rosterConfirmationService.applyRoster(revive.getId()), "复活名单应带入 1 名落选者");
        List<TCompetitor> reviveRows = competitorMapper.selectList(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, revive.getId()));
        assertEquals(1, reviveRows.size());
        assertEquals(RosterConstants.ENTRY_REVIVE, reviveRows.get(0).getEntryTag());
        // 海选落圈由客户端指定:单圈也是显式配置的一个圈,先把选手落进去再开赛
        auditionCircleService.ensureCircles(revive.getId());
        List<TMatch> reviveCircle = matchMapper.selectList(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TMatch>lambdaQuery()
                .eq(TMatch::getStageId, revive.getId()));
        assertEquals(1, reviveCircle.size(), "单圈海选应按配置预建 1 个圈");
        perCompetitorCheckInService.appendStageCompetitor(revive.getId(), reviveRows.get(0).getId(),
            reviveCircle.get(0).getId());
        bindRefereeToCircles(revive);
        stageService.startStage(revive.getId());
        scoreAllAuditionParticipants(revive.getId());
        assertEquals(StageConstants.STAGE_SETTLED, stageService.completeStage(revive.getId()).getStatus());
        assertEquals(1, countOutcome(revive.getId(), OutcomeStatusEnum.ADVANCE.getCode()));

        // 决赛:默认名单(复活赛胜者) + 跨级直入来源(预选胜者)整单汇入
        // 决赛是多入口汇合:人先进待落位区,按新规则要先由导播拖到座位上才能确认
        placeAllHolding(finals.getId());
        assertEquals(2, rosterConfirmationService.applyRoster(finals.getId()), "决赛应汇入 2 名选手");
        List<TCompetitor> finalRows = competitorMapper.selectList(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, finals.getId()));
        assertEquals(2, finalRows.size());
        assertTrue(finalRows.stream().anyMatch(r -> pre.getId().equals(r.getSourceStageId())));
        assertTrue(finalRows.stream().anyMatch(r -> revive.getId().equals(r.getSourceStageId())));
        assertTrue(rosterGroupService.listByTarget(finals.getId()).stream()
            .allMatch(p -> RosterConstants.ROSTER_CONFIRMED.equals(p.getState())));

        // 决赛开赛 → 判一场 → 完成,全流程闭环
        stageService.startStage(finals.getId());
        finishKnockoutStage(finals.getId());
        stageService.completeStage(finals.getId());
        assertEquals(StageConstants.STAGE_SETTLED, stageMapper.selectById(finals.getId()).getStatus());
        assertEquals(1, countOutcome(finals.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
    }

    /** 默认路径(跳过中间态委托 roster apply)与种子覆盖/容量硬校验/覆盖 REMOVE 语义 */
    @Test
    void defaultApplyHonorsSeedOverridesAndCapacitySqueeze() {
        TTournament tournament = new TTournament();
        tournament.setName("默认路径名单赛事");
        tournamentMapper.insert(tournament);

        TStageVo stage1 = stageService.insertByBo(baseStage(tournament.getId(), "海选", "AUDITION", 0L, 3L, null));
        TStageVo stage2 = stageService.insertByBo(
            baseStage(tournament.getId(), "16强", "KNOCKOUT", 2L, 1L, stage1.getId()));
        TStage stage2Rule = new TStage();
        stage2Rule.setId(stage2.getId());
        stage2Rule.setRuleConfig(
            "{\"mode\":\"KNOCKOUT\",\"knockout\":{\"template\":\"ROUND_8\",\"teamsCount\":2,\"advanceCount\":1,\"format\":\"BO1\"}}");
        stageMapper.updateById(stage2Rule);

        // 源赛段 3 名晋级者(名额 16 强只收 2)
        TCompetitor a = insertCompetitorWithReturn(tournament.getId(), stage1.getId(), "晋级A", "1", 1L);
        TCompetitor b = insertCompetitorWithReturn(tournament.getId(), stage1.getId(), "晋级B", "2", 2L);
        TCompetitor c = insertCompetitorWithReturn(tournament.getId(), stage1.getId(), "晋级C", "3", 3L);
        placeAuditionAdvancersInZone1(tournament.getId(), stage1.getId());
        TStage settled = new TStage();
        settled.setId(stage1.getId());
        settled.setStatus(StageConstants.STAGE_SETTLED);
        stageMapper.updateById(settled);

        // 容量为硬约束:3 名候选超出计划 2 人时直接报错,不再静默改源淘汰
        assertThrows(ServiceException.class,
            () -> rosterConfirmationService.applyRoster(stage2.getId()));
        assertEquals(OutcomeStatusEnum.ADVANCE.getCode(),
            competitorMapper.selectById(c.getId()).getOutcomeStatus());

        // 显式 REMOVE 覆盖 C 后装配成功:预排 B 进 1 号位、A 进 2 号位
        TStageRosterOverrideBo removeC = new TStageRosterOverrideBo();
        removeC.setOp(RosterConstants.OVERRIDE_REMOVE);
        removeC.setSourceCompetitorId(c.getId());
        Long stageId = rosterGroupService.listByTarget(stage2.getId()).get(0).getId();
        rosterOverrideService.addOverride(stageId, removeC);
        TStageRosterOverrideBo seedB = new TStageRosterOverrideBo();
        seedB.setOp(RosterConstants.OVERRIDE_SEED);
        seedB.setSourceCompetitorId(b.getId());
        seedB.setSeedRank(1L);
        rosterOverrideService.addOverride(stageId, seedB);
        TStageRosterOverrideBo seedA = new TStageRosterOverrideBo();
        seedA.setOp(RosterConstants.OVERRIDE_SEED);
        seedA.setSourceCompetitorId(a.getId());
        seedA.setSeedRank(2L);
        rosterOverrideService.addOverride(stageId, seedA);
        int created = rosterConfirmationService.applyRoster(stage2.getId());
        assertEquals(2, created);
        Map<Long, Long> seedOf = new java.util.HashMap<>();
        competitorMapper.selectList(
                com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                    .eq(TCompetitor::getStageId, stage2.getId()))
            .forEach(r -> seedOf.put(r.getSourceCompetitorId(), r.getSeedRank()));
        assertEquals(1L, seedOf.get(b.getId()));
        assertEquals(2L, seedOf.get(a.getId()));
        // REMOVE 只影响名单,源赛段 C 保持晋级结果(不再有写源副作用)
        assertEquals(OutcomeStatusEnum.ADVANCE.getCode(),
            competitorMapper.selectById(c.getId()).getOutcomeStatus());
        assertEquals(OutcomeStatusEnum.ADVANCE.getCode(),
            competitorMapper.selectById(a.getId()).getOutcomeStatus());
        assertEquals(RosterConstants.ROSTER_CONFIRMED,
            rosterGroupService.listByTarget(stage2.getId()).get(0).getState());

        // 已确认后再调返回 0(幂等)
        assertEquals(0, rosterConfirmationService.applyRoster(stage2.getId()));

    }

    /** 下一场/对战树预排改从名单来源组取数:复活候选(ELIMINATED 组)也应进入预排 */
    @Test
    void prebracketUsesRosterSourceGroups() {
        TTournament tournament = new TTournament();
        tournament.setName("预排名单赛事");
        tournamentMapper.insert(tournament);

        TStageVo stageA = stageService.insertByBo(baseStage(tournament.getId(), "海选", "AUDITION", 0L, 3L, null));
        TStageVo stageB = stageService.insertByBo(
            baseStage(tournament.getId(), "16强", "KNOCKOUT", 3L, 1L, stageA.getId()));
        TStage stageBRule = new TStage();
        stageBRule.setId(stageB.getId());
        stageBRule.setRuleConfig(
            "{\"mode\":\"KNOCKOUT\",\"knockout\":{\"template\":\"ROUND_8\",\"teamsCount\":4,\"advanceCount\":1,\"format\":\"BO1\"}}");
        stageMapper.updateById(stageBRule);

        insertCompetitor(tournament.getId(), stageA.getId(), "晋级A", "1", 1L);
        insertCompetitor(tournament.getId(), stageA.getId(), "晋级B", "2", 2L);
        TCompetitor loser = new TCompetitor();
        loser.setTournamentId(tournament.getId());
        loser.setStageId(stageA.getId());
        loser.setType(0L);
        loser.setName("复活候选C");
        loser.setNumber("3");
        loser.setSeedRank(3L);
        loser.setFinalRank(3L);
        loser.setOutcomeStatus(OutcomeStatusEnum.ELIMINATED.getCode());
        competitorMapper.insert(loser);
        placeAuditionAdvancersInZone1(tournament.getId(), stageA.getId());

        // 16 强名单 = 默认晋级组 + 复活来源组(海选落选)
        TStageRosterBo revive = new TStageRosterBo();
        revive.setSourceStageId(stageA.getId());
        revive.setResultFilter(OutcomeStatusEnum.ELIMINATED.getCode());
        revive.setFillMode(RosterConstants.FILL_AUTO);
        revive.setQuota(0);
        rosterGroupService.addGroups(stageB.getId(), revive);

        TStage settled = new TStage();
        settled.setId(stageA.getId());
        settled.setStatus(StageConstants.STAGE_SETTLED);
        stageMapper.updateById(settled);

        // 两条入边 → 待落座;落位后预排必须同时含主晋级与复活候选(旧实现只会返回上一赛段 ADVANCE 2 人)
        placeAllHolding(stageB.getId());
        com.dance.street.game.domain.vo.PreBracketVo pb = stageFlowQueryService.getPreBracket(stageB.getId());
        assertEquals("PREVIEW", pb.getStatus());
        assertNotNull(pb.getSeededCompetitors());
        assertEquals(3, pb.getSeededCompetitors().size());
        assertTrue(pb.getSeededCompetitors().stream().anyMatch(s -> "复活候选C".equals(s.getName())));

        // 出口视角:listBySource 按 groups 扫描,同一名单行的两组成员都应被识别
        List<TStageRosterVo> bySource = rosterGroupService.listBySource(stageA.getId());
        assertEquals(1, bySource.size());
        assertEquals(2, bySource.get(0).getGroups().size());
        assertTrue(bySource.get(0).getGroups().stream()
            .allMatch(g -> stageA.getId().equals(g.getSourceStageId())));
    }

    /**
     * 规划中(DRAFT)可编辑出口规则;编辑默认边后它降级为人工边(generated=0)。
     * 上游开赛/结束后不允许再编辑它的出口(见 StageExitConfig/服务守卫)。
     */
    @Test
    void editGroupRuleWhileDraftIsAllowedAndDemotesGenerated() {
        TTournament t = new TTournament();
        t.setName("出口编辑");
        tournamentMapper.insert(t);
        TStageVo a = stageService.insertByBo(baseStage(t.getId(), "海选", "AUDITION", 0L, 3L, null));
        TStageVo b = stageService.insertByBo(
            baseStage(t.getId(), "16强", "KNOCKOUT", 3L, 1L, a.getId()));

        Long gid = rosterGroupStore.groupsOfStage(b.getId()).get(0).getId();
        com.dance.street.game.domain.bo.TStageRosterGroupBo edited = new com.dance.street.game.domain.bo.TStageRosterGroupBo();
        edited.setSourceStageId(a.getId());
        edited.setResultFilter(OutcomeStatusEnum.ELIMINATED.getCode());
        edited.setFillMode(RosterConstants.FILL_AUTO);
        edited.setQuota(0);
        rosterGroupService.updateGroup(b.getId(), gid, edited);

        TStageRosterGroupBo updated = rosterGroupService.listByTarget(b.getId()).get(0).getGroups().get(0);
        assertEquals(OutcomeStatusEnum.ELIMINATED.getCode(), updated.getResultFilter());
        assertEquals(Integer.valueOf(0), updated.getGenerated(), "编辑默认边后应降级为人工边");
    }

    /** 规则+覆盖+快照:REMOVE/SEED/ADD_GUEST 只影响名单,不写源;覆盖在 reset 后保留 */
    @Test
    void overrideDeltaShapesAssembledRoster() {
        TTournament tournament = new TTournament();
        tournament.setName("覆盖层名单赛事");
        tournamentMapper.insert(tournament);

        TStageVo audition = stageService.insertByBo(
            baseStage(tournament.getId(), "海选", "AUDITION", 0L, 5L, null));
        TStageVo round16 = stageService.insertByBo(
            baseStage(tournament.getId(), "16强", "KNOCKOUT", 4L, 1L, audition.getId()));
        TStage rule = new TStage();
        rule.setId(round16.getId());
        rule.setRuleConfig(
            "{\"mode\":\"KNOCKOUT\",\"knockout\":{\"template\":\"ROUND_8\",\"teamsCount\":4,\"advanceCount\":1,\"format\":\"BO1\"}}");
        stageMapper.updateById(rule);

        TCompetitor a = insertCompetitorWithReturn(tournament.getId(), audition.getId(), "晋级A", "1", 1L);
        TCompetitor b = insertCompetitorWithReturn(tournament.getId(), audition.getId(), "晋级B", "2", 2L);
        TCompetitor c = insertCompetitorWithReturn(tournament.getId(), audition.getId(), "晋级C", "3", 3L);
        TCompetitor d = insertCompetitorWithReturn(tournament.getId(), audition.getId(), "晋级D", "4", 4L);
        TCompetitor e = insertCompetitorWithReturn(tournament.getId(), audition.getId(), "晋级E", "5", 5L);
        // 额外落选行(仅用于 ADD_SOURCE 补位场景)
        TCompetitor f = new TCompetitor();
        f.setTournamentId(tournament.getId());
        f.setStageId(audition.getId());
        f.setType(0L);
        f.setName("落选F");
        f.setNumber("6");
        f.setSeedRank(6L);
        f.setFinalRank(6L);
        f.setOutcomeStatus(OutcomeStatusEnum.ELIMINATED.getCode());
        competitorMapper.insert(f);
        placeAuditionAdvancersInZone1(tournament.getId(), audition.getId());

        TStage settled = new TStage();
        settled.setId(audition.getId());
        settled.setStatus(StageConstants.STAGE_SETTLED);
        stageMapper.updateById(settled);
        // 故意不调 markReadyBySource:就绪度必须由源状态推导

        Long stageId = rosterGroupService.listByTarget(round16.getId()).get(0).getId();
        // 5 名候选超计划 4:直接报错(不自动挤位)
        assertThrows(ServiceException.class,
            () -> rosterConfirmationService.applyRoster(round16.getId()));
        assertEquals(OutcomeStatusEnum.ADVANCE.getCode(),
            competitorMapper.selectById(e.getId()).getOutcomeStatus());

        // REMOVE E 后装配成功,顺序 A/B/C/D 落种子 1..4
        TStageRosterOverrideBo removeE = new TStageRosterOverrideBo();
        removeE.setOp(RosterConstants.OVERRIDE_REMOVE);
        removeE.setSourceCompetitorId(e.getId());
        rosterOverrideService.addOverride(stageId, removeE);
        assertEquals(4, rosterConfirmationService.applyRoster(round16.getId()));
        Map<Long, Long> seedOf = new java.util.HashMap<>();
        competitorMapper.selectList(
                com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                    .eq(TCompetitor::getStageId, round16.getId()))
            .forEach(r -> seedOf.put(r.getSourceCompetitorId(), r.getSeedRank()));
        assertEquals(1L, seedOf.get(a.getId()));
        assertEquals(2L, seedOf.get(b.getId()));
        assertEquals(3L, seedOf.get(c.getId()));
        assertEquals(4L, seedOf.get(d.getId()));
        // 覆盖不写源:落选 F 仍为 ELIMINATED、E 仍 ADVANCE
        assertEquals(OutcomeStatusEnum.ADVANCE.getCode(),
            competitorMapper.selectById(e.getId()).getOutcomeStatus());

        // reset 后快照行删除,REMOVE 覆盖保留;预览与装配口径一致
        stageService.resetStageToDraft(round16.getId());
        assertEquals(0, competitorMapper.selectCount(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, round16.getId())));
        assertEquals(1, rosterOverrideService.listOverrides(stageId).size());
        com.dance.street.game.domain.vo.RosterPreviewVo preview =
            rosterViewService.previewAssembled(stageId);
        assertEquals(Boolean.TRUE, preview.getReady());
        assertEquals(Boolean.FALSE, preview.getApplied());
        assertEquals(4, preview.getItems().size());
        assertEquals(4, preview.getCapacity().intValue());

        // SEED C→1 + SEED D→2:强制占位后 A/B 顺延
        TStageRosterOverrideBo seedC = new TStageRosterOverrideBo();
        seedC.setOp(RosterConstants.OVERRIDE_SEED);
        seedC.setSourceCompetitorId(c.getId());
        seedC.setSeedRank(1L);
        rosterOverrideService.addOverride(stageId, seedC);
        TStageRosterOverrideBo seedD = new TStageRosterOverrideBo();
        seedD.setOp(RosterConstants.OVERRIDE_SEED);
        seedD.setSourceCompetitorId(d.getId());
        seedD.setSeedRank(2L);
        rosterOverrideService.addOverride(stageId, seedD);
        assertEquals(4, rosterConfirmationService.applyRoster(round16.getId()));
        seedOf.clear();
        competitorMapper.selectList(
                com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                    .eq(TCompetitor::getStageId, round16.getId()))
            .forEach(r -> seedOf.put(r.getSourceCompetitorId(), r.getSeedRank()));
        assertEquals(1L, seedOf.get(c.getId()));
        assertEquals(2L, seedOf.get(d.getId()));
        assertEquals(3L, seedOf.get(a.getId()));
        assertEquals(4L, seedOf.get(b.getId()));

        // 移除 D(快照前,保留 REMOVE E/SEED C)并加外卡 X:座位是位置——X 落进 D 让出来的 2 号空位
        // (不是"队尾";空位必须占号,新人优先填空位,后面的人不前移)
        stageService.resetStageToDraft(round16.getId());
        TStageRosterOverrideBo removeD = new TStageRosterOverrideBo();
        removeD.setOp(RosterConstants.OVERRIDE_REMOVE);
        removeD.setSourceCompetitorId(d.getId());
        rosterOverrideService.addOverride(stageId, removeD);
        TStageRosterOverrideBo addX = new TStageRosterOverrideBo();
        addX.setOp(RosterConstants.OVERRIDE_ADD_GUEST);
        addX.setGuestName("外卡X");
        addX.setGuestType(0L);
        rosterOverrideService.addOverride(stageId, addX);
        // 只填姓名加外卡:应同步建出一条选手(player)并回填到覆盖上,
        // 使外卡物化时能带上成员行,而不是"有名无人"的裸名字。
        // 人工加人现在就是中间层的一行(origin=MANUAL),listOverrides 从这张表反推
        TStageRosterOverrideVo xOverride = rosterOverrideService.listOverrides(stageId).stream()
            .filter(o -> RosterConstants.OVERRIDE_ADD_GUEST.equals(o.getOp()))
            .filter(o -> "外卡X".equals(o.getGuestName()))
            .findFirst().orElse(null);
        assertNotNull(xOverride, "应写入外卡行");
        assertNotNull(xOverride.getPlayerId(), "按姓名加外卡应回填 playerId");
        TPlayer xPlayer = playerMapper.selectById(xOverride.getPlayerId());
        assertNotNull(xPlayer, "应自动创建对应选手");
        assertEquals("外卡X", xPlayer.getName());
        assertEquals(tournament.getId(), xPlayer.getTournamentId());
        assertEquals(4, rosterConfirmationService.applyRoster(round16.getId()));
        List<TCompetitor> afterGuest = competitorMapper.selectList(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, round16.getId())
                .orderByAsc(TCompetitor::getSeedRank));
        assertEquals(4, afterGuest.size());
        TCompetitor xRow = afterGuest.stream()
            .filter(r -> "外卡X".equals(r.getName()))
            .findFirst().orElse(null);
        assertNotNull(xRow);
        assertEquals(RosterConstants.ENTRY_GUEST, xRow.getEntryTag());
        // 外卡身份只由 entryTag 表达;remark 不再写内部标记(旧「赛段嘉宾直加」路径的遗留)
        assertNull(xRow.getRemark(), "外卡不应把 GUEST 写进备注");
        assertEquals(2L, xRow.getSeedRank().longValue());
        assertNotNull(xRow.getNumber());
        assertTrue(xRow.getNumber().startsWith("G"));

        // ADD_SOURCE 补位:落选 F 虽不匹配默认晋级组,可显式拉入(超容时预览给出警告)
        stageService.resetStageToDraft(round16.getId());
        TStageRosterOverrideBo addF = new TStageRosterOverrideBo();
        addF.setOp(RosterConstants.OVERRIDE_ADD_SOURCE);
        addF.setSourceCompetitorId(f.getId());
        rosterOverrideService.addOverride(stageId, addF);
        preview = rosterViewService.previewAssembled(stageId);
        assertTrue(preview.getItems().stream()
            .anyMatch(i -> "落选F".equals(i.getName())));
        assertFalse(preview.getWarnings().isEmpty());
        assertEquals(RosterConstants.ENTRY_REVIVE, preview.getItems().stream()
            .filter(i -> "落选F".equals(i.getName()))
            .findFirst().get().getEntryTag());
        // 仍超 1 人:装配会被硬容量拒绝
        assertThrows(ServiceException.class,
            () -> rosterConfirmationService.applyRoster(round16.getId()));

        // 同一名单可以加多个不同外卡(按姓名去重,不再"只能有一张外卡")
        TStageRosterOverrideBo addX2 = new TStageRosterOverrideBo();
        addX2.setOp(RosterConstants.OVERRIDE_ADD_GUEST);
        addX2.setGuestName("外卡Y");
        addX2.setGuestType(0L);
        rosterOverrideService.addOverride(stageId, addX2);
        preview = rosterViewService.previewAssembled(stageId);
        assertEquals(2, preview.getItems().stream()
            .filter(i -> "GUEST".equals(i.getRefType())).count());
        // 同名外卡仍会被去重拦下
        TStageRosterOverrideBo dup = new TStageRosterOverrideBo();
        dup.setOp(RosterConstants.OVERRIDE_ADD_GUEST);
        dup.setGuestName("外卡Y");
        dup.setGuestType(0L);
        assertThrows(ServiceException.class, () -> rosterOverrideService.addOverride(stageId, dup));
    }

    /** S1 双写:名单即赛段属性:roster_config_json/applied/skipped 落于 t_stage */
    @Test
    void rosterColumnsLiveOnStage() {
        TTournament tournament = new TTournament();
        tournament.setName("S1双写赛事");
        tournamentMapper.insert(tournament);

        TStageVo stage1 = stageService.insertByBo(
            baseStage(tournament.getId(), "海选", "AUDITION", 0L, 3L, null));
        TStageVo stage2 = stageService.insertByBo(
            baseStage(tournament.getId(), "16强", "KNOCKOUT", 2L, 1L, stage1.getId()));

        // 建段默认组已落进来源组边表(表化后不再写 t_stage 的 JSON 列)
        TStage stageRow = stageMapper.selectById(stage2.getId());
        List<TStageRosterGroupBo> defaultGroups = rosterGroupStore.groupsOfStage(stage2.getId());
        assertEquals(1, defaultGroups.size(), "建段应自动补一条默认衔接边");
        assertEquals(stage1.getId(), defaultGroups.get(0).getSourceStageId(), "默认衔接应指向上一赛段");
        // 海选来源的默认出口是"按圈固定边"(generated=0),不随链自动改挂
        assertEquals(Integer.valueOf(0), defaultGroups.get(0).getGenerated(), "海选来源的默认出口应按圈生成固定边");
        assertEquals("ZONE-1", defaultGroups.get(0).getZone(), "单圈海选默认出口应绑第 1 圈");
        assertEquals(0L, stageRow.getRosterApplied().longValue());
        assertEquals(0L, stageRow.getRosterSkipped().longValue());

        // 追加来源组(复活)后 config 双写为 2 组
        TStageRosterBo revive = new TStageRosterBo();
        revive.setSourceStageId(stage1.getId());
        revive.setResultFilter(OutcomeStatusEnum.ELIMINATED.getCode());
        revive.setFillMode(RosterConstants.FILL_AUTO);
        rosterGroupService.addGroups(stage2.getId(), revive);
        TStageRosterVo vo = rosterGroupService.listByTarget(stage2.getId()).get(0);
        assertEquals(2, vo.getGroups().size());
        assertEquals(2, rosterGroupStore.groupsOfStage(stage2.getId()).size(), "边表应有两组");

        // apply 成功后 roster_applied=1;reset 后回 0
        insertCompetitorWithReturn(tournament.getId(), stage1.getId(), "晋级A", "1", 1L);
        insertCompetitorWithReturn(tournament.getId(), stage1.getId(), "晋级B", "2", 2L);
        placeAuditionAdvancersInZone1(tournament.getId(), stage1.getId());
        TStage settled = new TStage();
        settled.setId(stage1.getId());
        settled.setStatus(StageConstants.STAGE_SETTLED);
        stageMapper.updateById(settled);
        placeAllHolding(stage2.getId());
        assertEquals(2, rosterConfirmationService.applyRoster(stage2.getId()));
        assertEquals(1L, stageMapper.selectById(stage2.getId()).getRosterApplied().longValue());
        // S2b:快照行 from_roster=1
        assertTrue(competitorMapper.selectList(
                com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                    .eq(TCompetitor::getStageId, stage2.getId()))
            .stream().allMatch(r -> Long.valueOf(1L).equals(r.getFromRoster())));
        stageService.resetStageToDraft(stage2.getId());
        assertEquals(0L, stageMapper.selectById(stage2.getId()).getRosterApplied().longValue());

        // 显式跳过 → roster_skipped=1;reset → 0
        rosterGroupService.markSkipped(vo.getId());
        assertEquals(1L, stageMapper.selectById(stage2.getId()).getRosterSkipped().longValue());
        stageService.resetStageToDraft(stage2.getId());
        assertEquals(0L, stageMapper.selectById(stage2.getId()).getRosterSkipped().longValue());
    }

    /**
     * 删掉默认衔接边后不再自动补回 —— 表化后的关键语义变更。
     *
     * <p>回归的事故:此前按"有没有引用链上前驱的组"判断,删掉默认衔接后立刻补回,
     * 于是分支赛段永远甩不掉"链上前驱"这个假来源,真正的分支(branch)根本配不出来。</p>
     */
    @Test
    void deletedDefaultEdgeIsNotRestored() {
        TTournament tournament = new TTournament();
        tournament.setName("默认衔接兜底赛事");
        tournamentMapper.insert(tournament);

        TStageVo s0 = stageService.insertByBo(
            baseStage(tournament.getId(), "预选", "KNOCKOUT", 2L, 1L, null));
        TStageVo s1 = stageService.insertByBo(
            baseStage(tournament.getId(), "海选", "AUDITION", 0L, 16L, s0.getId()));
        TStageVo s2 = stageService.insertByBo(
            baseStage(tournament.getId(), "16强", "KNOCKOUT", 16L, 8L, s1.getId()));

        // 建段时自动生成默认衔接:直接前驱(s1)的晋级者
        List<TStageRosterGroupBo> groups = rosterGroupService.listByTarget(s2.getId()).get(0).getGroups();
        assertEquals(1, groups.size());
        assertEquals(s1.getId(), groups.get(0).getSourceStageId());

        // 追加一条跨级来源(引用更早的 s0,不指向直接前驱),再删掉默认的 s1 组
        TStageRosterBo extra = new TStageRosterBo();
        extra.setSourceStageId(s0.getId());
        extra.setResultFilter(OutcomeStatusEnum.ELIMINATED.getCode());
        extra.setFillMode(RosterConstants.FILL_AUTO);
        extra.setQuota(0);
        rosterGroupService.addGroups(s2.getId(), extra);
        List<TStageRosterGroupBo> before = rosterGroupService.listByTarget(s2.getId()).get(0).getGroups();
        assertEquals(2, before.size());
        Long defaultGroupId = null;
        for (TStageRosterGroupBo g : before) {
            if (s1.getId().equals(g.getSourceStageId())) {
                defaultGroupId = g.getId();
                break;
            }
        }
        assertNotNull(defaultGroupId);
        rosterGroupService.removeGroup(s2.getId(), defaultGroupId);

        // 删除后不再补回:剩下的只有人工配的跨级来源
        List<TStageRosterGroupBo> after = rosterGroupService.listByTarget(s2.getId()).get(0).getGroups();
        assertEquals(1, after.size(), "删掉默认衔接后应只剩跨级来源这一条");
        assertTrue(after.stream().noneMatch(g -> s1.getId().equals(g.getSourceStageId())),
            "默认衔接删掉就是删掉,不再自动补回");
        assertEquals(s0.getId(), after.get(0).getSourceStageId(), "剩下的应是人工配置的跨级来源");
    }

    /** 中间插段:旧直连边必须由新赛段接管,不能让海选继续直接连到原后继。 */
    @Test
    void chainInsertReplacesAuditionDirectExitWithInsertedStage() {
        TTournament tournament = new TTournament();
        tournament.setName("插段名单对账赛事");
        tournamentMapper.insert(tournament);

        TStageVo audition = stageService.insertByBo(
            baseStage(tournament.getId(), "海选", "AUDITION", 0L, 8L, null));
        TStageVo round16 = stageService.insertByBo(
            baseStage(tournament.getId(), "16强", "KNOCKOUT", 8L, 1L, audition.getId()));
        assertEquals(audition.getId(), rosterGroupService.listByTarget(round16.getId()).get(0).getGroups().get(0).getSourceStageId());

        // 在海选与 16 强之间插入"排名赛"(插到海选之后)
        TStageBo inserted = baseStage(tournament.getId(), "排名赛", "RANK", 8L, 4L, audition.getId());
        TStageVo insertedStage = stageService.insertByBo(inserted);

        // 前驱按 next 链推导(库里不再有 prev 列)
        Long prevId = stageService.queryById(round16.getId()).getPrevStageId();
        assertNotNull(prevId);
        assertEquals("排名赛", stageMapper.selectById(prevId).getName());
        List<TStageRosterGroupBo> groups = rosterGroupService.listByTarget(round16.getId()).get(0).getGroups();
        assertEquals(1, groups.size(), "16强 应只保留新插入赛段这条链式来源");
        assertEquals(insertedStage.getId(), groups.getFirst().getSourceStageId(),
            "旧的 海选→16强 直连边应替换为 排名赛→16强");
        assertTrue(groups.stream().noneMatch(g -> audition.getId().equals(g.getSourceStageId())),
            "16强 不应继续直接依赖海选");
        assertTrue(rosterGroupStore.groupsOfStage(insertedStage.getId()).stream()
                .anyMatch(g -> audition.getId().equals(g.getSourceStageId())
                    && Integer.valueOf(0).equals(g.getGenerated())),
            "海选的按圈固定出口应接到新插入赛段");
    }

    /** 手工名单:C 拖到首位 → 移出 A → 补落选者 F → 加外卡 G,顺序即出场次序 */
    @Test
    void manualRosterEditingIsFreeForm() {
        TTournament tournament = new TTournament();
        tournament.setName("手工名单赛事");
        tournamentMapper.insert(tournament);

        TStageVo audition = stageService.insertByBo(
            baseStage(tournament.getId(), "海选", "AUDITION", 0L, 5L, null));
        TStageVo round8 = stageService.insertByBo(
            baseStage(tournament.getId(), "8强", "KNOCKOUT", 6L, 1L, audition.getId()));
        TStage rule = new TStage();
        rule.setId(round8.getId());
        rule.setRuleConfig(
            "{\"mode\":\"KNOCKOUT\",\"knockout\":{\"template\":\"ROUND_8\",\"teamsCount\":6,\"advanceCount\":1,\"format\":\"BO1\"}}");
        stageMapper.updateById(rule);

        TCompetitor a = insertCompetitorWithReturn(tournament.getId(), audition.getId(), "A", "1", 1L);
        TCompetitor b = insertCompetitorWithReturn(tournament.getId(), audition.getId(), "B", "2", 2L);
        TCompetitor c = insertCompetitorWithReturn(tournament.getId(), audition.getId(), "C", "3", 3L);
        // 落选者:规则不会带入,只能手工补
        TCompetitor f = new TCompetitor();
        f.setTournamentId(tournament.getId());
        f.setStageId(audition.getId());
        f.setType(0L);
        f.setName("落选F");
        f.setNumber("9");
        f.setFinalRank(9L);
        f.setOutcomeStatus(OutcomeStatusEnum.ELIMINATED.getCode());
        competitorMapper.insert(f);
        placeAuditionAdvancersInZone1(tournament.getId(), audition.getId());

        TStage settled = new TStage();
        settled.setId(audition.getId());
        settled.setStatus(StageConstants.STAGE_SETTLED);
        stageMapper.updateById(settled);

        Long stageId = rosterGroupService.listByTarget(round8.getId()).get(0).getId();
        assertEquals(List.of("A", "B", "C"), assembledNames(round8.getId()));

        // 1) 拖动排序:C 排到第一位
        rosterOverrideService.reorderRoster(stageId, List.of(orderItem(c.getId()), orderItem(a.getId()), orderItem(b.getId())));
        assertEquals(List.of("C", "A", "B"), assembledNames(round8.getId()));

        // 2) 移出 A,并保持 C 在前
        TStageRosterOverrideBo removeA = new TStageRosterOverrideBo();
        removeA.setOp(RosterConstants.OVERRIDE_REMOVE);
        removeA.setSourceCompetitorId(a.getId());
        rosterOverrideService.addOverride(stageId, removeA);
        rosterOverrideService.reorderRoster(stageId, List.of(orderItem(c.getId()), orderItem(b.getId())));

        // 3) 从同一赛段手工补落选者 F:不受来源组规则限制
        TStageRosterOverrideBo addF = new TStageRosterOverrideBo();
        addF.setOp(RosterConstants.OVERRIDE_ADD_SOURCE);
        addF.setSourceCompetitorId(f.getId());
        rosterOverrideService.addOverride(stageId, addF);
        rosterOverrideService.reorderRoster(stageId,
            List.of(orderItem(c.getId()), orderItem(b.getId()), orderItem(f.getId())));

        // 4) 外卡(无来源)
        TStageRosterOverrideBo guest = new TStageRosterOverrideBo();
        guest.setOp(RosterConstants.OVERRIDE_ADD_GUEST);
        guest.setGuestName("特邀G");
        guest.setGuestType(0L);
        rosterOverrideService.addOverride(stageId, guest);
        rosterOverrideService.reorderRoster(stageId,
            List.of(orderItem(c.getId()), orderItem(b.getId()), orderItem(f.getId())));

        assertEquals(List.of("C", "B", "落选F", "特邀G"), assembledNames(round8.getId()));

        // 5) 确认名单:列表位置即出场次序
        assertEquals(4, rosterConfirmationService.applyRoster(round8.getId()));
        Map<String, Long> seedOf = new java.util.HashMap<>();
        competitorMapper.selectList(
                com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                    .eq(TCompetitor::getStageId, round8.getId()))
            .forEach(r -> seedOf.put(r.getName(), r.getSeedRank()));
        assertEquals(1L, seedOf.get("C"));
        assertEquals(2L, seedOf.get("B"));
        assertEquals(3L, seedOf.get("落选F"));
        assertEquals(4L, seedOf.get("特邀G"));
    }

    private List<String> assembledNames(Long stageId) {
        return rosterViewService.previewAssembled(stageId).getItems().stream()
            .map(RosterPreviewItemVo::getName)
            .toList();
    }

    private TStageRosterOrderBo.Item orderItem(Long sourceCompetitorId) {
        TStageRosterOrderBo.Item item = new TStageRosterOrderBo.Item();
        item.setSourceCompetitorId(sourceCompetitorId);
        return item;
    }

    /** 手动补参赛方(带返回实体,便于断言种子映射) */
    private TCompetitor insertCompetitorWithReturn(Long tournamentId, Long stageId, String name,
                                                   String number, Long finalRank) {
        TCompetitor c = new TCompetitor();
        c.setTournamentId(tournamentId);
        c.setStageId(stageId);
        c.setType(0L);
        c.setName(name);
        c.setNumber(number);
        c.setSeedRank(finalRank);
        c.setFinalRank(finalRank);
        c.setOutcomeStatus(OutcomeStatusEnum.ADVANCE.getCode());
        competitorMapper.insert(c);
        return c;
    }

    private TStageVo createStage(Long tournamentId, String name, String mode,
                                 Long start, Long end, Long afterStageId, String ruleConfig) {
        TStageBo bo = baseStage(tournamentId, name, mode, start, end, afterStageId);
        bo.setRuleConfig(ruleConfig);
        return stageService.insertByBo(bo);
    }

    private void insertPendingCompetitor(Long tournamentId, Long stageId, String name, String number) {
        TCompetitor c = new TCompetitor();
        c.setTournamentId(tournamentId);
        c.setStageId(stageId);
        c.setType(0L);
        c.setName(name);
        c.setNumber(number);
        c.setOutcomeStatus(OutcomeStatusEnum.PENDING.getCode());
        competitorMapper.insert(c);
    }

    private long countOutcome(Long stageId, String outcome) {
        return competitorMapper.selectCount(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stageId)
                .eq(TCompetitor::getOutcomeStatus, outcome));
    }

    /**
     * 海选按圈判:开赛前每个圈都必须有裁判,否则圈上没人能打分、赛段结束不了。
     * 开赛前赛段下的场次就是圈,这里给每个圈各绑一名裁判。
     */
    private void bindRefereeToCircles(TStageVo stage) {
        List<TMatch> circles = matchMapper.selectList(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TMatch>lambdaQuery()
                .eq(TMatch::getStageId, stage.getId()));
        for (TMatch m : circles) {
            TMatchReferee mr = new TMatchReferee();
            mr.setMatchId(m.getId());
            mr.setRefereeId(0L);
            mr.setTournamentId(stage.getTournamentId());
            matchRefereeMapper.insert(mr);
        }
    }

    /** 淘汰赛单场(2 人)直接判定胜负并结算 */
    private void finishKnockoutStage(Long stageId) {
        List<TMatch> matches = matchMapper.selectList(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TMatch>lambdaQuery()
                .eq(TMatch::getStageId, stageId));
        assertEquals(1, matches.size());
        // 淘汰赛逐场放行:先开始场次,裁判才可判罚
        matchResultService.startMatch(matches.get(0).getId());
        List<TMatchParticipant> parts = participantMapper.selectList(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TMatchParticipant>lambdaQuery()
                .eq(TMatchParticipant::getMatchId, matches.get(0).getId())
                .isNotNull(TMatchParticipant::getCompetitorId)
                .orderByAsc(TMatchParticipant::getDisplaySlotIndex));
        assertEquals(2, parts.size());
        SubmitResultBo bo = new SubmitResultBo();
        bo.setMatchId(matches.get(0).getId());
        bo.setRefereeId(null);
        bo.setOutcomes(Map.of(
            parts.get(0).getCompetitorId(), "WIN",
            parts.get(1).getCompetitorId(), "LOSS"));
        matchResultService.submitResult(bo);
    }

    /** 海选逐选手打分:给本赛段全部参赛者每人一个分数 */
    private void scoreAllAuditionParticipants(Long stageId) {
        List<TMatch> matches = matchMapper.selectList(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TMatch>lambdaQuery()
                .eq(TMatch::getStageId, stageId));
        assertEquals(1, matches.size());
        List<TMatchParticipant> parts = participantMapper.selectList(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TMatchParticipant>lambdaQuery()
                .eq(TMatchParticipant::getMatchId, matches.get(0).getId())
                .isNotNull(TMatchParticipant::getCompetitorId));
        assertEquals(1, parts.size());
        SubmitResultBo bo = new SubmitResultBo();
        bo.setMatchId(matches.get(0).getId());
        bo.setRefereeId(null);
        ScoreEntryBo score = new ScoreEntryBo();
        score.setCompetitorId(parts.get(0).getCompetitorId());
        score.setScore(new BigDecimal("8.0"));
        bo.setScores(List.of(score));
        matchResultService.submitResult(bo);
    }

    /**
     * 回归:名单已装配后「保存赛段/开始赛段回写」(链路未变)不应报错。
     * 旧实现按"传进来的旧前驱"判断,导致普通保存被误判为改链,抛
     * "赛段[xx]名单已装配,请先重置该赛段后再调整赛段链路"。
     */
    @Test
    void savingStageWithLockedRosterAndUnchangedLinksDoesNotThrow() {
        TTournament tournament = new TTournament();
        tournament.setName("保存赛段回归赛事");
        tournamentMapper.insert(tournament);

        TStageVo audition = stageService.insertByBo(
            baseStage(tournament.getId(), "海选", "AUDITION", 0L, 2L, null));
        TStageVo fin = stageService.insertByBo(
            baseStage(tournament.getId(), "决赛", "KNOCKOUT", 2L, 1L, audition.getId()));

        insertCompetitorWithReturn(tournament.getId(), audition.getId(), "晋级A", "1", 1L);
        insertCompetitorWithReturn(tournament.getId(), audition.getId(), "晋级B", "2", 2L);
        placeAuditionAdvancersInZone1(tournament.getId(), audition.getId());
        TStage settled = new TStage();
        settled.setId(audition.getId());
        settled.setStatus(StageConstants.STAGE_SETTLED);
        stageMapper.updateById(settled);

        assertEquals(2, rosterConfirmationService.applyRoster(fin.getId()));
        assertEquals(RosterConstants.ROSTER_CONFIRMED,
            rosterGroupService.listByTarget(fin.getId()).get(0).getState());

        // 状态不能借配置回写迁移；生命周期的状态推进由专用接口负责。
        com.dance.street.game.domain.bo.TStageConfigBo sameConfig = new com.dance.street.game.domain.bo.TStageConfigBo();
        sameConfig.setId(fin.getId());
        sameConfig.setName("决赛");
        sameConfig.setStageMode("KNOCKOUT");
        sameConfig.setTeamCountStart(2L);
        sameConfig.setTeamCountEnd(1L);
        sameConfig.setStatus(StageConstants.STAGE_GAMING);
        assertThrows(ServiceException.class, () -> stageService.updateConfig(sameConfig),
            "配置回写不能绕过开赛守卫");

        // 不带状态迁移的普通配置保存仍应正常，且不能因名单已装而被拦。
        sameConfig.setStatus(StageConstants.STAGE_DRAFT);
        sameConfig.setName("决赛-配置保存");
        assertDoesNotThrow(() -> stageService.updateConfig(sameConfig));
        assertEquals("决赛-配置保存", stageService.queryById(fin.getId()).getName());
        assertEquals(audition.getId(), stageService.queryById(fin.getId()).getPrevStageId());
    }

    /**
     * 在已装配名单的下游之前插入新赛段:插入会改写下游来源边,必须要求先重置下游(整单拦截并回滚)。
     */
    @Test
    void insertingBeforeStageWithLockedRosterThrows() {
        TTournament tournament = new TTournament();
        tournament.setName("锁定名单插链赛事");
        tournamentMapper.insert(tournament);

        TStageVo b = stageService.insertByBo(baseStage(tournament.getId(), "预选B", "KNOCKOUT", 2L, 1L, null));
        TStageVo fin = stageService.insertByBo(baseStage(tournament.getId(), "决赛", "KNOCKOUT", 2L, 1L, b.getId()));

        insertCompetitorWithReturn(tournament.getId(), b.getId(), "晋级A", "1", 1L);
        insertCompetitorWithReturn(tournament.getId(), b.getId(), "晋级B", "2", 2L);
        TStage settled = new TStage();
        settled.setId(b.getId());
        settled.setStatus(StageConstants.STAGE_SETTLED);
        stageMapper.updateById(settled);
        assertEquals(2, rosterConfirmationService.applyRoster(fin.getId()));

        // 在 B 与已锁定名单的决赛之间插入新赛段 → 决赛来源边要改挂 → 名单已装配,应整单回滚
        assertThrows(ServiceException.class,
            () -> stageService.insertByBo(baseStage(tournament.getId(), "插队赛段", "KNOCKOUT", 2L, 1L, b.getId())));
        assertEquals(b.getId(), stageService.queryById(fin.getId()).getPrevStageId(),
            "拦截必须整单回滚,链保持原样");
    }

    /** 入口赛段(仅签到 STREAM 组)也接受显式外卡:覆盖是人工决定,不依赖来源组 */
    @Test
    void guestOverrideMaterializesOnEntryStage() {
        TTournament tournament = new TTournament();
        tournament.setName("入口赛段外卡赛事");
        tournamentMapper.insert(tournament);

        TStageVo stage = stageService.insertByBo(
            baseStage(tournament.getId(), "8强", "KNOCKOUT", 2L, 1L, null));
        TStage rule = new TStage();
        rule.setId(stage.getId());
        rule.setRuleConfig(
            "{\"mode\":\"KNOCKOUT\",\"knockout\":{\"template\":\"ROUND_8\",\"teamsCount\":2,"
                + "\"advanceCount\":1,\"format\":\"BO1\"}}");
        stageMapper.updateById(rule);

        Long stageId = rosterGroupService.listByTarget(stage.getId()).get(0).getId();
        TStageRosterOverrideBo guest = new TStageRosterOverrideBo();
        guest.setOp(RosterConstants.OVERRIDE_ADD_GUEST);
        guest.setGuestName("外卡甲");
        guest.setGuestType(0L);
        rosterOverrideService.addOverride(stageId, guest);

        assertEquals(1, rosterConfirmationService.applyRoster(stage.getId()));
        List<TCompetitor> rows = competitorMapper.selectList(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, stage.getId()));
        assertEquals(1, rows.size());
        assertEquals("外卡甲", rows.get(0).getName());
        assertEquals(RosterConstants.ENTRY_GUEST, rows.get(0).getEntryTag());
        assertEquals(RosterConstants.ROSTER_CONFIRMED,
            rosterGroupService.listByTarget(stage.getId()).get(0).getState());
    }

    private TStageBo baseStage(Long tournamentId, String name, String mode,
                               Long start, Long end, Long afterStageId) {
        TStageBo bo = new TStageBo();
        bo.setTournamentId(tournamentId);
        bo.setName(name);
        bo.setStageMode(mode);
        bo.setStatus(StageConstants.STAGE_DRAFT);
        bo.setTeamCountStart(start);
        bo.setTeamCountEnd(end);
        bo.setAfterStageId(afterStageId);
        bo.setIsInitialized(0L);
        return bo;
    }

    /**
     * 测试用:给海选段建一个 ZONE-1 圈场次,并把它的晋级者按 finalRank 落进圈里。
     * "按圈出口"取人依赖 {@code participant.rank_in_match},只插 competitor 是取不到人的。
     */
    private void placeAuditionAdvancersInZone1(Long tournamentId, Long auditionStageId) {
        Long matchId = matchMapper.selectList(
                com.baomidou.mybatisplus.core.toolkit.Wrappers.<TMatch>lambdaQuery()
                    .eq(TMatch::getStageId, auditionStageId))
            .stream().filter(m -> "ZONE-1".equals(m.getDisplayZone()))
            .map(TMatch::getId).findFirst().orElse(null);
        if (matchId == null) {
            TMatch m = new TMatch();
            m.setTournamentId(tournamentId);
            m.setStageId(auditionStageId);
            m.setName("海选赛-1圈");
            m.setDisplayZone("ZONE-1");
            m.setDisplayRow(0L);
            m.setStatus(StageConstants.MATCH_GAMING);
            m.setMatchMode("VOTING");
            matchMapper.insert(m);
            matchId = m.getId();
        }
        List<TCompetitor> comps = competitorMapper.selectList(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, auditionStageId)
                .eq(TCompetitor::getOutcomeStatus, OutcomeStatusEnum.ADVANCE.getCode()));
        long slot = 0;
        for (TCompetitor c : comps) {
            TMatchParticipant p = new TMatchParticipant();
            p.setTournamentId(tournamentId);
            p.setMatchId(matchId);
            p.setCompetitorId(c.getId());
            p.setDisplaySlotIndex(slot);
            p.setSlotKind(StageConstants.SLOT_PLAYER);
            p.setRankInMatch(c.getFinalRank() == null ? slot + 1 : c.getFinalRank());
            p.setScoreValue(java.math.BigDecimal.TEN);
            participantMapper.insert(p);
            slot++;
        }
    }

    private void insertCompetitor(Long tournamentId, Long stageId, String name,
                                  String number, Long finalRank) {
        TCompetitor c = new TCompetitor();
        c.setTournamentId(tournamentId);
        c.setStageId(stageId);
        c.setType(0L);
        c.setName(name);
        c.setNumber(number);
        c.setSeedRank(finalRank);
        c.setFinalRank(finalRank);
        c.setOutcomeStatus(OutcomeStatusEnum.ADVANCE.getCode());
        competitorMapper.insert(c);
    }

    /**
     * 回归:创建流程曾把 is_initialized 提前置 1(赛段实为空,既无对阵也无参赛行)。
     * 这类赛段仍必须能装配晋级名单,否则整条晋级链会断在"赛段已初始化,名单已锁定"。
     */
    @Test
    void emptyStageWithStaleInitializedFlagStillAcceptsRoster() {
        TTournament tournament = new TTournament();
        tournament.setName("旧标志空赛段");
        tournamentMapper.insert(tournament);
        Long tid = tournament.getId();

        TStageVo source = createStage(tid, "海选", "AUDITION", 0L, 1L, null,
            "{\"mode\":\"AUDITION\",\"advanceCount\":1,\"maxScore\":10,\"circles\":1}");
        TStageVo target = createStage(tid, "下一赛段", "KNOCKOUT", 1L, 1L, source.getId(),
            "{\"mode\":\"KNOCKOUT\",\"knockout\":{\"teamsCount\":1,\"advanceCount\":1},"
                + "\"scoring\":{\"matchMode\":\"STANDARD\"}}");

        // 源赛段产生 1 名晋级者并结算
        insertCompetitor(tid, source.getId(), "选手A", "1", 1L);
        placeAuditionAdvancersInZone1(tid, source.getId());
        TStage settled = new TStage();
        settled.setId(source.getId());
        settled.setStatus(StageConstants.STAGE_SETTLED);
        stageMapper.updateById(settled);

        // 模拟误标:is_initialized 被提前置 1,但赛段没有任何对阵与参赛行
        TStage stale = new TStage();
        stale.setId(target.getId());
        stale.setIsInitialized(1L);
        stageMapper.updateById(stale);
        assertEquals(1L, stageMapper.selectById(target.getId()).getIsInitialized());
        assertEquals(0, competitorMapper.selectCount(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, target.getId())));

        assertEquals(1, rosterConfirmationService.applyRoster(target.getId()),
            "空赛段(仅 is_initialized 误标)仍应能装配晋级名单");
        assertEquals(1, countOutcome(target.getId(), OutcomeStatusEnum.PENDING.getCode()));
    }

    /** 建段时自动补的那条默认衔接边的行 ID */
    private Long defaultGroupIdOf(Long targetStageId) {
        return rosterGroupStore.groupsOfStage(targetStageId).stream()
            .filter(g -> Integer.valueOf(1).equals(g.getGenerated()))
            .map(TStageRosterGroupBo::getId)
            .findFirst()
            .orElseThrow(() -> new AssertionError("该赛段应有系统生成的默认衔接边"));
    }

    /** 模拟导播在中间态把"待落位"的人拖到座位上(多入口汇合必须先落位才能确认名单) */
    private void placeAllHolding(Long targetStageId) {
        List<TStageRosterEntry> rows = rosterEntryStore.entriesOf(targetStageId);
        Set<Long> used = new HashSet<>();
        for (TStageRosterEntry row : rows) {
            if (row.getSlot() != null) {
                used.add(row.getSlot());
            }
        }
        List<TStageRosterOrderBo.Item> items = new ArrayList<>();
        long next = 1L;
        for (TStageRosterEntry row : rows) {
            if (!StageConstants.SLOT_PLAYER.equals(row.getSlotKind()) || row.getSlot() != null) {
                continue;
            }
            while (used.contains(next)) {
                next++;
            }
            TStageRosterOrderBo.Item it = new TStageRosterOrderBo.Item();
            it.setOverrideId(row.getId());
            it.setSeedRank(next);
            items.add(it);
            used.add(next);
        }
        if (!items.isEmpty()) {
            rosterOverrideService.reorderRoster(targetStageId, items);
        }
    }

    /** 撤销来源赛段数据:下游中间态里「由该来源边带进来的人」应被清空(只清这个边)。 */
    @Test
    void resetSourceClearsDownstreamEntriesOfThatEdge() {
        TTournament tournament = new TTournament();
        tournament.setName("撤销来源清下游中间态");
        tournamentMapper.insert(tournament);

        TStageVo source = stageService.insertByBo(baseStage(tournament.getId(), "海选", "AUDITION", 0L, 2L, null));
        TStageVo target = stageService.insertByBo(
            baseStage(tournament.getId(), "决赛", "KNOCKOUT", 2L, 1L, source.getId()));
        TStage targetRule = new TStage();
        targetRule.setId(target.getId());
        targetRule.setRuleConfig(
            "{\"mode\":\"KNOCKOUT\",\"knockout\":{\"template\":\"FINAL\",\"teamsCount\":2,\"advanceCount\":1,"
                + "\"format\":\"BO1\",\"pairingMode\":\"SEQUENTIAL\"}}");
        stageMapper.updateById(targetRule);

        insertCompetitor(tournament.getId(), source.getId(), "选手A", "1", 1L);
        insertCompetitor(tournament.getId(), source.getId(), "选手B", "2", 2L);
        placeAuditionAdvancersInZone1(tournament.getId(), source.getId());
        TStage settled = new TStage();
        settled.setId(source.getId());
        settled.setStatus(StageConstants.STAGE_SETTLED);
        stageMapper.updateById(settled);

        // 下游中间态已经铺出「来自 source 这条边」的行
        List<TStageRosterEntry> before = rosterEntryStore.entriesOf(target.getId());
        assertTrue(before.stream().anyMatch(r -> source.getId().equals(r.getSourceStageId())),
            "下游中间态应有来自来源边的行");
        long headCompetitorsBefore = competitorMapper.selectCount(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, source.getId()));
        assertTrue(headCompetitorsBefore > 0);

        // 目标未确认名单 → 允许撤销来源;撤销后该边的行应被清空
        stageService.resetStageToDraft(source.getId());

        List<TStageRosterEntry> after = rosterEntryStore.entriesOf(target.getId());
        assertEquals(0, after.stream().filter(r -> source.getId().equals(r.getSourceStageId())).count(),
            "撤销来源后,下游中间态里来自该边的行应被清空");
        assertEquals(0, after.stream().filter(r -> r.getSourceCompetitorId() != null).count(),
            "该边带进来的人应全部摘掉");
        // 链头(入口赛段)撤销:没有中间态,选手保留、比赛数据清空
        assertEquals(headCompetitorsBefore, competitorMapper.selectCount(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, source.getId())), "链头撤销应保留选手");
        // 入口海选:圈场次与落圈明细保留(否则重开赛报「尚未落圈」),只清判罚数据
        List<TMatch> headMatches = matchMapper.selectList(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TMatch>lambdaQuery()
                .eq(TMatch::getStageId, source.getId()));
        assertFalse(headMatches.isEmpty(), "入口海选撤销应保留圈场次");
        assertTrue(headMatches.stream().allMatch(m -> StageConstants.MATCH_PENDING.equals(m.getStatus())),
            "圈场次应回待开始");
    }

    /** 链头(入口赛段)撤销:没有中间态,保留选手,只清比赛数据。 */
    @Test
    void resetEntryStageKeepsCompetitorsAndClearsMatchData() {
        TTournament tournament = new TTournament();
        tournament.setName("链头撤销");
        tournamentMapper.insert(tournament);
        Long tid = tournament.getId();

        TStageVo head = stageService.insertByBo(baseStage(tid, "海选", "AUDITION", 0L, 2L, null));
        TStage headRule = new TStage();
        headRule.setId(head.getId());
        headRule.setRuleConfig("{\"mode\":\"AUDITION\",\"circles\":1,\"advanceCount\":1,\"maxScore\":10}");
        stageMapper.updateById(headRule);
        insertCompetitor(tid, head.getId(), "选手A", "1", 1L);
        insertCompetitor(tid, head.getId(), "选手B", "2", 2L);
        placeAuditionAdvancersInZone1(tid, head.getId());
        // 圈裁判绑定:开赛守卫要求每圈有裁判
        TMatch circle = matchMapper.selectList(com.baomidou.mybatisplus.core.toolkit.Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, head.getId())).get(0);
        TMatchReferee mr = new TMatchReferee();
        mr.setTournamentId(tid);
        mr.setMatchId(circle.getId());
        mr.setRefereeId(999L);
        matchRefereeMapper.insert(mr);
        // 旧的二海加赛场次:撤销时必须删掉,否则重开后完成赛段会报「需要加赛」
        TMatch tiebreak = new TMatch();
        tiebreak.setTournamentId(tid);
        tiebreak.setStageId(head.getId());
        tiebreak.setName("海选赛-1圈-加赛");
        tiebreak.setDisplayZone("ZONE-1");
        tiebreak.setMatchType(StageConstants.MATCH_TYPE_TIEBREAKER);
        tiebreak.setStatus(StageConstants.MATCH_GAMING);
        tiebreak.setMatchMode("VOTING");
        matchMapper.insert(tiebreak);

        assertEquals(2, competitorMapper.selectCount(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, head.getId())));
        assertTrue(matchMapper.selectCount(com.baomidou.mybatisplus.core.toolkit.Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, head.getId())) > 0, "撤销前应有比赛数据");
        assertEquals(2, participantMapper.selectCount(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TMatchParticipant>lambdaQuery()
                .eq(TMatchParticipant::getMatchId, circle.getId())), "撤销前应有落圈明细");

        TStage gaming = new TStage();
        gaming.setId(head.getId());
        gaming.setStatus(StageConstants.STAGE_GAMING);
        stageMapper.updateById(gaming);

        stageService.resetStageToDraft(head.getId());

        assertEquals(2, competitorMapper.selectCount(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, head.getId())), "链头撤销应保留选手");
        // 入口海选:圈场次与落圈明细保留(否则重开赛报「尚未落圈」),只清判罚数据
        List<TMatch> headMatchesAfter = matchMapper.selectList(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TMatch>lambdaQuery()
                .eq(TMatch::getStageId, head.getId()));
        assertEquals(1, headMatchesAfter.size(), "入口海选撤销应保留圈场次、删除旧加赛场次");
        assertEquals(circle.getId(), headMatchesAfter.get(0).getId(), "保留的应是圈场次而不是加赛场次");
        assertEquals(2, participantMapper.selectCount(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TMatchParticipant>lambdaQuery()
                .eq(TMatchParticipant::getMatchId, circle.getId())), "入口海选撤销应保留落圈明细");
        List<TCompetitor> comps = competitorMapper.selectList(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, head.getId()));
        assertTrue(comps.stream().allMatch(c ->
                OutcomeStatusEnum.PENDING.getCode().equals(c.getOutcomeStatus()) && c.getFinalRank() == null),
            "链头撤销后选手应回退待定且清空名次");
        assertEquals(StageConstants.STAGE_DRAFT, stageMapper.selectById(head.getId()).getStatus());

        // 重开赛应成功:不再报「参赛者尚未落圈」
        stageService.startStage(head.getId());
        assertEquals(StageConstants.STAGE_GAMING, stageMapper.selectById(head.getId()).getStatus(),
            "链头撤销后应能直接重新开赛");
    }
}
