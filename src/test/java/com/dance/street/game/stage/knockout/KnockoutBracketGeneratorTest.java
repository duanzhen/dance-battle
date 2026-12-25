package com.dance.street.game.stage.knockout;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dance.street.game.common.PromotionTarget;
import com.dance.street.game.common.RuleConfigParser;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.common.enums.OutcomeStatusEnum;
import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TMatch;
import com.dance.street.game.domain.TMatchParticipant;
import com.dance.street.game.domain.TTournament;
import com.dance.street.game.domain.bo.GenerateMatchesBo;
import com.dance.street.game.domain.bo.InitializeStageBo;
import com.dance.street.game.domain.bo.TStageBo;
import com.dance.street.game.domain.vo.TStageVo;
import com.dance.street.game.mapper.TCompetitorMapper;
import com.dance.street.game.mapper.TMatchMapper;
import com.dance.street.game.mapper.TMatchParticipantMapper;
import com.dance.street.game.mapper.TTournamentMapper;
import com.dance.street.game.stage.StageService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {"app.redis.enabled=false", "app.schema-init.enabled=true"})
class KnockoutBracketGeneratorTest {

    private static final String DB_PATH = "target/knockout-bracket-gen.db";

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + DB_PATH
            + "?date_class=text&date_string_format=yyyy-MM-dd HH:mm:ss.SSS");
    }

    @BeforeAll
    static void clean() throws Exception {
        for (String suffix : new String[]{"", "-wal", "-shm"}) {
            Files.deleteIfExists(Path.of(DB_PATH + suffix));
        }
    }

    @Autowired private TTournamentMapper tournamentMapper;
    @Autowired private TCompetitorMapper competitorMapper;
    @Autowired private TMatchMapper matchMapper;
    @Autowired private TMatchParticipantMapper participantMapper;
    @Autowired private StageService stageService;

    @Test
    void seedLayout_smallAndNonPowerSizes() {
        assertArrayEquals(new int[]{1}, KnockoutStage.seedLayout(1));
        assertArrayEquals(new int[]{1, 2}, KnockoutStage.seedLayout(2));
        assertArrayEquals(new int[]{1, 4, 3, 2}, KnockoutStage.seedLayout(3));
        assertArrayEquals(new int[]{1, 4, 3, 2}, KnockoutStage.seedLayout(4));
        assertArrayEquals(new int[]{1, 8, 5, 4, 3, 6, 7, 2}, KnockoutStage.seedLayout(6));
        assertArrayEquals(
            new int[]{1, 16, 8, 9, 12, 5, 13, 4, 3, 14, 6, 11, 10, 7, 15, 2},
            KnockoutStage.seedLayout(12));
        assertArrayEquals(new int[0], KnockoutStage.seedLayout(0));
    }

    @Test
    void fivePlayers_producesByes() {
        TStageVo stage = createAndGenerate("5人SEED", 5, "{\"mode\":\"KNOCKOUT\",\"knockout\":{\"pairingMode\":\"SEED\"}}");
        List<TMatch> matches = matchesOf(stage.getId());
        assertEquals(4, matches.size());
        List<TMatchParticipant> allSlots = slotsOf(matches);
        assertEquals(3, allSlots.stream().filter(p -> StageConstants.SLOT_BYE.equals(p.getSlotKind())).count());
        List<TMatchParticipant> m0Slots = slotsOf(List.of(matches.get(0)));
        assertNotNull(m0Slots.get(0).getCompetitorId());
        assertEquals(StageConstants.SLOT_BYE, m0Slots.get(1).getSlotKind());
    }

    @Test
    void knockout_onlyFirstRound_allFinalMatch() {
        TStageVo stage = createAndGenerate("8人单轮", 8, "{\"mode\":\"KNOCKOUT\",\"knockout\":{}}");
        List<TMatch> matches = matchesOf(stage.getId());
        assertEquals(4, matches.size());
        assertEquals(2, matches.stream().filter(m -> "LEFT".equals(m.getDisplayZone())).count());
        assertEquals(2, matches.stream().filter(m -> "RIGHT".equals(m.getDisplayZone())).count());
        for (TMatch m : matches) {
            Map<String, PromotionTarget> rule = RuleConfigParser.parsePromotionRule(m.getPromotionRule());
            assertEquals(StageConstants.ACTION_FINAL_ADVANCE, rule.get("1").getAction());
        }
    }

    @Test
    void knockout_seedPairing_topVsBottom() {
        TStageVo stage = createAndGenerate("8人SEED对位", 8, "{\"mode\":\"KNOCKOUT\",\"knockout\":{\"pairingMode\":\"SEED\"}}");
        List<TCompetitor> comps = competitorMapper.selectList(Wrappers.<TCompetitor>lambdaQuery()
            .eq(TCompetitor::getStageId, stage.getId()).orderByAsc(TCompetitor::getSeedRank));
        List<TMatch> matches = matchesOf(stage.getId());
        int[] layout = KnockoutStage.seedLayout(8);
        for (int i = 0; i < matches.size(); i++) {
            List<TMatchParticipant> slots = slotsOf(List.of(matches.get(i)));
            assertEquals(comps.get(layout[2 * i] - 1).getId(), slots.get(0).getCompetitorId());
            assertEquals(comps.get(layout[2 * i + 1] - 1).getId(), slots.get(1).getCompetitorId());
        }
    }

    @Test
    void fourPlayers_thirdPlaceMatch_generatesLoserMatch() {
        TStageVo stage = createAndGenerate("4人含季军赛", 4, "{\"mode\":\"KNOCKOUT\",\"knockout\":{\"thirdPlaceMatch\":true}}");
        List<TMatch> matches = matchesOf(stage.getId());
        assertEquals(3, matches.size());
        TMatch third = matches.get(2);
        assertEquals("季军赛", third.getName());
        assertEquals("CENTER", third.getDisplayZone());
        for (int i = 0; i < 2; i++) {
            Map<String, PromotionTarget> rule = RuleConfigParser.parsePromotionRule(matches.get(i).getPromotionRule());
            assertEquals(StageConstants.ACTION_FINAL_ADVANCE, rule.get("1").getAction());
            assertEquals(StageConstants.ACTION_ADVANCE, rule.get("2").getAction());
            assertEquals(third.getId(), rule.get("2").getTargetMatchId());
            assertEquals(i, rule.get("2").getTargetSlot());
        }
    }

    @Test
    void fourPlayers_thirdPlaceDisabled_noExtraMatch() {
        TStageVo stage = createAndGenerate("4人无季军赛", 4, "{\"mode\":\"KNOCKOUT\",\"knockout\":{\"thirdPlaceMatch\":false}}");
        List<TMatch> matches = matchesOf(stage.getId());
        assertEquals(2, matches.size());
        for (TMatch m : matches) {
            Map<String, PromotionTarget> rule = RuleConfigParser.parsePromotionRule(m.getPromotionRule());
            assertNull(rule.get("2"));
        }
    }

    @Test
    void sixtyFour_seedLayout_matchesAuditionInterleave() {
        int[] layout = KnockoutStage.seedLayout(64);
        assertEquals(64, layout.length);
        int[][] left = {
            {1, 64}, {32, 33}, {16, 49}, {17, 48}, {8, 57}, {25, 40}, {9, 56}, {24, 41},
            {44, 21}, {53, 12}, {37, 28}, {60, 5}, {45, 20}, {52, 13}, {36, 29}, {61, 4}
        };
        int[][] right = {
            {3, 62}, {30, 35}, {14, 51}, {19, 46}, {6, 59}, {27, 38}, {11, 54}, {22, 43},
            {42, 23}, {55, 10}, {39, 26}, {58, 7}, {47, 18}, {50, 15}, {34, 31}, {63, 2}
        };
        for (int i = 0; i < 16; i++) {
            assertArrayEquals(left[i], new int[]{layout[2 * i], layout[2 * i + 1]});
            assertArrayEquals(right[i], new int[]{layout[32 + 2 * i], layout[32 + 2 * i + 1]});
        }
        boolean[] seen = new boolean[65];
        for (int v : layout) {
            assertTrue(v >= 1 && v <= 64);
            assertFalse(seen[v]);
            seen[v] = true;
        }
    }

    @Test
    void seedLayout_recursionMatchesAllLevels() {
        assertArrayEquals(new int[]{1, 4, 3, 2}, KnockoutStage.seedLayout(4));
        assertArrayEquals(new int[]{1, 8, 5, 4, 3, 6, 7, 2}, KnockoutStage.seedLayout(8));
        assertArrayEquals(
            new int[]{1, 16, 8, 9, 12, 5, 13, 4, 3, 14, 6, 11, 10, 7, 15, 2},
            KnockoutStage.seedLayout(16));
        assertArrayEquals(
            new int[]{1, 32, 16, 17, 8, 25, 9, 24, 21, 12, 28, 5, 20, 13, 29, 4,
                      3, 30, 14, 19, 6, 27, 11, 22, 23, 10, 26, 7, 18, 15, 31, 2},
            KnockoutStage.seedLayout(32));
    }

    private TStageVo createAndGenerate(String name, int count, String ruleJson) {
        TTournament t = new TTournament();
        t.setName(name);
        tournamentMapper.insert(t);
        TStageBo bo = new TStageBo();
        bo.setTournamentId(t.getId());
        bo.setName(name);
        bo.setStageMode("KNOCKOUT");
        bo.setStatus(StageConstants.STAGE_DRAFT);
        bo.setTeamCountStart((long) count);
        bo.setTeamCountEnd(1L);
        bo.setRuleConfig(ruleJson);
        TStageVo stage = stageService.insertByBo(bo);
        for (int i = 1; i <= count; i++) {
            TCompetitor c = new TCompetitor();
            c.setTournamentId(t.getId());
            c.setStageId(stage.getId());
            c.setName("P" + i);
            c.setSeedRank((long) i);
            c.setOutcomeStatus(OutcomeStatusEnum.PENDING.getCode());
            competitorMapper.insert(c);
        }
        InitializeStageBo init = new InitializeStageBo();
        init.setStageId(stage.getId());
        stageService.initialize(init);
        GenerateMatchesBo gm = new GenerateMatchesBo();
        gm.setStageId(stage.getId());
        stageService.generateMatches(gm);
        return stage;
    }

    private List<TMatch> matchesOf(Long stageId) {
        return matchMapper.selectList(Wrappers.<TMatch>lambdaQuery()
            .eq(TMatch::getStageId, stageId).orderByAsc(TMatch::getDisplayCol).orderByAsc(TMatch::getDisplayRow));
    }

    private List<TMatchParticipant> slotsOf(List<TMatch> matches) {
        return participantMapper.selectList(Wrappers.<TMatchParticipant>lambdaQuery()
            .in(TMatchParticipant::getMatchId, matches.stream().map(TMatch::getId).toList())
            .orderByAsc(TMatchParticipant::getMatchId).orderByAsc(TMatchParticipant::getDisplaySlotIndex));
    }
}
