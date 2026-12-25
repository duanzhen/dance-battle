package com.dance.street.game.stage;

import com.dance.street.game.common.enums.StageModeEnum;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
class HandlerCoverageTest {

    @Autowired
    private StageService stageService;

    @Test
    void everyStageModeHasExactlyOneStageImpl() {
        assertEquals(List.of(), stageService.uncoveredModes());
        for (StageModeEnum mode : StageModeEnum.values()) {
            AbstractStage stage = stageService.stageOf(mode.getCode());
            assertNotNull(stage, mode.getCode());
            assertEquals(mode, stage.mode());
        }
    }

    @Test
    void unknownModeRejected() {
        assertThrows(ServiceException.class, () -> stageService.stageOf("NOT_A_MODE"));
    }
}
