package com.dance.street.game.roster;

import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TReferee;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.TStageRosterEntry;
import com.dance.street.game.domain.TTournament;
import com.dance.street.game.domain.bo.ScoreEntryBo;
import com.dance.street.game.domain.bo.SubmitResultBo;
import com.dance.street.game.domain.bo.TStageBo;
import com.dance.street.game.domain.bo.TStageConfigBo;
import com.dance.street.game.domain.bo.TStageRosterBo;
import com.dance.street.game.domain.bo.TStageRosterGroupBo;
import com.dance.street.game.domain.bo.TStageRosterOrderBo;
import com.dance.street.game.domain.vo.RosterCandidatesVo;
import com.dance.street.game.domain.vo.TStageVo;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.stage.audition.AuditionStage;
import com.dance.street.game.common.RosterConstants;
import com.dance.street.game.common.enums.OutcomeStatusEnum;
import com.dance.street.game.mapper.TCompetitorMapper;
import com.dance.street.game.mapper.TMatchMapper;
import com.dance.street.game.mapper.TMatchRefereeMapper;
import com.dance.street.game.mapper.TMatchParticipantMapper;
import com.dance.street.game.mapper.TRefereeMapper;
import com.dance.street.game.mapper.TStageMapper;
import com.dance.street.game.mapper.TTournamentMapper;
import com.dance.street.game.stage.StageService;
import com.dance.street.game.stage.StageCheckInService;
import com.dance.street.game.match.MatchExecutionService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 新机制端到端:两圈海选(每圈 32 人、不同裁判)
 * 各圈前 8 共 16 人直入 32 强;两圈第 9-24 名共 32 人进入复活淘汰赛取 16;
 * 32 强 = 16 直入 + 16 复活,再 32→16→8→4→2→1 决出冠军。
 *
 * <p>名单流转全部走"单名单行 + 来源组":出口组(圈名次规则) → applyRoster 装配。</p>
 */
@SpringBootTest(properties = {
    "app.redis.enabled=false",
    "app.schema-init.enabled=true"
})
class RevivalFormatE2ETest {

    private static final String DB_PATH = "target/revival-e2e.db";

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

    @Autowired private TTournamentMapper tournamentMapper;
    @Autowired private TStageMapper stageMapper;
    @Autowired private TCompetitorMapper competitorMapper;
    @Autowired private TMatchMapper matchMapper;
    @Autowired private TMatchParticipantMapper participantMapper;
    @Autowired private TMatchRefereeMapper matchRefereeMapper;
    @Autowired private TRefereeMapper refereeMapper;
    @Autowired private StageService stageService;
    @Autowired private AuditionStage auditionCircleService;
    @Autowired private StageCheckInService perCompetitorCheckInService;
    @Autowired private StageRosterService rosterGroupService;
    @Autowired private StageRosterService rosterGroupStore;
    @Autowired private StageRosterService rosterEntryStore;
    @Autowired private StageRosterService rosterOverrideService;
    @Autowired private StageRosterService rosterConfirmationService;
    @Autowired private MatchExecutionService matchResultService;

    @Test
    void twoCircleAuditionWithRevivalToChampion() {
        TTournament tournament = new TTournament();
        tournament.setName("两圈海选复活赛制E2E");
        tournamentMapper.insert(tournament);
        Long tid = tournament.getId();

        // 两圈各两名裁判(不同裁判组)
        TReferee j1 = insertReferee(tid, "裁判1");
        TReferee j2 = insertReferee(tid, "裁判2");
        TReferee j3 = insertReferee(tid, "裁判3");
        TReferee j4 = insertReferee(tid, "裁判4");

        // 执行链:海选 → 复活(32→16) → 32强 → 16强 → 8强 → 半决赛 → 决赛
        TStageVo audition = createStage(tid, "海选", "AUDITION", 0L, 16L, null,
            "{\"mode\":\"AUDITION\",\"circles\":2,\"advanceCount\":16,"
                + "\"circleAdvanceCounts\":[8,8],\"maxScore\":100,"
                + "\"circleRefereeIds\":[[" + j1.getId() + "," + j2.getId() + "],["
                + j3.getId() + "," + j4.getId() + "]]}");
        TStageVo revival = createStage(tid, "复活赛", "KNOCKOUT", 32L, 16L, audition.getId(), knockoutRule(32L, 16L));
        TStageVo round32 = createStage(tid, "32强", "KNOCKOUT", 32L, 16L, revival.getId(), knockoutRule(32L, 16L));
        TStageVo round16 = createStage(tid, "16强", "KNOCKOUT", 16L, 8L, round32.getId(), knockoutRule(16L, 8L));
        TStageVo round8 = createStage(tid, "8强", "KNOCKOUT", 8L, 4L, round16.getId(), knockoutRule(8L, 4L));
        TStageVo semi = createStage(tid, "半决赛", "KNOCKOUT", 4L, 2L, round8.getId(), knockoutRule(4L, 2L));
        TStageVo finalStage = createStage(tid, "决赛", "KNOCKOUT", 2L, 1L, semi.getId(), knockoutRule(2L, 1L));

        // 名单配置(收敛模型):
        // 复活赛名单 = 海选每圈第 9-24 名(2 组) → 替换掉默认"海选晋级"
        Long revivalRosterId = rosterGroupService.listByTarget(revival.getId()).get(0).getId();
        addCircleRankGroups(revival.getId(), audition.getId(), "ANY", 9, 24); // 海选出口只按圈内名次取人(结果不限)
        removeAuditionDefaultExits(revivalRosterId, audition.getId()); // 去掉海选按圈默认出口

        // 32 强名单 = 海选每圈前 8(跨级直入,2 组) + 默认复活晋级组
        Long round32RosterId = rosterGroupService.listByTarget(round32.getId()).get(0).getId();
        addCircleRankGroups(round32.getId(), audition.getId(), "ADVANCE", 1, 8);

        // 海选:先预建两圈,再按号码取模落圈(64 人 → 每圈 32)
        auditionCircleService.ensureCircles(audition.getId());
        List<TMatch> preCircles = auditionCircleMatches(audition.getId());
        assertEquals(2, preCircles.size(), "应按配置预建 2 个空圈");
        for (int i = 1; i <= 64; i++) {
            checkInByNumber(tid, audition.getId(), preCircles, "选手" + i, i, i);
        }
        stageService.startStage(audition.getId());
        assertEquals(StageConstants.STAGE_GAMING, stageMapper.selectById(audition.getId()).getStatus());

        // 两圈各自打分(每圈两名裁判各打一轮,分数按上场顺序递减,确保圈内名次确定)
        List<TMatch> circleMatches = auditionCircleMatches(audition.getId());
        assertEquals(2, circleMatches.size());
        assertEquals("ZONE-1", circleMatches.get(0).getDisplayZone());
        assertEquals("ZONE-2", circleMatches.get(1).getDisplayZone());
        // 两圈裁判不同:每圈各绑 2 名裁判,集合不相交
        List<Long> zone1Refs = circleRefereeIds(circleMatches.get(0).getId());
        List<Long> zone2Refs = circleRefereeIds(circleMatches.get(1).getId());
        assertEquals(2, zone1Refs.size());
        assertEquals(2, zone2Refs.size());
        assertTrue(zone1Refs.stream().noneMatch(zone2Refs::contains));
        scoreAuditionCircle(circleMatches.get(0), List.of(j1.getId(), j2.getId()));
        scoreAuditionCircle(circleMatches.get(1), List.of(j3.getId(), j4.getId()));

        stageService.completeStage(audition.getId());
        assertEquals(StageConstants.STAGE_SETTLED, stageMapper.selectById(audition.getId()).getStatus());
        assertEquals(16, countOutcome(audition.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
        assertEquals(48, countOutcome(audition.getId(), OutcomeStatusEnum.ELIMINATED.getCode()));

        // 出口候选校验:复活两组各 16 人;32 强两组直入各 8 人
        RosterCandidatesVo revivalCandidates = rosterGroupService.candidates(revivalRosterId);
        assertEquals(2, revivalCandidates.getGroups().size());
        assertEquals(16, revivalCandidates.getGroups().get(0).getCompetitors().size());
        assertEquals(16, revivalCandidates.getGroups().get(1).getCompetitors().size());

        // 复活赛是海选两圈各一条出口(两条入边)→ 全进待落座区,导播拖到座位上后才能确认名单
        placeAllHolding(revival.getId());
        // 复活:装配 32 名落选者 → 单轮淘汰取 16 胜者
        assertEquals(32, rosterConfirmationService.applyRoster(revival.getId()));
        assertEquals(32, competitorCount(revival.getId()));
        runSingleRoundKnockout(revival.getId());
        assertEquals(16, countOutcome(revival.getId(), OutcomeStatusEnum.ADVANCE.getCode()));

        // 32 强名单:16 复活晋级 + 16 海选直入(每圈 8)
        RosterCandidatesVo round32Candidates = rosterGroupService.candidates(round32RosterId);
        long directCandidateCount = round32Candidates.getGroups().stream()
            .filter(g -> audition.getId().equals(g.getSourceStageId()))
            .mapToLong(g -> g.getCompetitors().size())
            .sum();
        assertEquals(3, round32Candidates.getGroups().size());
        assertEquals(16, directCandidateCount);
        // 32 强是多入口汇合(海选直入 + 复活赛):人先进待落位区,要先落位才能确认名单
        placeAllHolding(round32.getId());
        assertEquals(32, rosterConfirmationService.applyRoster(round32.getId()));
        assertEquals(32, competitorCount(round32.getId()));
        long directEntered = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, round32.getId()))
            .stream().filter(c -> audition.getId().equals(c.getSourceStageId())).count();
        long reviveEntered = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
                .eq(TCompetitor::getStageId, round32.getId()))
            .stream().filter(c -> revival.getId().equals(c.getSourceStageId())).count();
        assertEquals(16, directEntered);
        assertEquals(16, reviveEntered);

        // 一路 KO 到冠军
        runSingleRoundKnockout(round32.getId());
        assertEquals(16, countOutcome(round32.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
        applyAndRunKnockout(round16.getId());
        assertEquals(8, countOutcome(round16.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
        applyAndRunKnockout(round8.getId());
        assertEquals(4, countOutcome(round8.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
        applyAndRunKnockout(semi.getId());
        assertEquals(2, countOutcome(semi.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
        applyAndRunKnockout(finalStage.getId());
        assertEquals(1, countOutcome(finalStage.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
        assertTrue(StageConstants.STAGE_SETTLED.equals(stageMapper.selectById(finalStage.getId()).getStatus()));
    }

    /**
     * 只有卡在「晋级线」的并列才开二海;名次段边界上的并列不开赛,
     * 并列者按并列名次一起进入名次段出口(数量可能多带一个)。
     *
     * <p>赛制:单圈海选 26 人,前 8 晋级;下游"复活赛"按圈内第 9~24 名取人。
     * 第 24、25 名同分(名次段末端并列,不在晋级线上)→ 不开二海,赛段直接结算。</p>
     */
    @Test
    void rankBoundaryTieDoesNotSpawnTiebreak() {
        TTournament tournament = new TTournament();
        tournament.setName("名次段边界同分加赛");
        tournamentMapper.insert(tournament);
        Long tid = tournament.getId();
        TReferee judge = insertReferee(tid, "裁判A");

        TStageVo audition = createStage(tid, "海选", "AUDITION", 0L, 8L, null,
            "{\"mode\":\"AUDITION\",\"circles\":1,\"advanceCount\":8,\"circleAdvanceCounts\":[8],\"maxScore\":100,"
                + "\"circleRefereeIds\":[[\"" + judge.getId() + "\"]]}");
        TStageVo revival = createStage(tid, "复活赛", "KNOCKOUT", 32L, 16L, audition.getId(), knockoutRule(32L, 16L));

        // 复活赛名单 = 海选第 9~24 名(单圈:不限圈 + 圈内名次段)
        Long revivalRosterId = rosterGroupService.listByTarget(revival.getId()).get(0).getId();
        TStageRosterBo bo = new TStageRosterBo();
        bo.setSourceStageId(audition.getId());
        TStageRosterGroupBo group = new TStageRosterGroupBo();
        group.setSourceStageId(audition.getId());
        group.setResultFilter(RosterConstants.FILTER_ANY);
        group.setRankByZone(true);
        group.setRankStart(9);
        group.setRankEnd(24);
        group.setFillMode(RosterConstants.FILL_AUTO);
        group.setQuota(0);
        bo.setGroups(List.of(group));
        rosterGroupService.addGroups(revival.getId(), bo);
        removeAuditionDefaultExits(revivalRosterId, audition.getId()); // 去掉海选按圈默认出口

        // 海选:先按配置预建唯一圈,再逐个签到落圈(单圈同样是显式配置的一个圈)
        auditionCircleService.ensureCircles(audition.getId());
        List<TMatch> preCircles = auditionCircleMatches(audition.getId());
        assertEquals(1, preCircles.size(), "单圈海选应按配置预建 1 个圈");
        for (int i = 1; i <= 26; i++) {
            checkInByNumber(tid, audition.getId(), preCircles, "选手" + i, i, i);
        }
        stageService.startStage(audition.getId());
        List<TMatch> circles = auditionCircleMatches(audition.getId());
        assertEquals(1, circles.size());
        // 第 24、25 名同分:恰好横跨名次段 9~24 的末端边界
        scoreAuditionCircleWithTie(circles.get(0), judge.getId(), 24);

        // 首次结算:晋级线(第 8 名)无并列 → 直接结算,不因名次段并列开赛
        stageService.completeStage(audition.getId());
        assertEquals(StageConstants.STAGE_SETTLED, stageMapper.selectById(audition.getId()).getStatus());
        List<TMatch> tiebreaks = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, audition.getId())
            .eq(TMatch::getMatchType, StageConstants.MATCH_TYPE_TIEBREAKER));
        assertEquals(0, tiebreaks.size());

        List<TMatchParticipant> ranked = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, circles.get(0).getId())
            .isNotNull(TMatchParticipant::getCompetitorId));
        // 非晋级线的同分按号码牌定先后:第 24、25 名各自唯一(号码小的在前)
        assertEquals(1, ranked.stream().filter(p -> Long.valueOf(24L).equals(p.getRankInMatch())).count());
        assertEquals(1, ranked.stream().filter(p -> Long.valueOf(25L).equals(p.getRankInMatch())).count());
        assertEquals(16, rosterGroupService.candidates(revivalRosterId).getGroups().stream()
            .filter(g -> audition.getId().equals(g.getSourceStageId()))
            .mapToLong(g -> g.getCompetitors().size()).sum());
    }

    /** 逐裁判打分:第 position 名与第 position+1 名同分,其余按上场顺序递减 */
    private void scoreAuditionCircleWithTie(TMatch match, Long refereeId, int position) {
        ensureMatchGaming(match.getId());
        List<TMatchParticipant> parts = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, match.getId())
            .isNotNull(TMatchParticipant::getCompetitorId)
            .orderByAsc(TMatchParticipant::getDisplaySlotIndex));
        SubmitResultBo bo = new SubmitResultBo();
        bo.setMatchId(match.getId());
        bo.setRefereeId(refereeId);
        List<ScoreEntryBo> scores = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            int slot = i + 1;
            BigDecimal score = (slot == position || slot == position + 1)
                ? BigDecimal.valueOf(100 - (position - 1))
                : BigDecimal.valueOf(100 - i);
            ScoreEntryBo se = new ScoreEntryBo();
            se.setCompetitorId(parts.get(i).getCompetitorId());
            se.setScore(score);
            scores.add(se);
        }
        bo.setScores(scores);
        matchResultService.submitResult(bo);
    }

    /** 加赛场次判罚:参赛方按上场顺序递减打分(决出先后) */
    private void scoreTiebreakMatch(TMatch tiebreak, Long refereeId) {
        ensureMatchGaming(tiebreak.getId());
        List<TMatchParticipant> parts = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, tiebreak.getId())
            .isNotNull(TMatchParticipant::getCompetitorId)
            .orderByAsc(TMatchParticipant::getDisplaySlotIndex));
        SubmitResultBo bo = new SubmitResultBo();
        bo.setMatchId(tiebreak.getId());
        bo.setRefereeId(refereeId);
        List<ScoreEntryBo> scores = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            ScoreEntryBo se = new ScoreEntryBo();
            se.setCompetitorId(parts.get(i).getCompetitorId());
            se.setScore(BigDecimal.valueOf(90 - i));
            scores.add(se);
        }
        bo.setScores(scores);
        matchResultService.submitResult(bo);
    }

    /**
     * 多圈海选的"晋级线二海"端到端:一圈晋级线上并列 → 本赛段内开加赛;
     * 加赛又并列 → 再开一轮(三海);决出后各圈晋级名额精确、圈数不变。
     */
    @Test
    void multiCircleAuditionAdvanceTieSpawnsSecondAudition() {
        TTournament tournament = new TTournament();
        tournament.setName("多圈海选晋级线二海");
        tournamentMapper.insert(tournament);
        Long tid = tournament.getId();
        TReferee zone1Judge = insertReferee(tid, "圈1裁判");
        TReferee zone2Judge = insertReferee(tid, "圈2裁判");

        TStageVo audition = createStage(tid, "海选", "AUDITION", 0L, 16L, null,
            "{\"mode\":\"AUDITION\",\"circles\":2,\"advanceCount\":16,\"circleAdvanceCounts\":[8,8],"
                + "\"maxScore\":100,\"circleRefereeIds\":[[\"" + zone1Judge.getId() + "\"],[\""
                + zone2Judge.getId() + "\"]]}");
        TStageVo round32 = createStage(tid, "32强", "KNOCKOUT", 32L, 16L, audition.getId(), knockoutRule(32L, 16L));

        // 海选:先预建两圈,再按号码取模落圈(32 人 → 每圈 16)
        auditionCircleService.ensureCircles(audition.getId());
        List<TMatch> preCircles = auditionCircleMatches(audition.getId());
        assertEquals(2, preCircles.size(), "应按配置预建 2 个空圈");
        for (int i = 1; i <= 32; i++) {
            checkInByNumber(tid, audition.getId(), preCircles, "选手" + i, i, i);
        }
        stageService.startStage(audition.getId());
        List<TMatch> circles = auditionCircleMatches(audition.getId());
        assertEquals(2, circles.size());
        assertEquals("ZONE-1", circles.get(0).getDisplayZone());
        assertEquals("ZONE-2", circles.get(1).getDisplayZone());

        // 圈1 第 8、9 名同分(晋级线并列) → 二海;圈2 名次干净 → 不产生加赛
        scoreAuditionCircleWithTie(circles.get(0), zone1Judge.getId(), 8);
        scoreMatchByOrder(circles.get(1), zone2Judge.getId(), i -> BigDecimal.valueOf(100 - i));

        stageService.completeStage(audition.getId());
        assertEquals(StageConstants.STAGE_GAMING, stageMapper.selectById(audition.getId()).getStatus());
        List<TMatch> tiebreaks = tiebreakerMatches(audition.getId());
        assertEquals(1, tiebreaks.size());
        assertTrue(tiebreaks.get(0).getRemark().contains("晋级名额"));
        assertEquals("ZONE-1", tiebreaks.get(0).getDisplayZone());
        // 明确晋级者 7(圈1)+ 8(圈2);并列两人保持待定
        assertEquals(15, countOutcome(audition.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
        assertEquals(2, countOutcome(audition.getId(), OutcomeStatusEnum.PENDING.getCode()));

        // 二海又同分:加赛不自动结算,由导播台点「完成赛段」触发再开一轮(三海),
        // 验证"同一边界最多 4 轮"的计数没被误拦
        scoreMatchByOrder(tiebreaks.get(0), zone1Judge.getId(), i -> BigDecimal.valueOf(80));
        assertEquals(StageConstants.MATCH_GAMING, matchMapper.selectById(tiebreaks.get(0).getId()).getStatus(),
            "加赛判完最后一人不得自动结算");
        assertTrue(stageService.completeStage(audition.getId()).getTiebreaker(),
            "二海再次同分:点完成赛段应生成三海并标记需要加赛");
        List<TMatch> chain = tiebreakerMatches(audition.getId());
        assertEquals(2, chain.size());
        assertEquals("ZONE-1", chain.get(1).getDisplayZone());
        assertEquals(StageConstants.MATCH_SETTLED, matchMapper.selectById(chain.get(0).getId()).getStatus());
        assertEquals(StageConstants.STAGE_GAMING, stageMapper.selectById(audition.getId()).getStatus());

        // 三海分出胜负 → 赛段可结算:圈1 恰好 8 人晋级,全场 16 人
        scoreMatchByOrder(chain.get(1), zone1Judge.getId(), i -> BigDecimal.valueOf(90 - i));
        stageService.completeStage(audition.getId());
        assertEquals(StageConstants.STAGE_SETTLED, stageMapper.selectById(audition.getId()).getStatus());
        assertEquals(16, countOutcome(audition.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
        assertEquals(0, countOutcome(audition.getId(), OutcomeStatusEnum.PENDING.getCode()));
        // 加赛场次不计入圈:正式圈场次仍为 2
        assertEquals(2, circleOnlyMatches(audition.getId()).size());

        // 下游名单按晋级取人:16 人(每圈 8)
        Long round32RosterId = rosterGroupService.listByTarget(round32.getId()).get(0).getId();
        assertEquals(16, rosterGroupService.candidates(round32RosterId).getGroups().stream()
            .filter(g -> audition.getId().equals(g.getSourceStageId()))
            .mapToLong(g -> g.getCompetitors().size()).sum());
    }

    /**
     * 级联加赛必须守住本圈剩余名额:二海先决出 1 人、剩 2 人再进三海时,三海不能因为
     * "二海晋级者被重复算进名额"而判成名额已满(否则本圈少一个晋级者,下游少一个人)。
     *
     * <p>回归:加赛结算会把结果同步回该选手的原始圈行,晋级人数统计若按"行"计数,
     * 同一名晋级者会被数两次;这里按"人"去重后才与名额对得上。</p>
     */
    @Test
    void cascadeTiebreakerKeepsRemainingQuota() {
        TTournament tournament = new TTournament();
        tournament.setName("级联加赛名额");
        tournamentMapper.insert(tournament);
        Long tid = tournament.getId();
        TReferee judge = insertReferee(tid, "圈1裁判");

        // 单圈 6 人取 3
        TStageVo audition = createStage(tid, "海选", "AUDITION", 0L, 3L, null,
            "{\"mode\":\"AUDITION\",\"circles\":1,\"advanceCount\":3,\"maxScore\":100,"
                + "\"circleAdvanceCounts\":[3],\"circleRefereeIds\":[[" + judge.getId() + "]]}");
        auditionCircleService.ensureCircles(audition.getId());
        List<TMatch> circles = auditionCircleMatches(audition.getId());
        assertEquals(1, circles.size());
        for (int i = 1; i <= 6; i++) {
            checkInByNumber(tid, audition.getId(), circles, "选手" + i, i, i);
        }
        stageService.startStage(audition.getId());

        // 圈内:A=10、B/C/D=8 并列横跨晋级线、E/F=1 → A 晋级,三人进二海
        BigDecimal[] circleScores = {new BigDecimal("10"), new BigDecimal("8"), new BigDecimal("8"),
            new BigDecimal("8"), new BigDecimal("1"), new BigDecimal("1")};
        scoreMatchByOrder(circles.get(0), judge.getId(), i -> circleScores[i]);
        stageService.completeStage(audition.getId());
        List<TMatch> tiebreaks = tiebreakerMatches(audition.getId());
        assertEquals(1, tiebreaks.size(), "晋级线并列应开二海");
        assertEquals(1, countOutcome(audition.getId(), OutcomeStatusEnum.ADVANCE.getCode()),
            "明确晋级者先落库");

        // 二海:B 第一直接晋级,C/D 再次并列 → 三海
        BigDecimal[] tiebreakScores = {new BigDecimal("8"), new BigDecimal("7"), new BigDecimal("7")};
        scoreMatchByOrder(tiebreaks.get(0), judge.getId(), i -> tiebreakScores[i]);
        assertTrue(stageService.completeStage(audition.getId()).getTiebreaker(),
            "二海再次并列:点完成赛段应开三海");
        List<TMatch> chain = tiebreakerMatches(audition.getId());
        assertEquals(2, chain.size(), "二海再次并列应开三海");

        // 三海分出胜负:本圈第 3 个名额应落在三海胜者身上
        scoreMatchByOrder(chain.get(1), judge.getId(), i -> BigDecimal.valueOf(9 - i));
        stageService.completeStage(audition.getId());

        assertEquals(StageConstants.STAGE_SETTLED, stageMapper.selectById(audition.getId()).getStatus());
        assertEquals(3, countOutcome(audition.getId(), OutcomeStatusEnum.ADVANCE.getCode()),
            "本圈 3 个名额必须落满(A + 二海胜者 + 三海胜者)");
    }

    /**
     * 单圈加圈:单圈只是"只有一个圈",与多圈共用同一套圈编号与圈集合。
     *
     * <p>回归:单圈场次曾单独命名为 CENTER,而多圈口径的"圈集合"只认 ZONE-* 场次;
     * 于是加第 2 圈时原圈掉出圈集合、补圈又从第 1 个补起,凭空多出一个空的 ZONE-1——
     * 真正新加的 ZONE-2 拿到 0 个晋级名额(该圈全员淘汰),每圈裁判绑定还会被清空。</p>
     */
    @Test
    void growingSingleCircleToTwoKeepsCirclesQuotaAndReferees() {
        TTournament tournament = new TTournament();
        tournament.setName("单圈加圈");
        tournamentMapper.insert(tournament);
        Long tid = tournament.getId();
        TReferee zone1Judge = insertReferee(tid, "圈1裁判");
        TReferee zone2Judge = insertReferee(tid, "圈2裁判");

        // 1) 先按单圈配置建段(前端"新增第 1 圈":circles=1、该圈 2 个名额、1 名裁判)
        TStageVo audition = createStage(tid, "海选", "AUDITION", 0L, 4L, null,
            "{\"mode\":\"AUDITION\",\"circles\":1,\"advanceCount\":4,\"maxScore\":100,"
                + "\"circleAdvanceCounts\":[2],\"circleRefereeIds\":[[\"" + zone1Judge.getId() + "\"]]}");
        auditionCircleService.ensureCircles(audition.getId());
        assertEquals(List.of("ZONE-1"), circleZonesOf(audition.getId()),
            "单圈就是第 1 圈,ZONE-1");

        // 2) 再加第 2 圈(前端 confirmAddCircle:circles=2、每圈 2 个名额、每圈一名裁判)
        TStageConfigBo cfg = new TStageConfigBo();
        cfg.setId(audition.getId());
        cfg.setRuleConfig("{\"mode\":\"AUDITION\",\"circles\":2,\"advanceCount\":4,\"maxScore\":100,"
            + "\"circleAdvanceCounts\":[2,2],\"circleRefereeIds\":[[\"" + zone1Judge.getId() + "\"],[\""
            + zone2Judge.getId() + "\"]]}");
        stageService.updateConfig(cfg);
        auditionCircleService.ensureCircles(audition.getId());

        assertEquals(List.of("ZONE-1", "ZONE-2"), circleZonesOf(audition.getId()),
            "加圈后应恰好是两个圈,不能出现幻影圈");
        List<TMatch> circles = circleOnlyMatches(audition.getId());
        assertEquals(2, circles.size());
        assertEquals(List.of(zone1Judge.getId()), circleRefereeIds(circles.get(0).getId()),
            "第 1 圈裁判按配置绑定");
        assertEquals(List.of(zone2Judge.getId()), circleRefereeIds(circles.get(1).getId()),
            "第 2 圈裁判按配置绑定");

        // 3) 每圈 4 人跑完整流转:两圈各取 2 人晋级
        for (int i = 1; i <= 8; i++) {
            checkInByNumber(tid, audition.getId(), circles, "选手" + i, i, i);
        }
        stageService.startStage(audition.getId());
        scoreMatchByOrder(circles.get(0), zone1Judge.getId(), i -> BigDecimal.valueOf(100 - i));
        scoreMatchByOrder(circles.get(1), zone2Judge.getId(), i -> BigDecimal.valueOf(100 - i));
        stageService.completeStage(audition.getId());

        assertEquals(StageConstants.STAGE_SETTLED, stageMapper.selectById(audition.getId()).getStatus());
        assertEquals(4, countOutcome(audition.getId(), OutcomeStatusEnum.ADVANCE.getCode()),
            "两圈各 2 个名额必须落满");
        for (TMatch circle : circles) {
            long advancers = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
                    .eq(TMatchParticipant::getMatchId, circle.getId())
                    .eq(TMatchParticipant::getOutcomeStatus, OutcomeStatusEnum.ADVANCE.getCode()))
                .stream().map(TMatchParticipant::getCompetitorId).distinct().count();
            assertEquals(2, advancers, circle.getDisplayZone() + " 应有 2 人晋级");
        }
    }

    /** 正式圈的分区名(按展示序) */
    private List<String> circleZonesOf(Long stageId) {
        return circleOnlyMatches(stageId).stream().map(TMatch::getDisplayZone).toList();
    }

    /** 按上场顺序逐裁判打分(scoreFn 决定每人分数) */
    private void scoreMatchByOrder(TMatch match, Long refereeId, java.util.function.IntFunction<BigDecimal> scoreFn) {
        ensureMatchGaming(match.getId());
        List<TMatchParticipant> parts = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, match.getId())
            .isNotNull(TMatchParticipant::getCompetitorId)
            .orderByAsc(TMatchParticipant::getDisplaySlotIndex));
        SubmitResultBo bo = new SubmitResultBo();
        bo.setMatchId(match.getId());
        bo.setRefereeId(refereeId);
        List<ScoreEntryBo> scores = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            ScoreEntryBo se = new ScoreEntryBo();
            se.setCompetitorId(parts.get(i).getCompetitorId());
            se.setScore(scoreFn.apply(i));
            scores.add(se);
        }
        bo.setScores(scores);
        matchResultService.submitResult(bo);
    }

    /** 本赛段的同分加赛场次(按创建顺序) */
    private List<TMatch> tiebreakerMatches(Long stageId) {
        return matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .eq(TMatch::getMatchType, StageConstants.MATCH_TYPE_TIEBREAKER)
            .orderByAsc(TMatch::getDisplayRow)
            .orderByAsc(TMatch::getId));
    }

    /** 正式圈场次(排除同分加赛) */
    private List<TMatch> circleOnlyMatches(Long stageId) {
        return matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
                .eq(TMatch::getStageId, stageId))
            .stream()
            .filter(m -> !StageConstants.MATCH_TYPE_TIEBREAKER.equals(m.getMatchType()))
            .toList();
    }

    // ---- 工具方法 ----

    private TStageVo createStage(Long tid, String name, String mode, Long start, Long end, Long afterStageId, String rule) {
        TStageBo bo = baseStage(tid, name, mode, start, end, afterStageId);
        bo.setRuleConfig(rule);
        TStageVo vo = stageService.insertByBo(bo);
        return vo;
    }

    private TStageBo baseStage(Long tid, String name, String mode, Long start, Long end, Long afterStageId) {
        TStageBo bo = new TStageBo();
        bo.setTournamentId(tid);
        bo.setName(name);
        bo.setStageMode(mode);
        bo.setStatus(StageConstants.STAGE_DRAFT);
        bo.setTeamCountStart(start);
        bo.setTeamCountEnd(end);
        bo.setAfterStageId(afterStageId);
        bo.setIsInitialized(0L);
        return bo;
    }

    private String knockoutRule(Long teams, Long advance) {
        return "{\"mode\":\"KNOCKOUT\",\"knockout\":{\"teamsCount\":" + teams
            + ",\"advanceCount\":" + advance + ",\"format\":\"BO1\",\"pairingMode\":\"SEQUENTIAL\"},"
            + "\"scoring\":{\"matchMode\":\"STANDARD\"}}";
    }

    private TReferee insertReferee(Long tid, String name) {
        TReferee r = new TReferee();
        r.setTournamentId(tid);
        r.setName(name);
        refereeMapper.insert(r);
        return r;
    }

    /** 向目标赛段名单追加"每圈名次区间"两组来源(圈1/圈2),组内 fill=AUTO */
    private void addCircleRankGroups(Long targetStageId, Long sourceStageId, String resultFilter, int rankStart, int rankEnd) {
        com.dance.street.game.domain.bo.TStageRosterGroupBo g1 = new com.dance.street.game.domain.bo.TStageRosterGroupBo();
        g1.setSourceStageId(sourceStageId);
        g1.setResultFilter(resultFilter);
        g1.setZone("ZONE-1");
        g1.setRankStart(rankStart);
        g1.setRankEnd(rankEnd);
        g1.setRankByZone(true);
        g1.setFillMode(RosterConstants.FILL_AUTO);
        g1.setQuota(0);
        com.dance.street.game.domain.bo.TStageRosterGroupBo g2 = new com.dance.street.game.domain.bo.TStageRosterGroupBo();
        g2.setSourceStageId(sourceStageId);
        g2.setResultFilter(resultFilter);
        g2.setZone("ZONE-2");
        g2.setRankStart(rankStart);
        g2.setRankEnd(rankEnd);
        g2.setRankByZone(true);
        g2.setFillMode(RosterConstants.FILL_AUTO);
        g2.setQuota(0);
        com.dance.street.game.domain.bo.TStageRosterBo bo = new com.dance.street.game.domain.bo.TStageRosterBo();
        bo.setSourceStageId(sourceStageId);
        bo.setResultFilter(resultFilter);
        bo.setFillMode(RosterConstants.FILL_AUTO);
        bo.setGroups(List.of(g1, g2));
        rosterGroupService.addGroups(targetStageId, bo);
    }

    private void insertPending(Long tid, Long stageId, String name, String number, int seed) {
        TCompetitor c = new TCompetitor();
        c.setTournamentId(tid);
        c.setStageId(stageId);
        c.setType(0L);
        c.setName(name);
        c.setNumber(number);
        c.setSeedRank((long) seed);
        c.setOutcomeStatus(OutcomeStatusEnum.PENDING.getCode());
        competitorMapper.insert(c);
    }

    /**
     * 签到并落圈:圈结构须已预建,按号码取模决定圈位
     * (与前端 circleIndexOfNumber 的「第 N 号 → 第 ((N-1) mod 圈数)+1 圈」一致)。
     */
    private void checkInByNumber(Long tid, Long stageId, List<TMatch> circles,
                                 String name, int number, int seed) {
        TCompetitor c = new TCompetitor();
        c.setTournamentId(tid);
        c.setStageId(stageId);
        c.setType(0L);
        c.setName(name);
        c.setNumber(String.valueOf(number));
        c.setSeedRank((long) seed);
        c.setOutcomeStatus(OutcomeStatusEnum.PENDING.getCode());
        competitorMapper.insert(c);
        int idx = Math.floorMod(number - 1, circles.size());
        perCompetitorCheckInService.appendStageCompetitor(stageId, c.getId(), circles.get(idx).getId());
    }

    private List<TMatch> auditionCircleMatches(Long stageId) {
        return matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .orderByAsc(TMatch::getDisplayRow)
            .orderByAsc(TMatch::getId));
    }

    private List<Long> circleRefereeIds(Long matchId) {
        return matchRefereeMapper.selectList(Wrappers.<com.dance.street.game.domain.TMatchReferee>lambdaQuery()
                .eq(com.dance.street.game.domain.TMatchReferee::getMatchId, matchId))
            .stream()
            .map(com.dance.street.game.domain.TMatchReferee::getRefereeId)
            .toList();
    }

    /** 给一个圈的场次逐裁判打分:分数 100,99,…(上场顺序递减,圈内名次确定) */
    private void scoreAuditionCircle(TMatch match, List<Long> refereeIds) {
        ensureMatchGaming(match.getId());
        List<TMatchParticipant> parts = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, match.getId())
            .isNotNull(TMatchParticipant::getCompetitorId)
            .orderByAsc(TMatchParticipant::getDisplaySlotIndex));
        assertEquals(32, parts.size());
        for (Long refereeId : refereeIds) {
            SubmitResultBo bo = new SubmitResultBo();
            bo.setMatchId(match.getId());
            bo.setRefereeId(refereeId);
            List<ScoreEntryBo> scores = new ArrayList<>();
            for (int i = 0; i < parts.size(); i++) {
                ScoreEntryBo se = new ScoreEntryBo();
                se.setCompetitorId(parts.get(i).getCompetitorId());
                se.setScore(BigDecimal.valueOf(100 - i));
                scores.add(se);
            }
            bo.setScores(scores);
            matchResultService.submitResult(bo);
        }
    }

    private void ensureMatchGaming(Long matchId) {
        TMatch m = matchMapper.selectById(matchId);
        if (m != null && !StageConstants.MATCH_GAMING.equals(m.getStatus())) {
            matchResultService.startMatch(matchId);
        }
    }

    /** 单轮淘汰赛:启动全部场次 → 依序判定(每场前位胜) → 完成赛段 */
    private void runSingleRoundKnockout(Long stageId) {
        stageService.startStage(stageId);
        List<TMatch> matches = matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .orderByAsc(TMatch::getDisplayRow)
            .orderByAsc(TMatch::getId));
        assertTrue(matches.size() > 0);
        for (TMatch m : matches) {
            finishSingleMatch(m.getId());
        }
        stageService.completeStage(stageId);
        assertEquals(StageConstants.STAGE_SETTLED, stageMapper.selectById(stageId).getStatus());
    }

    /** 上一赛段结算后:名单装配(CONFIRMED) → 单轮淘汰 → 完成 */
    private void applyAndRunKnockout(Long stageId) {
        rosterConfirmationService.applyRoster(stageId);
        runSingleRoundKnockout(stageId);
    }

    private void finishSingleMatch(Long matchId) {
        matchResultService.startMatch(matchId);
        List<TMatchParticipant> parts = participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, matchId)
            .isNotNull(TMatchParticipant::getCompetitorId)
            .orderByAsc(TMatchParticipant::getDisplaySlotIndex));
        assertTrue(parts.size() >= 2);
        SubmitResultBo bo = new SubmitResultBo();
        bo.setMatchId(matchId);
        bo.setRefereeId(null);
        Map<Long, String> outcomes = new java.util.HashMap<>();
        for (int i = 0; i < parts.size(); i++) {
            outcomes.put(parts.get(i).getCompetitorId(), i == 0 ? "WIN" : "LOSS");
        }
        bo.setOutcomes(outcomes);
        matchResultService.submitResult(bo);
    }

    private long competitorCount(Long stageId) {
        return competitorMapper.selectCount(Wrappers.<TCompetitor>lambdaQuery()
            .eq(TCompetitor::getStageId, stageId));
    }

    private long countOutcome(Long stageId, String outcome) {
        return competitorMapper.selectCount(Wrappers.<TCompetitor>lambdaQuery()
            .eq(TCompetitor::getStageId, stageId)
            .eq(TCompetitor::getOutcomeStatus, outcome));
    }

    /** 去掉海选来源的"按圈默认出口"(rankStart=1 的那几条固定边) */
    private void removeAuditionDefaultExits(Long targetStageId, Long sourceStageId) {
        for (TStageRosterGroupBo g : rosterGroupStore.groupsOfStage(targetStageId)) {
            if (sourceStageId.equals(g.getSourceStageId())
                && Integer.valueOf(1).equals(g.getRankStart())) {
                rosterGroupService.removeGroup(targetStageId, g.getId());
            }
        }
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
}
