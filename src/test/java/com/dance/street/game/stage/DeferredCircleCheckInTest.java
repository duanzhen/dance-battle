package com.dance.street.game.stage;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TCompetitorMember;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TMatchReferee;
import com.dance.street.game.domain.TPlayer;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.TTournament;
import com.dance.street.game.domain.bo.CheckInBo;
import com.dance.street.game.domain.bo.CheckInEditBo;
import com.dance.street.game.domain.bo.TStageBo;
import com.dance.street.game.domain.vo.StageCircleLabelsVo;
import com.dance.street.game.domain.vo.TPlayerVo;
import com.dance.street.game.domain.vo.TStageVo;
import com.dance.street.game.mapper.TCompetitorMapper;
import com.dance.street.game.mapper.TCompetitorMemberMapper;
import com.dance.street.game.mapper.TMatchMapper;
import com.dance.street.game.mapper.TMatchParticipantMapper;
import com.dance.street.game.mapper.TMatchRefereeMapper;
import com.dance.street.game.mapper.TPlayerMapper;
import com.dance.street.game.mapper.TStageMapper;
import com.dance.street.game.mapper.TTournamentMapper;
import com.dance.street.game.service.ITPlayerService;
import com.dance.street.game.stage.audition.AuditionStage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 多圈海选“先签到拿号、暂不分圈，后续手动/批量分圈”的完整行为约束。
 */
@SpringBootTest(properties = {
    "app.redis.enabled=false",
    "app.schema-init.enabled=true"
})
class DeferredCircleCheckInTest {

    private static final String DB_PATH = "target/deferred-circle-check-in.db";

    @DynamicPropertySource
    static void sqliteProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () ->
            "jdbc:sqlite:" + DB_PATH + "?date_class=text&date_string_format=yyyy-MM-dd HH:mm:ss.SSS");
    }

    @BeforeAll
    static void cleanDb() throws Exception {
        for (String suffix : new String[]{"", "-wal", "-shm"}) {
            Files.deleteIfExists(Path.of(DB_PATH + suffix));
        }
    }

    @Autowired private TTournamentMapper tournamentMapper;
    @Autowired private TStageMapper stageMapper;
    @Autowired private TMatchMapper matchMapper;
    @Autowired private TMatchParticipantMapper participantMapper;
    @Autowired private TMatchRefereeMapper matchRefereeMapper;
    @Autowired private TCompetitorMapper competitorMapper;
    @Autowired private TCompetitorMemberMapper competitorMemberMapper;
    @Autowired private TPlayerMapper playerMapper;
    @Autowired private StageService stageService;
    @Autowired private AuditionStage auditionStage;
    @Autowired private StageCheckInService checkInService;
    @Autowired private ITPlayerService playerService;

    @Test
    void deferredCheckInReservesNumberAndExposesPendingState() {
        Long tid = newTournament("延迟分圈签到");
        TStageVo stage = newAudition(tid, 2);
        Long playerId = newPlayer(tid, "张三");

        CheckInBo bo = checkInBo(playerId, "7", null);
        bo.setDeferCircle(true);
        TPlayerVo signed = playerService.checkIn(bo);

        assertNotNull(signed.getCompetitorId());
        assertEquals("7", competitorMapper.selectById(signed.getCompetitorId()).getNumber());
        assertEquals(0, circleCount(signed.getCompetitorId()), "暂不分圈不应写入任何圈场次");
        assertEquals(1, competitorMemberMapper.selectCount(Wrappers.<TCompetitorMember>lambdaQuery()
            .eq(TCompetitorMember::getCompetitorId, signed.getCompetitorId())));

        StageCircleLabelsVo labels = auditionStage.labels(stage.getId());
        assertFalse(labels.getLabels().containsKey(String.valueOf(signed.getCompetitorId())));
        assertTrue(labels.getPendingCompetitorIds().contains(String.valueOf(signed.getCompetitorId())),
            "待分圈视图应由后端统一计算");

        Long other = newPlayer(tid, "李四");
        CheckInBo duplicate = checkInBo(other, "7", null);
        duplicate.setDeferCircle(true);
        RuntimeException ex = assertThrows(RuntimeException.class, () -> playerService.checkIn(duplicate));
        assertTrue(ex.getMessage().contains("已被占用"), "实际: " + ex.getMessage());
    }

    @Test
    void pendingCompetitorCanChangeNumberAndCancelWithoutCircle() {
        Long tid = newTournament("待分圈改号解签");
        newAudition(tid, 2);
        Long playerId = newPlayer(tid, "张三");
        CheckInBo bo = checkInBo(playerId, "1", null);
        bo.setDeferCircle(true);
        Long competitorId = playerService.checkIn(bo).getCompetitorId();

        CheckInEditBo edit = new CheckInEditBo();
        edit.setPlayerId(playerId);
        edit.setCompetitorNumber("9");
        edit.setName("张三改");
        playerService.editCheckIn(edit);

        assertEquals("9", competitorMapper.selectById(competitorId).getNumber());
        assertEquals("张三改", competitorMapper.selectById(competitorId).getName());
        assertEquals(0, circleCount(competitorId), "尚未分圈时改号不应强制选圈");

        playerService.cancelCheckIn(playerId);
        assertNull(playerMapper.selectById(playerId).getCompetitorId());
        assertNull(competitorMapper.selectById(competitorId));
        assertEquals(0, competitorMemberMapper.selectCount(Wrappers.<TCompetitorMember>lambdaQuery()
            .eq(TCompetitorMember::getCompetitorId, competitorId)));
    }

    @Test
    void batchAssignmentSortsNumbersAndIsAllOrNothing() {
        Long tid = newTournament("批量分圈");
        TStageVo stage = newAudition(tid, 2);
        TMatch zone1 = circleMatches(stage.getId()).get(0);
        TMatch zone2 = circleMatches(stage.getId()).get(1);

        Long existing = checkIn(tid, "已有4号", "4", zone1.getId(), false);
        Long p5 = checkIn(tid, "五号", "5", null, true);
        Long p2 = checkIn(tid, "二号", "2", null, true);
        Long p9 = checkIn(tid, "九号", "9", null, true);

        checkInService.assignStageCompetitorsToCircle(stage.getId(), List.of(p5, p9, p2), zone1.getId(), null);

        List<TMatchParticipant> parts = participants(zone1.getId());
        assertEquals(List.of(p2, existing, p5, p9), parts.stream().map(TMatchParticipant::getCompetitorId).toList());
        for (int i = 0; i < parts.size(); i++) {
            assertEquals(i + 1L, parts.get(i).getDisplaySlotIndex());
        }

        Long p10 = checkIn(tid, "十号", "10", null, true);
        RuntimeException ex = assertThrows(RuntimeException.class,
            () -> checkInService.assignStageCompetitorsToCircle(
                stage.getId(), List.of(existing, p10), zone2.getId(), null));
        assertTrue(ex.getMessage().contains("已经分圈"), "实际: " + ex.getMessage());
        assertEquals(0, participantMapper.selectCount(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, zone2.getId())));
        assertTrue(checkInService.pendingCircleCompetitorIds(stage.getId()).contains(p10),
            "整批校验失败后，原本待分圈的选手必须保持不变");
    }

    @Test
    void startRejectsPendingCompetitorUntilAllAreAssigned() {
        Long tid = newTournament("开赛检查待分圈");
        TStageVo stage = newAudition(tid, 2);
        List<TMatch> circles = circleMatches(stage.getId());
        bindReferees(tid, circles);
        Long pending = checkIn(tid, "遗漏选手", "3", null, true);

        RuntimeException ex = assertThrows(RuntimeException.class, () -> stageService.startStage(stage.getId()));
        assertTrue(ex.getMessage().contains("尚未分圈"), "实际: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("遗漏选手"), "开赛错误应明确列出遗漏选手");
        assertEquals(StageConstants.STAGE_DRAFT, stageMapper.selectById(stage.getId()).getStatus());

        checkInService.assignStageCompetitorsToCircle(stage.getId(), List.of(pending), circles.get(1).getId(), null);
        stageService.startStage(stage.getId());
        assertEquals(StageConstants.STAGE_GAMING, stageMapper.selectById(stage.getId()).getStatus());
    }

    @Test
    void gamingRejectsDeferredOrImplicitCircleCheckIn() {
        Long tid = newTournament("开赛后必须选圈");
        TStageVo stage = newAudition(tid, 2);
        List<TMatch> circles = circleMatches(stage.getId());
        bindReferees(tid, circles);
        stageService.startStage(stage.getId());

        Long deferredPlayer = newPlayer(tid, "想稍后分圈");
        CheckInBo deferred = checkInBo(deferredPlayer, "1", null);
        deferred.setDeferCircle(true);
        RuntimeException d = assertThrows(RuntimeException.class, () -> playerService.checkIn(deferred));
        assertTrue(d.getMessage().contains("必须选择目标圈"), "实际: " + d.getMessage());

        Long implicitPlayer = newPlayer(tid, "没选圈");
        RuntimeException implicit = assertThrows(RuntimeException.class,
            () -> playerService.checkIn(checkInBo(implicitPlayer, "2", null)));
        assertTrue(implicit.getMessage().contains("请指定落圈"), "实际: " + implicit.getMessage());

        Long explicitPlayer = newPlayer(tid, "选圈成功");
        Long explicit = playerService.checkIn(
            checkInBo(explicitPlayer, "3", circles.get(1).getId())).getCompetitorId();
        assertEquals(1, participantMapper.selectCount(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, circles.get(1).getId())
            .eq(TMatchParticipant::getCompetitorId, explicit)));
    }

    @Test
    void deferCircleIsOnlyAvailableForDraftMultiCircleAuditionCreate() {
        Long singleTid = newTournament("延迟分圈单圈");
        newAudition(singleTid, 1);
        Long p1 = newPlayer(singleTid, "单圈");
        CheckInBo singleBo = checkInBo(p1, "1", null);
        singleBo.setDeferCircle(true);
        RuntimeException singleEx = assertThrows(RuntimeException.class, () -> playerService.checkIn(singleBo));
        assertTrue(singleEx.getMessage().contains("单圈海选"), "实际: " + singleEx.getMessage());

        Long rankTid = newTournament("延迟分圈排名赛");
        TStageBo rankBo = new TStageBo();
        rankBo.setTournamentId(rankTid);
        rankBo.setName("排名");
        rankBo.setStageMode("RANK");
        rankBo.setStatus(StageConstants.STAGE_DRAFT);
        rankBo.setTeamCountStart(2L);
        rankBo.setTeamCountEnd(1L);
        rankBo.setIsInitialized(0L);
        rankBo.setRuleConfig("{\"mode\":\"RANK\",\"advanceCount\":1}");
        stageService.insertByBo(rankBo);
        Long p2 = newPlayer(rankTid, "排名延迟");
        CheckInBo rank = checkInBo(p2, "2", null);
        rank.setDeferCircle(true);
        RuntimeException rankEx = assertThrows(RuntimeException.class, () -> playerService.checkIn(rank));
        assertTrue(rankEx.getMessage().contains("仅多圈海选"), "实际: " + rankEx.getMessage());

        Long multiTid = newTournament("延迟分圈冲突参数");
        TStageVo multi = newAudition(multiTid, 2);
        Long p3 = newPlayer(multiTid, "冲突参数");
        CheckInBo conflict = checkInBo(p3, "3", circleMatches(multi.getId()).get(0).getId());
        conflict.setDeferCircle(true);
        RuntimeException conflictEx = assertThrows(RuntimeException.class, () -> playerService.checkIn(conflict));
        assertTrue(conflictEx.getMessage().contains("不能同时指定目标圈"), "实际: " + conflictEx.getMessage());
    }

    private Long newTournament(String name) {
        TTournament t = new TTournament();
        t.setName(name);
        tournamentMapper.insert(t);
        return t.getId();
    }

    private TStageVo newAudition(Long tid, int circles) {
        TStageBo bo = new TStageBo();
        bo.setTournamentId(tid);
        bo.setName("海选" + circles + "圈");
        bo.setStageMode("AUDITION");
        bo.setStatus(StageConstants.STAGE_DRAFT);
        bo.setTeamCountStart(0L);
        bo.setTeamCountEnd(2L);
        bo.setIsInitialized(0L);
        StringBuilder quotas = new StringBuilder("[");
        for (int i = 0; i < circles; i++) {
            quotas.append(i > 0 ? "," : "").append(1);
        }
        quotas.append("]");
        bo.setRuleConfig("{\"mode\":\"AUDITION\",\"circles\":" + circles + ",\"advanceCount\":"
            + circles + ",\"circleAdvanceCounts\":" + quotas + "}");
        TStageVo stage = stageService.insertByBo(bo);
        auditionStage.ensureCircles(stage.getId());
        return stage;
    }

    private Long newPlayer(Long tid, String name) {
        TPlayer p = new TPlayer();
        p.setTournamentId(tid);
        p.setName(name);
        playerMapper.insert(p);
        return p.getId();
    }

    private CheckInBo checkInBo(Long playerId, String number, Long matchId) {
        CheckInBo bo = new CheckInBo();
        bo.setPlayerId(playerId);
        bo.setCheckInType("CREATE");
        bo.setCompetitorNumber(number);
        bo.setMatchId(matchId);
        return bo;
    }

    private Long checkIn(Long tid, String name, String number, Long matchId, boolean defer) {
        Long playerId = newPlayer(tid, name);
        CheckInBo bo = checkInBo(playerId, number, matchId);
        bo.setDeferCircle(defer);
        Long competitorId = playerService.checkIn(bo).getCompetitorId();
        assertNotNull(competitorId);
        return competitorId;
    }

    private List<TMatch> circleMatches(Long stageId) {
        return matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .orderByAsc(TMatch::getDisplayRow)
            .orderByAsc(TMatch::getId));
    }

    private List<TMatchParticipant> participants(Long matchId) {
        return participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, matchId)
            .isNotNull(TMatchParticipant::getCompetitorId)
            .orderByAsc(TMatchParticipant::getDisplaySlotIndex));
    }

    private long circleCount(Long competitorId) {
        return participantMapper.selectCount(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getCompetitorId, competitorId));
    }

    private void bindReferees(Long tournamentId, List<TMatch> circles) {
        for (TMatch m : circles) {
            TMatchReferee mr = new TMatchReferee();
            mr.setMatchId(m.getId());
            mr.setRefereeId(0L);
            mr.setTournamentId(tournamentId);
            matchRefereeMapper.insert(mr);
        }
    }
}
