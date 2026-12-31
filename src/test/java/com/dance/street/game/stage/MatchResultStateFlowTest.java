package com.dance.street.game.stage;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TMatchRound;
import com.dance.street.game.domain.TReferee;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.TTournament;
import com.dance.street.game.domain.bo.StageRefereeBo;
import com.dance.street.game.domain.bo.SubmitResultBo;
import com.dance.street.game.domain.bo.ScoreEntryBo;
import com.dance.street.game.domain.bo.TStageBo;
import com.dance.street.game.domain.bo.TStageConfigBo;
import com.dance.street.game.domain.vo.MatchResultVo;
import com.dance.street.game.domain.vo.TStageVo;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.common.enums.OutcomeStatusEnum;
import com.dance.street.game.mapper.TCompetitorMapper;
import com.dance.street.game.mapper.TMatchMapper;
import com.dance.street.game.mapper.TMatchParticipantMapper;
import com.dance.street.game.mapper.TMatchRoundMapper;
import com.dance.street.game.mapper.TRefereeMapper;
import com.dance.street.game.mapper.TStageMapper;
import com.dance.street.game.mapper.TTournamentMapper;
import com.dance.street.game.service.ITRefereeStageService;
import com.dance.street.game.stage.StageService;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 场次结果链路的三个动作此前完全没有测试覆盖:
 * <ul>
 *   <li>多裁判投票聚合(aggregateRefereeVotes):全员判完才结算、票数持平判平;</li>
 *   <li>公布结果(publishResult):MANUAL 模式下裁判判完先暂存,由导播台确认后生效;</li>
 *   <li>回退(resetMatch / cancelStartMatch / clearMatchState):清分、清下游占位、状态回退。</li>
 * </ul>
 */
@SpringBootTest(properties = {
    "app.redis.enabled=false",
    "app.schema-init.enabled=true"
})
class MatchResultStateFlowTest {

    private static final String DB_PATH = "target/match-result-state-flow.db";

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
    private TMatchMapper matchMapper;
    @Autowired
    private TMatchParticipantMapper participantMapper;
    @Autowired
    private TMatchRoundMapper matchRoundMapper;
    @Autowired
    private TCompetitorMapper competitorMapper;
    @Autowired
    private TRefereeMapper refereeMapper;
    @Autowired
    private com.dance.street.game.mapper.TRoundScoreMapper roundScoreMapper;
    @Autowired
    private StageService stageService;
    @Autowired
    private MatchExecutionService matchResultService;
    @Autowired
    private ITRefereeStageService refereeStageService;

    // ------------------------------------------------------------------
    // 构造
    // ------------------------------------------------------------------

    private Long newTournament(String name) {
        TTournament t = new TTournament();
        t.setName(name);
        tournamentMapper.insert(t);
        return t.getId();
    }

    private TStageVo newKnockoutStage(Long tid, String name, int teams, int advance,
                                      boolean thirdPlace, String publishMode) {
        return newKnockoutStage(tid, name, teams, advance, thirdPlace, publishMode, "BO1");
    }

    private TStageVo newKnockoutStage(Long tid, String name, int teams, int advance,
                                      boolean thirdPlace, String publishMode, String format) {
        TStageBo bo = new TStageBo();
        bo.setTournamentId(tid);
        bo.setName(name);
        bo.setStageMode("KNOCKOUT");
        bo.setStatus(StageConstants.STAGE_DRAFT);
        bo.setTeamCountStart((long) teams);
        bo.setTeamCountEnd((long) advance);
        bo.setIsInitialized(0L);
        String third = thirdPlace ? ",\"thirdPlaceMatch\":true" : "";
        String publish = publishMode == null ? "" : ",\"publishMode\":\"" + publishMode + "\"";
        bo.setRuleConfig("{\"mode\":\"KNOCKOUT\",\"format\":\"" + format + "\",\"knockout\":{\"teamsCount\":" + teams
            + ",\"advanceCount\":" + advance + ",\"pairingMode\":\"SEED\""
            + third + publish + "},\"scoring\":{\"matchMode\":\"STANDARD\"}}");
        return stageService.insertByBo(bo);
    }

    /** 建裁判并分配到赛段(多裁判投票按赛段裁判数判定"是否判完") */
    private Long assignReferee(Long tid, Long stageId, String name) {
        TReferee r = new TReferee();
        r.setTournamentId(tid);
        r.setName(name);
        refereeMapper.insert(r);
        StageRefereeBo bo = new StageRefereeBo();
        bo.setStageId(stageId);
        bo.setTournamentId(tid);
        bo.setRefereeIds(List.of(r.getId()));
        refereeStageService.assignReferees(bo);
        return r.getId();
    }

    /** 追加一名裁判(保留已有分配) */
    private Long addReferee(Long tid, Long stageId, String name, Long existing) {
        TReferee r = new TReferee();
        r.setTournamentId(tid);
        r.setName(name);
        refereeMapper.insert(r);
        StageRefereeBo bo = new StageRefereeBo();
        bo.setStageId(stageId);
        bo.setTournamentId(tid);
        bo.setRefereeIds(List.of(existing, r.getId()));
        refereeStageService.assignReferees(bo);
        return r.getId();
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

    private List<TMatch> matchesOf(Long stageId) {
        return matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .orderByAsc(TMatch::getDisplayRow)
            .orderByAsc(TMatch::getDisplayCol)
            .orderByAsc(TMatch::getId));
    }

    private List<TMatchParticipant> realParticipants(Long matchId) {
        return participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, matchId)
            .isNotNull(TMatchParticipant::getCompetitorId)
            .orderByAsc(TMatchParticipant::getDisplaySlotIndex));
    }

    private long countOutcome(Long stageId, String outcome) {
        return competitorMapper.selectCount(Wrappers.<TCompetitor>lambdaQuery()
            .eq(TCompetitor::getStageId, stageId)
            .eq(TCompetitor::getOutcomeStatus, outcome));
    }

    private int roundCount(Long matchId) {
        return matchRoundMapper.selectList(Wrappers.<TMatchRound>lambdaQuery()
            .eq(TMatchRound::getMatchId, matchId)).size();
    }

    private String roundStatus(Long matchId, long roundSequence) {
        TMatchRound round = matchRoundMapper.selectOne(Wrappers.<TMatchRound>lambdaQuery()
            .eq(TMatchRound::getMatchId, matchId)
            .eq(TMatchRound::getRoundSequence, roundSequence));
        return round == null ? null : round.getStatus();
    }

    /** 本场已落库的打分明细条数(含投票行) */
    private long scoreRows(Long matchId) {
        List<Long> roundIds = matchRoundMapper.selectList(Wrappers.<TMatchRound>lambdaQuery()
                .eq(TMatchRound::getMatchId, matchId).select(TMatchRound::getId))
            .stream().map(TMatchRound::getId).toList();
        if (roundIds.isEmpty()) {
            return 0;
        }
        return roundScoreMapper.selectCount(Wrappers.<com.dance.street.game.domain.TRoundScore>lambdaQuery()
            .in(com.dance.street.game.domain.TRoundScore::getRoundId, roundIds));
    }

    /** 某裁判投票:leftWin=true 表示左方胜 */
    private void vote(Long matchId, Long refereeId, boolean leftWin) {
        List<TMatchParticipant> parts = realParticipants(matchId);
        SubmitResultBo bo = new SubmitResultBo();
        bo.setMatchId(matchId);
        bo.setRefereeId(refereeId);
        Map<Long, String> outcomes = new HashMap<>();
        outcomes.put(parts.get(0).getCompetitorId(), leftWin ? "WIN" : "LOSS");
        outcomes.put(parts.get(1).getCompetitorId(), leftWin ? "LOSS" : "WIN");
        bo.setOutcomes(outcomes);
        matchResultService.submitResult(bo);
    }

    /** 某裁判投平 */
    private void voteDraw(Long matchId, Long refereeId) {
        List<TMatchParticipant> parts = realParticipants(matchId);
        SubmitResultBo bo = new SubmitResultBo();
        bo.setMatchId(matchId);
        bo.setRefereeId(refereeId);
        Map<Long, String> outcomes = new HashMap<>();
        parts.forEach(p -> outcomes.put(p.getCompetitorId(), "DRAW"));
        bo.setOutcomes(outcomes);
        matchResultService.submitResult(bo);
    }

    /** 导播台直接判定(无裁判):按槽位顺序前者胜 */
    private void finishByDirector(Long matchId) {
        matchResultService.startMatch(matchId);
        List<TMatchParticipant> parts = realParticipants(matchId);
        SubmitResultBo bo = new SubmitResultBo();
        bo.setMatchId(matchId);
        Map<Long, String> outcomes = new HashMap<>();
        for (int i = 0; i < parts.size(); i++) {
            outcomes.put(parts.get(i).getCompetitorId(), i == 0 ? "WIN" : "LOSS");
        }
        bo.setOutcomes(outcomes);
        matchResultService.submitResult(bo);
    }

    /** 导播台判某局胜负(不负责开始场次,用于已在进行中的 BO 场次接着判) */
    private void directorJudgeGame(Long matchId, boolean leftWin) {
        List<TMatchParticipant> parts = realParticipants(matchId);
        SubmitResultBo bo = new SubmitResultBo();
        bo.setMatchId(matchId);
        Map<Long, String> outcomes = new HashMap<>();
        outcomes.put(parts.get(0).getCompetitorId(), leftWin ? "WIN" : "LOSS");
        outcomes.put(parts.get(1).getCompetitorId(), leftWin ? "LOSS" : "WIN");
        bo.setOutcomes(outcomes);
        matchResultService.submitResult(bo);
    }

    // ------------------------------------------------------------------
    // 用例
    // ------------------------------------------------------------------

    /** 多裁判投票:未判完只累计不结算;全员判完才按票数结算。 */
    @Test
    void refereeVotesWaitForAllThenSettle() {
        Long tid = newTournament("多裁判投票");
        TStageVo stage = newKnockoutStage(tid, "决赛", 2, 1, false, null);
        insertPending(tid, stage.getId(), "选手A", "1", 1);
        insertPending(tid, stage.getId(), "选手B", "2", 2);
        Long j1 = assignReferee(tid, stage.getId(), "裁判1");
        Long j2 = addReferee(tid, stage.getId(), "裁判2", j1);

        stageService.startStage(stage.getId());
        TMatch match = matchesOf(stage.getId()).get(0);
        matchResultService.startMatch(match.getId());

        vote(match.getId(), j1, true);
        assertEquals(StageConstants.MATCH_GAMING, matchMapper.selectById(match.getId()).getStatus(),
            "只判了一半时不应结算");
        assertEquals(2, scoreRows(match.getId()), "投票按 WIN=1 / LOSS=0 各记一行");
        assertEquals(0, countOutcome(stage.getId(), OutcomeStatusEnum.ADVANCE.getCode()),
            "未结算时不应有人晋级");

        vote(match.getId(), j2, true);
        assertEquals(StageConstants.MATCH_SETTLED, matchMapper.selectById(match.getId()).getStatus(),
            "全员判完后应立即结算");
        assertEquals(1, countOutcome(stage.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
        assertEquals(1, countOutcome(stage.getId(), OutcomeStatusEnum.ELIMINATED.getCode()));
    }

    /** 裁判意见左右各一 → 票数持平 → 判定平局并加赛一轮。 */
    @Test
    void splitRefereeVotesBecomeDrawAndReplay() {
        Long tid = newTournament("裁判意见持平");
        TStageVo stage = newKnockoutStage(tid, "决赛", 2, 1, false, null);
        insertPending(tid, stage.getId(), "选手A", "1", 1);
        insertPending(tid, stage.getId(), "选手B", "2", 2);
        Long j1 = assignReferee(tid, stage.getId(), "裁判1");
        Long j2 = addReferee(tid, stage.getId(), "裁判2", j1);

        stageService.startStage(stage.getId());
        TMatch match = matchesOf(stage.getId()).get(0);
        matchResultService.startMatch(match.getId());

        vote(match.getId(), j1, true);
        vote(match.getId(), j2, false);

        assertEquals(StageConstants.MATCH_GAMING, matchMapper.selectById(match.getId()).getStatus(),
            "票数持平按平局处理,场次保持进行中等待加赛");
        assertEquals(2, roundCount(match.getId()), "平局应自动新增加赛轮");
        assertEquals(0, countOutcome(stage.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
    }

    /** 全员判平 → 同样进入平局加赛,不产生正式结果。 */
    @Test
    void allRefereeDrawsBecomeReplay() {
        Long tid = newTournament("全员判平");
        TStageVo stage = newKnockoutStage(tid, "决赛", 2, 1, false, null);
        insertPending(tid, stage.getId(), "选手A", "1", 1);
        insertPending(tid, stage.getId(), "选手B", "2", 2);
        Long j1 = assignReferee(tid, stage.getId(), "裁判1");
        Long j2 = addReferee(tid, stage.getId(), "裁判2", j1);

        stageService.startStage(stage.getId());
        TMatch match = matchesOf(stage.getId()).get(0);
        matchResultService.startMatch(match.getId());

        voteDraw(match.getId(), j1);
        voteDraw(match.getId(), j2);

        assertEquals(2, roundCount(match.getId()), "全员判平应进入加赛轮");
        assertEquals(StageConstants.MATCH_GAMING, matchMapper.selectById(match.getId()).getStatus());
        assertEquals(0, countOutcome(stage.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
    }

    /** MANUAL 公布模式:裁判判完只暂存结果,导播台点「公布」才落结果。 */
    @Test
    void manualPublishModeStoresThenPublishes() {
        Long tid = newTournament("手动公布结果");
        TStageVo stage = newKnockoutStage(tid, "决赛", 2, 1, false, "MANUAL");
        insertPending(tid, stage.getId(), "选手A", "1", 1);
        insertPending(tid, stage.getId(), "选手B", "2", 2);
        Long j1 = assignReferee(tid, stage.getId(), "裁判1");

        stageService.startStage(stage.getId());
        TMatch match = matchesOf(stage.getId()).get(0);
        matchResultService.startMatch(match.getId());
        vote(match.getId(), j1, true);

        TMatch afterVote = matchMapper.selectById(match.getId());
        assertEquals(StageConstants.MATCH_GAMING, afterVote.getStatus(),
            "MANUAL 模式判完不立即结束场次");
        assertNotNull(afterVote.getResultJson(), "应暂存待公布结果");
        assertEquals(0, countOutcome(stage.getId(), OutcomeStatusEnum.ADVANCE.getCode()),
            "公布前不应产生晋级");

        MatchResultVo vo = matchResultService.publishResult(match.getId());
        assertNotNull(vo);
        assertEquals(StageConstants.MATCH_SETTLED, matchMapper.selectById(match.getId()).getStatus(),
            "公布后场次结束");
        assertNull(matchMapper.selectById(match.getId()).getResultJson(), "公布后应清空暂存结果");
        assertEquals(1, countOutcome(stage.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
        assertEquals(1, countOutcome(stage.getId(), OutcomeStatusEnum.ELIMINATED.getCode()));

        assertThrows(ServiceException.class, () -> matchResultService.publishResult(match.getId()),
            "已结束的场次不可再公布");
    }

    /** 暂无待公布结果时点「公布」应给出明确提示,而不是静默失败。 */
    @Test
    void switchKnockoutPublishModeDuringLiveMatch() {
        Long tid = newTournament("开赛后切换判罚方式");
        Long sid = newKnockoutStage(tid, "决赛", 2, 1, false, "AUTO").getId();
        insertPending(tid, sid, "甲", "1", 1);
        insertPending(tid, sid, "乙", "2", 2);
        Long referee = assignReferee(tid, sid, "裁判");
        stageService.startStage(sid);
        Long mid = matchesOf(sid).get(0).getId();
        matchResultService.startMatch(mid);
        for (String mode : List.of("DIRECTOR", "MANUAL", "AUTO")) {
            var patch = new TStageConfigBo();
            patch.setId(sid);
            patch.setStageMode("KNOCKOUT");
            var rule = com.dance.street.game.common.SnowflakeJson.mapper()
                .readTree(stageMapper.selectById(sid).getRuleConfig());
            ((tools.jackson.databind.node.ObjectNode) rule.get("knockout")).put("publishMode", mode);
            patch.setRuleConfig(rule.toString());
            stageService.updateConfig(patch);
            if ("DIRECTOR".equals(mode)) {
                assertThrows(ServiceException.class, () -> vote(mid, referee, true));
            } else if ("MANUAL".equals(mode)) {
                vote(mid, referee, true);
                assertNotNull(matchMapper.selectById(mid).getResultJson());
            }
        }
        assertEquals(StageConstants.MATCH_GAMING, matchMapper.selectById(mid).getStatus());
        matchResultService.publishResult(mid);
        assertEquals(StageConstants.MATCH_SETTLED, matchMapper.selectById(mid).getStatus());
    }

    @Test
    void publishWithoutPendingResultIsRejected() {
        Long tid = newTournament("无待公布结果");
        TStageVo stage = newKnockoutStage(tid, "决赛", 2, 1, false, "MANUAL");
        insertPending(tid, stage.getId(), "选手A", "1", 1);
        insertPending(tid, stage.getId(), "选手B", "2", 2);

        stageService.startStage(stage.getId());
        TMatch match = matchesOf(stage.getId()).get(0);
        matchResultService.startMatch(match.getId());

        ServiceException ex = assertThrows(ServiceException.class,
            () -> matchResultService.publishResult(match.getId()));
        assertTrue(ex.getMessage().contains("暂无待公布结果"),
            "应说明还没有可公布的结果,实际: " + ex.getMessage());
    }

    /** 取消开始(误触回退):场次回待开始并清空已提交判罚。 */
    @Test
    void cancelStartMatchClearsVotesAndReverts() {
        Long tid = newTournament("取消开始场次");
        TStageVo stage = newKnockoutStage(tid, "决赛", 2, 1, false, null);
        insertPending(tid, stage.getId(), "选手A", "1", 1);
        insertPending(tid, stage.getId(), "选手B", "2", 2);
        Long j1 = assignReferee(tid, stage.getId(), "裁判1");
        addReferee(tid, stage.getId(), "裁判2", j1);

        stageService.startStage(stage.getId());
        TMatch match = matchesOf(stage.getId()).get(0);
        matchResultService.startMatch(match.getId());
        vote(match.getId(), j1, true);
        assertEquals(2, scoreRows(match.getId()), "前置条件:已有 1 名裁判投票");

        matchResultService.cancelStartMatch(match.getId());

        assertEquals(StageConstants.MATCH_PENDING, matchMapper.selectById(match.getId()).getStatus(),
            "取消开始应回到待开始");
        assertEquals(0, scoreRows(match.getId()), "取消开始应清空已提交判罚");
        assertTrue(realParticipants(match.getId()).stream()
                .allMatch(p -> "PENDING".equals(p.getOutcomeStatus())));

        assertThrows(ServiceException.class, () -> matchResultService.cancelStartMatch(match.getId()),
            "待开始的场次不能再取消开始");
    }

    /** 重启已结算场次:清分、清参赛方结果与名次,并回退填入季军赛的败者占位。 */
    @Test
    void resetSettledMatchClearsResultAndThirdPlaceSlot() {
        Long tid = newTournament("重启场次");
        TStageVo stage = newKnockoutStage(tid, "半决赛", 4, 2, true, null);
        for (int i = 1; i <= 4; i++) {
            insertPending(tid, stage.getId(), "选手" + i, String.valueOf(i), i);
        }
        stageService.startStage(stage.getId());

        List<TMatch> matches = matchesOf(stage.getId());
        TMatch third = matches.stream().filter(m -> "季军赛".equals(m.getName()))
            .findFirst().orElseThrow();
        List<TMatch> semis = matches.stream().filter(m -> !"季军赛".equals(m.getName())).toList();
        assertEquals(2, semis.size());

        Long loserOfFirst = null;
        for (TMatch semi : semis) {
            List<TMatchParticipant> before = realParticipants(semi.getId());
            finishByDirector(semi.getId());
            if (semi.getId().equals(semis.get(0).getId())) {
                loserOfFirst = before.get(1).getCompetitorId();
            }
        }
        assertEquals(2, realParticipants(third.getId()).size(), "前置条件:季军赛已收到两名败者");

        matchResultService.resetMatch(semis.get(0).getId());

        assertEquals(StageConstants.MATCH_GAMING, matchMapper.selectById(semis.get(0).getId()).getStatus(),
            "重启后场次回到进行中等待重新判罚");
        assertEquals(0, scoreRows(semis.get(0).getId()), "重启应清空本场分数");
        assertEquals(1, realParticipants(third.getId()).size(),
            "季军赛里该场败者的占位应被清掉");
        TCompetitor loser = competitorMapper.selectById(loserOfFirst);
        assertEquals(OutcomeStatusEnum.PENDING.getCode(), loser.getOutcomeStatus(),
            "重启后参赛方赛段结果回退待定");
        assertNull(loser.getFinalRank(), "重启后应清空残留名次");

        // 赛段已结束时禁止重启场次
        TStage settled = new TStage();
        settled.setId(stage.getId());
        settled.setStatus(StageConstants.STAGE_SETTLED);
        stageMapper.updateById(settled);
        assertThrows(ServiceException.class,
            () -> matchResultService.resetMatch(semis.get(0).getId()),
            "赛段已结束不可重启场次");
    }

    /**
     * 擂台赛配 MANUAL:裁判判完只暂存,等导播确认公布后才结算场次。
     *
     * <p>公布模式的守卫此前只覆盖淘汰赛(DIRECTOR 那条同时覆盖了擂台,MANUAL 那条没有),
     * 擂台赛选了「手动公布」也会在裁判提交当刻立即结算,配置形同虚设。</p>
     */
    @Test
    void arenaManualPublishModeWaitsForDirector() {
        Long tid = newTournament("擂台手动公布");
        TStageBo bo = new TStageBo();
        bo.setTournamentId(tid);
        bo.setName("擂台赛");
        bo.setStageMode("ARENA");
        bo.setStatus(StageConstants.STAGE_DRAFT);
        bo.setTeamCountStart(4L);
        bo.setTeamCountEnd(1L);
        bo.setIsInitialized(0L);
        bo.setRuleConfig("{\"mode\":\"ARENA\",\"publishMode\":\"MANUAL\","
            + "\"scoring\":{\"matchMode\":\"STANDARD\"}}");
        TStageVo stage = stageService.insertByBo(bo);
        for (int i = 1; i <= 4; i++) {
            insertPending(tid, stage.getId(), "选手" + i, String.valueOf(i), i);
        }
        Long judge = assignReferee(tid, stage.getId(), "裁判1");

        // 擂台开赛自动创建并开始第一场对决
        stageService.startStage(stage.getId());
        TMatch battle = matchesOf(stage.getId()).get(0);
        assertEquals(StageConstants.MATCH_GAMING, battle.getStatus());

        vote(battle.getId(), judge, true);
        TMatch afterVote = matchMapper.selectById(battle.getId());
        assertEquals(StageConstants.MATCH_GAMING, afterVote.getStatus(),
            "MANUAL 模式下裁判判完不应立即结算擂台场次");
        assertNotNull(afterVote.getResultJson(), "应暂存待公布结果");

        matchResultService.publishResult(battle.getId());
        assertEquals(StageConstants.MATCH_SETTLED, matchMapper.selectById(battle.getId()).getStatus(),
            "导播公布后场次才结算");
    }

    /**
     * 进入加赛轮时不得残留上一轮的待公布结果。
     *
     * <p>从「等待公布」走到加赛轮,至少要跨过一次 reset/改判,<b>清理待公布结果这件事
     * 必须由加赛轮自己兜住</b>——否则新加赛轮还没判,导播一点「公布」就会拿旧结果结算,
     * 又叠一轮加赛。这里直接把残留状态构造出来,验证加赛轮的后置条件。</p>
     */
    @Test
    void drawReplayRoundClearsStalePendingResult() {
        Long tid = newTournament("平局加赛清暂存");
        TStageVo stage = newKnockoutStage(tid, "决赛", 2, 1, false, "MANUAL");
        insertPending(tid, stage.getId(), "选手A", "1", 1);
        insertPending(tid, stage.getId(), "选手B", "2", 2);
        Long judge = assignReferee(tid, stage.getId(), "裁判1");

        stageService.startStage(stage.getId());
        TMatch match = matchesOf(stage.getId()).get(0);
        matchResultService.startMatch(match.getId());
        assertEquals(1, roundCount(match.getId()), "淘汰赛一个场次初始一轮");

        // 构造"上一轮残留了待公布结果"的状态,再判平触发加赛轮
        TMatch stale = new TMatch();
        stale.setId(match.getId());
        stale.setResultJson("{\"1\":\"WIN\"}");
        matchMapper.updateById(stale);

        voteDraw(match.getId(), judge);

        TMatch after = matchMapper.selectById(match.getId());
        assertEquals(StageConstants.MATCH_GAMING, after.getStatus(), "平局后场次保持进行中等待加赛");
        assertEquals(2, roundCount(match.getId()), "判平应开下一轮加赛");
        assertNull(after.getResultJson(), "加赛轮不得残留上一轮的待公布结果,否则可被重复公布");
    }

    /**
     * 判定制场次重复提交同一份打分不应撞 {@code uk_round_score} 唯一键。
     *
     * <p>非逐选手的打分明细此前只 insert 不先删;唯一键是
     * {@code (round_id, referee_id, competitor_id, dimension)},同一裁判改分第二次提交会直接报错。</p>
     */
    @Test
    void resubmittingScoresDoesNotViolateUniqueKey() {
        Long tid = newTournament("重复提交打分");
        TStageVo stage = newKnockoutStage(tid, "决赛", 2, 1, false, null);
        insertPending(tid, stage.getId(), "选手A", "1", 1);
        insertPending(tid, stage.getId(), "选手B", "2", 2);
        Long j1 = assignReferee(tid, stage.getId(), "裁判1");
        addReferee(tid, stage.getId(), "裁判2", j1);

        stageService.startStage(stage.getId());
        TMatch match = matchesOf(stage.getId()).get(0);
        matchResultService.startMatch(match.getId());

        // 两位裁判只到一位:提交只记票,场次保持进行中,借这个窗口验证重复提交
        List<TMatchParticipant> parts = realParticipants(match.getId());
        SubmitResultBo bo = new SubmitResultBo();
        bo.setMatchId(match.getId());
        bo.setRefereeId(j1);
        Map<Long, String> outcomes = new HashMap<>();
        outcomes.put(parts.get(0).getCompetitorId(), "WIN");
        outcomes.put(parts.get(1).getCompetitorId(), "LOSS");
        bo.setOutcomes(outcomes);
        ScoreEntryBo score = new ScoreEntryBo();
        score.setCompetitorId(parts.get(0).getCompetitorId());
        // 用非 MAIN 维度:投票行固定写 MAIN,同维度下 SCORE 与 VOTE 会撞唯一键
        // (uk 不含 action),那是另一件事,这里只验证"同一裁判改分重复提交"。
        score.setDimension("TECH");
        score.setScore(java.math.BigDecimal.valueOf(10));
        bo.setScores(List.of(score));

        matchResultService.submitResult(bo);
        long rowsAfterFirst = scoreRows(match.getId());
        assertEquals(StageConstants.MATCH_GAMING, matchMapper.selectById(match.getId()).getStatus());

        // 同一裁判同一轮同一维度再提交一次:先删后写,不应抛唯一键异常,也不应多出一行
        matchResultService.submitResult(bo);
        assertEquals(rowsAfterFirst, scoreRows(match.getId()),
            "重复提交应覆盖而不是新增明细行");
    }

    /** BO3(手动公布)两局打完(2:0):不自动结算,暂存结果等导播台「提前确认」,确认后按正常结果结算。 */
    @Test
    void bo3EarlySweepWaitsForConfirmThenSettles() {
        Long tid = newTournament("BO3提前确认");
        TStageVo stage = newKnockoutStage(tid, "决赛", 2, 1, false, "MANUAL", "BO3");
        insertPending(tid, stage.getId(), "选手A", "1", 1);
        insertPending(tid, stage.getId(), "选手B", "2", 2);
        Long judge = assignReferee(tid, stage.getId(), "裁判1");

        stageService.startStage(stage.getId());
        TMatch match = matchesOf(stage.getId()).get(0);
        matchResultService.startMatch(match.getId());
        assertEquals(3, roundCount(match.getId()), "BO3 应在开始场次时一次生成3局");

        vote(match.getId(), judge, true);
        assertEquals(StageConstants.MATCH_GAMING, matchMapper.selectById(match.getId()).getStatus(),
            "BO3 第1局打完不到2胜,应自动进第2局而不是结算");
        assertEquals(3, roundCount(match.getId()), "第1局后应直接启用预建的第2局,不再新建轮次");

        vote(match.getId(), judge, true);
        TMatch afterSecond = matchMapper.selectById(match.getId());
        assertEquals(StageConstants.MATCH_GAMING, afterSecond.getStatus(), "2:0 提前打出胜负,应等导播台确认");
        assertNotNull(afterSecond.getResultJson(), "2:0 应暂存结果等待提前确认");
        assertEquals(0, countOutcome(stage.getId(), OutcomeStatusEnum.ADVANCE.getCode()),
            "确认前不应有人晋级");

        matchResultService.publishResult(match.getId());
        assertEquals(StageConstants.MATCH_SETTLED, matchMapper.selectById(match.getId()).getStatus(),
            "提前确认后应按正常结果结算");
        assertEquals(StageConstants.MATCH_PENDING, roundStatus(match.getId(), 3),
            "提前结束时未打的第3局应保持待开始,不能显示成已结算");
        assertEquals(1, countOutcome(stage.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
        assertEquals(1, countOutcome(stage.getId(), OutcomeStatusEnum.ELIMINATED.getCode()));
    }

    /** BO5 同样在开赛时一次生成5局,而不是每打一局再插入下一局。 */
    @Test
    void bo5CreatesAllRoundsWhenMatchStarts() {
        Long tid = newTournament("BO5开赛建轮");
        TStageVo stage = newKnockoutStage(tid, "决赛", 2, 1, false, null, "BO5");
        insertPending(tid, stage.getId(), "选手A", "1", 1);
        insertPending(tid, stage.getId(), "选手B", "2", 2);

        stageService.startStage(stage.getId());
        TMatch match = matchesOf(stage.getId()).get(0);
        matchResultService.startMatch(match.getId());

        assertEquals(5, roundCount(match.getId()), "BO5 开始场次时应有5个预建轮次");
        assertEquals(StageConstants.MATCH_GAMING, roundStatus(match.getId(), 1));
        assertEquals(StageConstants.MATCH_PENDING, roundStatus(match.getId(), 2));
        assertEquals(StageConstants.MATCH_PENDING, roundStatus(match.getId(), 5));
    }

    /** MC 可手动切换当前局;切过去后，自动推进仍从新当前局继续。 */
    @Test
    void manualRoundSwitchKeepsAutomaticAdvance() {
        Long tid = newTournament("BO3手动切局");
        TStageVo stage = newKnockoutStage(tid, "决赛", 2, 1, false, null, "BO3");
        insertPending(tid, stage.getId(), "选手A", "1", 1);
        insertPending(tid, stage.getId(), "选手B", "2", 2);
        Long judge = assignReferee(tid, stage.getId(), "裁判1");

        stageService.startStage(stage.getId());
        TMatch match = matchesOf(stage.getId()).get(0);
        matchResultService.startMatch(match.getId());

        matchResultService.switchCurrentRound(match.getId(), 2L);
        assertEquals(StageConstants.MATCH_PENDING, roundStatus(match.getId(), 1));
        assertEquals(StageConstants.MATCH_GAMING, roundStatus(match.getId(), 2),
            "手动切换后第2局应成为当前局");
        assertEquals(StageConstants.MATCH_PENDING, roundStatus(match.getId(), 3));

        vote(match.getId(), judge, true);
        assertEquals(StageConstants.MATCH_SETTLED, roundStatus(match.getId(), 2));
        assertEquals(StageConstants.MATCH_GAMING, roundStatus(match.getId(), 3),
            "手动切换后仍应保留自动进入下一局的机制");
        assertEquals(StageConstants.MATCH_GAMING, matchMapper.selectById(match.getId()).getStatus());
    }

    /** BO3 2:0 后不点提前确认:继续开第3局,判完打满再结算。 */
    @Test
    void bo3SweepKeepsPlayingUntilThirdGameWhenNotConfirmed() {
        Long tid = newTournament("BO3继续打满");
        TStageVo stage = newKnockoutStage(tid, "决赛", 2, 1, false, null, "BO3");
        insertPending(tid, stage.getId(), "选手A", "1", 1);
        insertPending(tid, stage.getId(), "选手B", "2", 2);
        Long judge = assignReferee(tid, stage.getId(), "裁判1");

        stageService.startStage(stage.getId());
        TMatch match = matchesOf(stage.getId()).get(0);
        matchResultService.startMatch(match.getId());
        assertEquals(3, roundCount(match.getId()), "BO3 开赛即应生成3局");

        vote(match.getId(), judge, true);
        vote(match.getId(), judge, true);
        TMatch afterSweep = matchMapper.selectById(match.getId());
        assertEquals(StageConstants.MATCH_GAMING, afterSweep.getStatus(),
            "2:0 不自动结束,应可继续判下一局");
        assertNotNull(afterSweep.getResultJson(), "2:0 应暂存整场结果,供提前确认");
        assertEquals(3, roundCount(match.getId()), "2:0 后应启用预建的第3局");

        // 不点提前确认,继续判第3局 → 打满结算(即便第3局右方赢,整场仍是左方 2:1 胜)
        vote(match.getId(), judge, false);
        assertEquals(StageConstants.MATCH_SETTLED, matchMapper.selectById(match.getId()).getStatus(),
            "打满3局后应结算");
        assertEquals(1, countOutcome(stage.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
    }

    /** BO3 2:0 后点提前确认:立即结束,无需判第3局。 */
    @Test
    void bo3EarlyConfirmEndsBeforeThirdGame() {
        Long tid = newTournament("BO3提前结束");
        TStageVo stage = newKnockoutStage(tid, "决赛", 2, 1, false, null, "BO3");
        insertPending(tid, stage.getId(), "选手A", "1", 1);
        insertPending(tid, stage.getId(), "选手B", "2", 2);
        Long judge = assignReferee(tid, stage.getId(), "裁判1");

        stageService.startStage(stage.getId());
        TMatch match = matchesOf(stage.getId()).get(0);
        matchResultService.startMatch(match.getId());
        assertEquals(3, roundCount(match.getId()), "BO3 开赛即应生成3局");

        vote(match.getId(), judge, true);
        vote(match.getId(), judge, true);
        matchResultService.publishResult(match.getId());
        TMatch after = matchMapper.selectById(match.getId());
        assertEquals(StageConstants.MATCH_SETTLED, after.getStatus(), "提前确认后应立即结束整场");
        assertNull(after.getResultJson(), "结束后不应残留待确认结果");
        assertEquals(1, countOutcome(stage.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
    }

    /** BO3 打满三局才分胜负(2:1):不暂存,直接按正常结果结算。 */
    @Test
    void bo3FullDistanceSettlesAutomatically() {
        Long tid = newTournament("BO3打满");
        TStageVo stage = newKnockoutStage(tid, "决赛", 2, 1, false, null, "BO3");
        insertPending(tid, stage.getId(), "选手A", "1", 1);
        insertPending(tid, stage.getId(), "选手B", "2", 2);
        Long judge = assignReferee(tid, stage.getId(), "裁判1");

        stageService.startStage(stage.getId());
        TMatch match = matchesOf(stage.getId()).get(0);
        matchResultService.startMatch(match.getId());
        assertEquals(3, roundCount(match.getId()), "BO3 开赛即应生成3局");

        vote(match.getId(), judge, true);
        vote(match.getId(), judge, false);
        assertEquals(StageConstants.MATCH_GAMING, matchMapper.selectById(match.getId()).getStatus());
        assertEquals(3, roundCount(match.getId()), "1:1 后应启用预建的第3局");

        vote(match.getId(), judge, true);
        assertEquals(StageConstants.MATCH_SETTLED, matchMapper.selectById(match.getId()).getStatus(),
            "打满3局分出胜负应直接结算");
        assertEquals(1, countOutcome(stage.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
    }

    /** BO3 1:1 又打平:平局不计胜场,自动再加一局。 */
    @Test
    void bo3DrawAtOneOneAddsAnotherGame() {
        Long tid = newTournament("BO3平局加局");
        TStageVo stage = newKnockoutStage(tid, "决赛", 2, 1, false, null, "BO3");
        insertPending(tid, stage.getId(), "选手A", "1", 1);
        insertPending(tid, stage.getId(), "选手B", "2", 2);
        Long judge = assignReferee(tid, stage.getId(), "裁判1");

        stageService.startStage(stage.getId());
        TMatch match = matchesOf(stage.getId()).get(0);
        matchResultService.startMatch(match.getId());
        assertEquals(3, roundCount(match.getId()), "BO3 开赛即应生成3局");

        vote(match.getId(), judge, true);
        vote(match.getId(), judge, false);
        voteDraw(match.getId(), judge);
        assertEquals(StageConstants.MATCH_GAMING, matchMapper.selectById(match.getId()).getStatus(),
            "1:1 又打平不算分出胜负,应继续加局");
        assertEquals(4, roundCount(match.getId()), "平局应自动加第4局");
        assertEquals(0, countOutcome(stage.getId(), OutcomeStatusEnum.ADVANCE.getCode()));

        vote(match.getId(), judge, true);
        assertEquals(StageConstants.MATCH_SETTLED, matchMapper.selectById(match.getId()).getStatus(),
            "加局分出胜负后应结算");
        assertEquals(1, countOutcome(stage.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
    }

    /** DIRECTOR(导播台逐局判定)BO3:2:0 后同样开出第3局并可「提前结束」,无需裁判票。 */
    @Test
    void bo3DirectorSweepCanEndEarly() {
        Long tid = newTournament("BO3导播判定");
        TStageVo stage = newKnockoutStage(tid, "决赛", 2, 1, false, "DIRECTOR", "BO3");
        insertPending(tid, stage.getId(), "选手A", "1", 1);
        insertPending(tid, stage.getId(), "选手B", "2", 2);

        stageService.startStage(stage.getId());
        TMatch match = matchesOf(stage.getId()).get(0);
        matchResultService.startMatch(match.getId());
        assertEquals(3, roundCount(match.getId()), "BO3 开赛即应生成3局");

        directorJudgeGame(match.getId(), true);
        directorJudgeGame(match.getId(), true);
        TMatch afterSweep = matchMapper.selectById(match.getId());
        assertEquals(StageConstants.MATCH_GAMING, afterSweep.getStatus(),
            "导播判定 2:0 不自动结束,应可继续判第3局");
        assertNotNull(afterSweep.getResultJson(), "导播判定 2:0 也应暂存结果供提前结束");
        assertEquals(3, roundCount(match.getId()), "2:0 后应启用预建的第3局");

        matchResultService.publishResult(match.getId());
        assertEquals(StageConstants.MATCH_SETTLED, matchMapper.selectById(match.getId()).getStatus(),
            "导播提前结束后整场立即结束");
        assertEquals(1, countOutcome(stage.getId(), OutcomeStatusEnum.ADVANCE.getCode()));
    }

    /** MC 重置指定局:删掉该局之后的局、清空该局判罚,回到该局重新判(局分随之回退)。 */
    @Test
    void bo3ResetRoundRewindsToThatRound() {
        Long tid = newTournament("BO3重置某局");
        TStageVo stage = newKnockoutStage(tid, "决赛", 2, 1, false, null, "BO3");
        insertPending(tid, stage.getId(), "选手A", "1", 1);
        insertPending(tid, stage.getId(), "选手B", "2", 2);
        Long judge = assignReferee(tid, stage.getId(), "裁判1");

        stageService.startStage(stage.getId());
        TMatch match = matchesOf(stage.getId()).get(0);
        matchResultService.startMatch(match.getId());
        assertEquals(3, roundCount(match.getId()), "BO3 开赛即应生成3局");

        vote(match.getId(), judge, true);   // 第1局 A 胜
        vote(match.getId(), judge, true);   // 第2局 A 胜 → 2:0,已开第3局并暂存结果
        assertEquals(3, roundCount(match.getId()));
        assertNotNull(matchMapper.selectById(match.getId()).getResultJson());

        matchResultService.resetRound(match.getId(), 2L);
        TMatch after = matchMapper.selectById(match.getId());
        assertEquals(StageConstants.MATCH_GAMING, after.getStatus(), "重置后场次回到进行中");
        assertNull(after.getResultJson(), "重置后不应残留待确认结果");
        assertEquals(3, roundCount(match.getId()), "重置应保留开赛时预建的第3局");
        assertEquals(StageConstants.MATCH_GAMING, roundStatus(match.getId(), 2));
        assertEquals(StageConstants.MATCH_PENDING, roundStatus(match.getId(), 3));

        // 重新判第2局为 B 胜 → 1:1,应自动再开第3局
        vote(match.getId(), judge, false);
        assertEquals(StageConstants.MATCH_GAMING, matchMapper.selectById(match.getId()).getStatus());
        assertEquals(3, roundCount(match.getId()), "1:1 后应直接启用预建的第3局");
    }
}
