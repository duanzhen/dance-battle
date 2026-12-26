package com.dance.street.game.stage;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TMatchReferee;
import com.dance.street.game.domain.TMatchRound;
import com.dance.street.game.domain.TPlayer;
import com.dance.street.game.domain.TRoundScore;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.TTournament;
import com.dance.street.game.domain.bo.CheckInBo;
import com.dance.street.game.domain.bo.CheckInEditBo;
import com.dance.street.game.domain.bo.SeedOrderBo;
import com.dance.street.game.domain.bo.TStageBo;
import com.dance.street.game.domain.vo.TPlayerVo;
import com.dance.street.game.domain.vo.TStageVo;
import com.dance.street.game.mapper.TCompetitorMapper;
import com.dance.street.game.mapper.TMatchMapper;
import com.dance.street.game.mapper.TMatchParticipantMapper;
import com.dance.street.game.mapper.TMatchRefereeMapper;
import com.dance.street.game.mapper.TMatchRoundMapper;
import com.dance.street.game.mapper.TPlayerMapper;
import com.dance.street.game.mapper.TRoundScoreMapper;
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
import org.dromara.common.core.exception.ServiceException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 首赛段稀疏签到号、Player.checkInNumber 同步、全赛段 seedRank 排序约束。
 */
@SpringBootTest(properties = {
    "app.redis.enabled=false",
    "app.schema-init.enabled=true"
})
class CheckInNumberSeedTest {

    private static final String DB_PATH = "target/check-in-number-seed.db";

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
    @Autowired private TPlayerMapper playerMapper;
    @Autowired private TCompetitorMapper competitorMapper;
    @Autowired private TMatchMapper matchMapper;
    @Autowired private TMatchParticipantMapper participantMapper;
    @Autowired private TMatchRefereeMapper matchRefereeMapper;
    @Autowired private TMatchRoundMapper matchRoundMapper;
    @Autowired private TRoundScoreMapper roundScoreMapper;
    @Autowired private StageService stageService;
    @Autowired private AuditionStage auditionStage;
    @Autowired private ITPlayerService playerService;

    @Test
    void sparseCheckInNumbersKeepSeedRankAndRefereeScoresWhenLatePlayerFillsGap() {
        Long tid = newTournament("稀疏号位补签");
        TStageVo stage = newAudition(tid, 2, 2L);
        List<TMatch> circles = circles(stage.getId());
        bindReferees(tid, circles);

        TPlayerVo p1 = signIn(tid, "一号", "1", circles.get(0).getId(), false);
        TPlayerVo p3 = signIn(tid, "三号", "3", circles.get(0).getId(), false);
        TPlayerVo p5 = signIn(tid, "五号", "5", circles.get(0).getId(), false);

        assertEquals(1, p1.getCheckInNumber());
        assertEquals(3, p3.getCheckInNumber());
        assertEquals(5, p5.getCheckInNumber());
        assertEquals(1L, competitorMapper.selectById(p1.getCompetitorId()).getSeedRank());
        assertEquals(3L, competitorMapper.selectById(p3.getCompetitorId()).getSeedRank());
        assertEquals(5L, competitorMapper.selectById(p5.getCompetitorId()).getSeedRank());

        SeedOrderBo externalOrder = new SeedOrderBo();
        externalOrder.setStageId(stage.getId());
        externalOrder.setCompetitorIds(List.of(p5.getCompetitorId(), p3.getCompetitorId(), p1.getCompetitorId()));
        assertThrows(ServiceException.class, () -> stageService.setSeedOrder(externalOrder),
            "首赛段 seedRank 必须固定等于签到号，不能被外部抽签单独重排");

        stageService.startStage(stage.getId());
        assertEquals(1L, competitorMapper.selectById(p1.getCompetitorId()).getSeedRank());
        assertEquals(3L, competitorMapper.selectById(p3.getCompetitorId()).getSeedRank());
        assertEquals(5L, competitorMapper.selectById(p5.getCompetitorId()).getSeedRank());

        TMatchRound round = matchRoundMapper.selectOne(Wrappers.<TMatchRound>lambdaQuery()
            .eq(TMatchRound::getMatchId, circles.get(0).getId()).last("LIMIT 1"));
        assertNotNull(round);
        addScore(tid, round.getId(), p3.getCompetitorId(), "8");
        addScore(tid, round.getId(), p5.getCompetitorId(), "9");

        TPlayerVo p2 = signIn(tid, "二号", "2", circles.get(0).getId(), false);
        assertEquals(2, p2.getCheckInNumber());
        TCompetitor c2 = competitorMapper.selectById(p2.getCompetitorId());
        assertEquals("2", c2.getNumber());
        assertEquals(2L, c2.getSeedRank());

        assertEquals(List.of(p1.getCompetitorId(), p2.getCompetitorId(), p3.getCompetitorId(), p5.getCompetitorId()),
            circleCompetitorsBySeed(circles.get(0).getId()));
        assertEquals(2, roundScoreMapper.selectCount(Wrappers.<TRoundScore>lambdaQuery()
            .eq(TRoundScore::getRoundId, round.getId())), "已有裁判成绩不得因补签被清理或重建");
        assertTrue(roundScoreMapper.selectList(Wrappers.<TRoundScore>lambdaQuery()
                .eq(TRoundScore::getRoundId, round.getId()))
            .stream().noneMatch(s -> p2.getCompetitorId().equals(s.getCompetitorId())),
            "补签选手尚无成绩，应等待裁判补齐");
    }

    @Test
    void teamMembersShareNumberAndNumberChangesSyncAllMembersAndSlots() {
        Long tid = newTournament("队伍共享签到号");
        TStageVo stage = newAudition(tid, 1, 2L);
        Long circleId = circles(stage.getId()).get(0).getId();

        TPlayerVo first = signIn(tid, "队长", "4", circleId, false);
        Long competitorId = first.getCompetitorId();
        Long secondPlayer = newPlayer(tid, "队员");
        CheckInBo join = new CheckInBo();
        join.setPlayerId(secondPlayer);
        join.setCheckInType("JOIN");
        join.setCompetitorId(competitorId);
        join.setCompetitorNumber("99"); // JOIN 必须忽略外部号码，沿用目标 Competitor.number
        TPlayerVo joined = playerService.checkIn(join);

        assertEquals(4, joined.getCheckInNumber());
        assertEquals(4, playerMapper.selectById(first.getId()).getCheckInNumber());
        assertEquals("4", competitorMapper.selectById(competitorId).getNumber());

        Long thirdPlayer = newPlayer(tid, "另一个四号");
        CheckInBo duplicate = checkInBo(thirdPlayer, "4", circleId);
        RuntimeException dup = assertThrows(RuntimeException.class, () -> playerService.checkIn(duplicate));
        assertTrue(dup.getMessage().contains("已被占用"), "实际: " + dup.getMessage());

        CheckInEditBo edit = new CheckInEditBo();
        edit.setPlayerId(first.getId());
        edit.setCompetitorNumber("6");
        playerService.editCheckIn(edit);

        TCompetitor moved = competitorMapper.selectById(competitorId);
        assertEquals("6", moved.getNumber());
        assertEquals(6L, moved.getSeedRank());
        assertEquals(6, playerMapper.selectById(first.getId()).getCheckInNumber());
        assertEquals(6, playerMapper.selectById(secondPlayer).getCheckInNumber(), "队伍改号应同步全部成员");
        playerService.cancelCheckIn(secondPlayer);
        assertNull(playerMapper.selectById(secondPlayer).getCompetitorId());
        assertNull(playerMapper.selectById(secondPlayer).getCheckInNumber());
        assertEquals("6", competitorMapper.selectById(competitorId).getNumber(), "队员离队不应改变队伍号码");

        playerService.cancelCheckIn(first.getId());
        assertNull(competitorMapper.selectById(competitorId));
        assertNull(playerMapper.selectById(first.getId()).getCheckInNumber());
    }

    private TStageVo newAudition(Long tid, int circleCount, Long members) {
        TStageBo bo = new TStageBo();
        bo.setTournamentId(tid);
        bo.setName("多圈海选");
        bo.setStageMode("AUDITION");
        bo.setStatus(StageConstants.STAGE_DRAFT);
        bo.setTeamCountStart(0L);
        bo.setTeamCountEnd(2L);
        bo.setMembers(members);
        bo.setIsInitialized(0L);
        StringBuilder quotas = new StringBuilder("[");
        for (int i = 0; i < circleCount; i++) {
            quotas.append(i > 0 ? "," : "").append(1);
        }
        quotas.append("]");
        bo.setRuleConfig("{\"mode\":\"AUDITION\",\"circles\":" + circleCount
            + ",\"advanceCount\":" + circleCount + ",\"circleAdvanceCounts\":" + quotas + "}");
        TStageVo stage = stageService.insertByBo(bo);
        auditionStage.ensureCircles(stage.getId());
        return stage;
    }

    private Long newTournament(String name) {
        TTournament t = new TTournament();
        t.setName(name);
        tournamentMapper.insert(t);
        return t.getId();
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

    private TPlayerVo signIn(Long tid, String name, String number, Long matchId, boolean defer) {
        Long playerId = newPlayer(tid, name);
        CheckInBo bo = checkInBo(playerId, number, matchId);
        bo.setDeferCircle(defer);
        return playerService.checkIn(bo);
    }

    private List<TMatch> circles(Long stageId) {
        return matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId)
            .orderByAsc(TMatch::getDisplayRow)
            .orderByAsc(TMatch::getId));
    }

    private List<Long> circleCompetitorsBySeed(Long matchId) {
        return participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
                .eq(TMatchParticipant::getMatchId, matchId)
                .isNotNull(TMatchParticipant::getCompetitorId)
                .orderByAsc(TMatchParticipant::getDisplaySlotIndex))
            .stream()
            .map(TMatchParticipant::getCompetitorId)
            .toList();
    }

    private void addScore(Long tid, Long roundId, Long competitorId, String score) {
        TRoundScore s = new TRoundScore();
        s.setTournamentId(tid);
        s.setRoundId(roundId);
        s.setCompetitorId(competitorId);
        s.setRefereeId(0L);
        s.setScore(new java.math.BigDecimal(score));
        s.setDimension(StageConstants.DIMENSION_MAIN);
        s.setAction(StageConstants.SCORE_ACTION_SCORE);
        roundScoreMapper.insert(s);
    }

    private void bindReferees(Long tid, List<TMatch> circles) {
        for (TMatch m : circles) {
            TMatchReferee mr = new TMatchReferee();
            mr.setMatchId(m.getId());
            mr.setRefereeId(0L);
            mr.setTournamentId(tid);
            matchRefereeMapper.insert(mr);
        }
    }
}
