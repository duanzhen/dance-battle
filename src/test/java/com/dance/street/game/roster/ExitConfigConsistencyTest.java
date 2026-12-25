package com.dance.street.game.roster;

import com.dance.street.game.domain.TCompetitor;
import com.dance.street.game.domain.TStage;
import com.dance.street.game.domain.bo.TStageBo;
import com.dance.street.game.domain.bo.TStageRosterBo;
import com.dance.street.game.domain.bo.TStageRosterGroupBo;
import com.dance.street.game.domain.vo.TStageRosterVo;
import com.dance.street.game.domain.vo.TStageVo;
import com.dance.street.game.common.StageConstants;
import com.dance.street.game.common.enums.OutcomeStatusEnum;
import com.dance.street.game.mapper.TCompetitorMapper;
import com.dance.street.game.mapper.TStageMapper;
import com.dance.street.game.mapper.TTournamentMapper;
import com.dance.street.game.domain.TTournament;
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

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 自定义出口配置与中间层名单的一致性。
 *
 * <p>严格规则:上游赛段一旦开赛/结束,它的出口就锁定(不允许再改)。
 * 因此出口一律在<b>上游仍是 DRAFT</b> 时配置,结算后中间层按该规则取人、并随改链重建。</p>
 */
@SpringBootTest(properties = {"app.redis.enabled=false", "app.schema-init.enabled=true"})
class ExitConfigConsistencyTest {

    private static final String DB_PATH = "target/exit-config-consistency.db";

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
    @Autowired private TStageMapper stageMapper;
    @Autowired private StageService stageService;
    @Autowired private StageRosterService rosterGroupService;
    @Autowired private StageRosterService rosterEntryStore;

    /** 开赛前把出口改成「第 1~2 名」并摘掉整单默认:结算后中间层按该规则取人收敛到 2 人。 */
    @Test
    void customExitConfiguredBeforeStartIsHonored() {
        Long tid = newTournament("exit-config");
        TStageVo audition = newStage(tid, "海选", "AUDITION", 0L, 2L, null);
        insertCompetitors(tid, audition.getId(), 4);
        // 上游还是 DRAFT 时配好下游出口(上游开赛后不允许再改它的出口)
        TStageVo round16 = newStage(tid, "16强", "KNOCKOUT", 4L, 2L, audition.getId());
        rosterGroupService.addGroups(round16.getId(), customExit(audition.getId(), 1, 2));
        removeGeneratedDefault(round16.getId(), audition.getId());
        settle(audition.getId());

        assertEquals(2, playerRows(round16.getId()), "自定义出口(第 1~2 名)应把中间层收敛到 2 人");
        assertEquals(4, rosterEntryStore.entriesOf(round16.getId()).size(),
            "座位数仍按计划规模,空位照占号");
    }

    /** 改链后默认边原地跟随新前驱 —— 中间层必须按新来源重建。 */

    // ===== 工具 =====

    private TStageRosterBo customExit(Long sourceStageId, int rankStart, int rankEnd) {
        TStageRosterGroupBo g = new TStageRosterGroupBo();
        g.setSourceStageId(sourceStageId);
        g.setResultFilter(OutcomeStatusEnum.ADVANCE.getCode());
        g.setFillMode("AUTO");
        g.setQuota(0);
        g.setRankStart(rankStart);
        g.setRankEnd(rankEnd);
        TStageRosterBo bo = new TStageRosterBo();
        bo.setSourceStageId(sourceStageId);
        bo.setGroups(List.of(g));
        return bo;
    }

    /** 模拟出口面板"按名次段出口已覆盖第 1 名 → 摘掉系统自动补的默认出口" */
    private void removeGeneratedDefault(Long targetStageId, Long sourceStageId) {
        List<TStageRosterVo> rosters = rosterGroupService.listByTarget(targetStageId);
        List<TStageRosterGroupBo> groups = rosters.get(0).getGroups();
        for (TStageRosterGroupBo g : groups) {
            if (java.util.Objects.equals(g.getSourceStageId(), sourceStageId)
                && (Integer.valueOf(1).equals(g.getGenerated()) || g.getZone() != null)) {
                rosterGroupService.removeGroup(targetStageId, g.getId());
                return;
            }
        }
    }

    private long playerRows(Long stageId) {
        return rosterEntryStore.entriesOf(stageId).stream()
            .filter(e -> StageConstants.SLOT_PLAYER.equals(e.getSlotKind()))
            .count();
    }

    private Long newTournament(String name) {
        TTournament t = new TTournament();
        t.setName(name);
        tournamentMapper.insert(t);
        return t.getId();
    }

    private TStageVo newStage(Long tournamentId, String name, String mode,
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
        bo.setRuleConfig("{\"mode\":\"" + mode + "\",\"knockout\":{\"teamsCount\":" + start
            + ",\"advanceCount\":" + end + ",\"pairingMode\":\"SEED\"}}");
        return stageService.insertByBo(bo);
    }

    private void insertCompetitors(Long tournamentId, Long stageId, int count) {
        for (int i = 1; i <= count; i++) {
            TCompetitor c = new TCompetitor();
            c.setTournamentId(tournamentId);
            c.setStageId(stageId);
            c.setType(0L);
            c.setName("P" + i);
            c.setNumber(String.valueOf(i));
            c.setSeedRank((long) i);
            c.setFinalRank((long) i);
            c.setOutcomeStatus(OutcomeStatusEnum.ADVANCE.getCode());
            competitorMapper.insert(c);
        }
    }

    private void settle(Long stageId) {
        TStage upd = new TStage();
        upd.setId(stageId);
        upd.setStatus(StageConstants.STAGE_SETTLED);
        stageMapper.updateById(upd);
    }

}
