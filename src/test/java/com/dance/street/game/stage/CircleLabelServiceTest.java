package com.dance.street.game.stage;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.TTournament;
import com.dance.street.game.domain.vo.StageCircleLabelsVo;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.stage.audition.AuditionStage;
import com.dance.street.game.common.enums.MatchOutcomeEnum;
import com.dance.street.game.common.enums.OutcomeStatusEnum;
import com.dance.street.game.mapper.TCompetitorMapper;
import com.dance.street.game.mapper.TMatchMapper;
import com.dance.street.game.mapper.TMatchParticipantMapper;
import com.dance.street.game.mapper.TStageMapper;
import com.dance.street.game.mapper.TTournamentMapper;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 海选圈服务测试:空圈预建不自动分配选手 + 圈标签只读批量查询。
 */
@SpringBootTest(properties = {
    "app.redis.enabled=false",
    "app.schema-init.enabled=true"
})
class CircleLabelServiceTest {

    private static final String DB_PATH = "target/circle-label-service.db";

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
    @Autowired private TMatchMapper matchMapper;
    @Autowired private TMatchParticipantMapper participantMapper;
    @Autowired private TCompetitorMapper competitorMapper;
    @Autowired private AuditionStage auditionCircleService;

    @Test
    void auditionCirclesLabeledByLetter() {
        Long tid = newTournament("圈标签");
        Long stageId = newStage(tid, "海选", "AUDITION", null);
        Long zone1 = newZone(tid, stageId, 1, 0);
        Long zone2 = newZone(tid, stageId, 2, 1);
        addParticipant(tid, zone1, 101L, 0);
        addParticipant(tid, zone2, 202L, 0);
        addParticipant(tid, zone2, 303L, 1);

        StageCircleLabelsVo vo = auditionCircleService.labels(stageId);
        assertEquals("AUDITION", vo.getStageMode());
        assertEquals(2, vo.getCircleCount());
        assertEquals("A圈", vo.getLabels().get("101"));
        assertEquals("B圈", vo.getLabels().get("202"));
        assertEquals("B圈", vo.getLabels().get("303"));
    }

    @Test
    void nonAuditionReturnsModeOnly() {
        Long tid = newTournament("非海选");
        Long stageId = newStage(tid, "排名", "RANK", null);

        StageCircleLabelsVo vo = auditionCircleService.labels(stageId);
        assertEquals("RANK", vo.getStageMode());
        assertEquals(0, vo.getCircleCount());
        assertTrue(vo.getLabels().isEmpty());
    }

    @Test
    void singleAndMultiCirclesBuildEmptyZonesWithoutDistributingSeeds() {
        Long tid = newTournament("空圈预建");
        Long singleStageId = newStage(tid, "单圈海选", "AUDITION", "{\"circles\":1}");
        insertSeededCompetitor(tid, singleStageId, "选手1", "1", 1);
        insertSeededCompetitor(tid, singleStageId, "选手2", "2", 2);

        auditionCircleService.ensureCircles(singleStageId);
        List<TMatch> singleCircles = auditionCircleService.circles(stageMapper.selectById(singleStageId));
        assertEquals(1, singleCircles.size());
        assertEquals("A圈", singleCircles.get(0).getName());
        assertEquals("ZONE-1", singleCircles.get(0).getDisplayZone());
        assertEquals(0L, participantMapper.selectCount(Wrappers.<TMatchParticipant>lambdaQuery()
            .eq(TMatchParticipant::getMatchId, singleCircles.get(0).getId())),
            "单圈也不预置选手,落圈权归签到");

        Long multiStageId = newStage(tid, "三圈海选", "AUDITION", "{\"circles\":3,\"randomSplit\":true}");
        for (int i = 1; i <= 5; i++) {
            insertSeededCompetitor(tid, multiStageId, "选手M" + i, String.valueOf(i), i);
        }
        auditionCircleService.ensureCircles(multiStageId);
        List<TMatch> multiCircles = auditionCircleService.circles(stageMapper.selectById(multiStageId));
        assertEquals(3, multiCircles.size());
        for (int c = 0; c < 3; c++) {
            TMatch m = multiCircles.get(c);
            assertEquals(AuditionStage.circleLabel(c + 1), m.getName());
            assertEquals("ZONE-" + (c + 1), m.getDisplayZone());
            assertEquals(c, m.getDisplayRow());
            assertEquals(0L, participantMapper.selectCount(Wrappers.<TMatchParticipant>lambdaQuery()
                .eq(TMatchParticipant::getMatchId, m.getId())), "预建圈应为空圈");
        }

        Long fallbackStageId = newStage(tid, "缺省圈数海选", "AUDITION", "{\"circles\":0}");
        auditionCircleService.ensureCircles(fallbackStageId);
        assertEquals(1, auditionCircleService.circles(stageMapper.selectById(fallbackStageId)).size(),
            "未配置或 <=0 圈数默认回退为单圈");
    }

    private Long newTournament(String name) {
        TTournament t = new TTournament();
        t.setName(name);
        tournamentMapper.insert(t);
        return t.getId();
    }

    private Long newStage(Long tid, String name, String mode, String ruleConfig) {
        TStage s = new TStage();
        s.setTournamentId(tid);
        s.setName(name);
        s.setStageMode(mode);
        s.setStatus(StageConstants.STAGE_DRAFT);
        s.setTeamCountStart(8L);
        s.setTeamCountEnd(4L);
        s.setIsInitialized(0L);
        s.setRuleConfig(ruleConfig);
        stageMapper.insert(s);
        return s.getId();
    }

    private void insertSeededCompetitor(Long tid, Long stageId, String name, String number, int seed) {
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

    private Long newZone(Long tid, Long stageId, int zoneNo, int row) {
        TMatch m = new TMatch();
        m.setTournamentId(tid);
        m.setStageId(stageId);
        m.setName("ZONE-" + zoneNo);
        m.setDisplayZone("ZONE-" + zoneNo);
        m.setDisplayRow((long) row);
        m.setDisplayCol(1L);
        m.setStatus(StageConstants.MATCH_PENDING);
        m.setMatchMode("VOTING");
        m.setMatchType(StageConstants.MATCH_TYPE_NORMAL);
        matchMapper.insert(m);
        return m.getId();
    }

    private void addParticipant(Long tid, Long matchId, Long competitorId, int slot) {
        TMatchParticipant p = new TMatchParticipant();
        p.setTournamentId(tid);
        p.setMatchId(matchId);
        p.setCompetitorId(competitorId);
        p.setDisplaySlotIndex((long) slot);
        p.setSlotKind(StageConstants.SLOT_PLAYER);
        p.setOutcomeStatus(MatchOutcomeEnum.PENDING.getCode());
        participantMapper.insert(p);
    }
}
