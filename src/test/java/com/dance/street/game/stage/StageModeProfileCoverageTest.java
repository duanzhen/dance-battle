package com.dance.street.game.stage;

import com.dance.street.game.common.enums.StageModeEnum;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 五种赛制枚举的分类谓词与编码解析测试。
 */
class StageModeProfileCoverageTest {

    @Test
    void flagsStayWithTheFiveModes() {
        StageModeEnum audition = StageModeEnum.AUDITION;
        assertTrue(audition.audition());
        assertTrue(audition.perCompetitor());
        assertFalse(audition.rank());
        assertFalse(audition.knockout());
        assertFalse(audition.arena());

        StageModeEnum rank = StageModeEnum.RANK;
        assertTrue(rank.rank());
        assertTrue(rank.perCompetitor());
        assertFalse(rank.audition());
        assertFalse(rank.knockout());
        assertFalse(rank.arena());

        StageModeEnum knockout = StageModeEnum.KNOCKOUT;
        assertTrue(knockout.knockout());
        assertFalse(knockout.perCompetitor());
        assertFalse(knockout.audition());
        assertFalse(knockout.rank());
        assertFalse(knockout.arena());

        StageModeEnum arena = StageModeEnum.ARENA;
        assertTrue(arena.arena());
        assertFalse(arena.perCompetitor());
        assertFalse(arena.knockout());

        StageModeEnum free = StageModeEnum.FREE_MATCH;
        assertFalse(free.perCompetitor());
        assertFalse(free.audition());
        assertFalse(free.rank());
        assertFalse(free.knockout());
        assertFalse(free.arena());

        for (StageModeEnum mode : StageModeEnum.values()) {
            assertEquals(mode, StageModeEnum.require(mode.getCode()));
        }
        assertNull(StageModeEnum.fromCode(null));
    }

    @Test
    void unknownModeIsRejected() {
        assertThrows(ServiceException.class, () -> StageModeEnum.require("NOT_A_MODE"));
        assertThrows(ServiceException.class, () -> StageModeEnum.require(null));
        assertThrows(ServiceException.class, () -> StageModeEnum.fromCode("NOT_A_MODE"));
    }
}
