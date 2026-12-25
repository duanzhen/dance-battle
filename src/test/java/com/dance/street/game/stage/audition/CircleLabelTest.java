package com.dance.street.game.stage.audition;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 海选圈展示名:A圈/B圈…Z圈/AA圈,内部 ZONE-k 不变。 */
class CircleLabelTest {

    @Test
    void circleLabelUsesLetters() {
        assertEquals("A圈", AuditionStage.circleLabel(1));
        assertEquals("B圈", AuditionStage.circleLabel(2));
        assertEquals("Z圈", AuditionStage.circleLabel(26));
        assertEquals("AA圈", AuditionStage.circleLabel(27));
        assertEquals("A圈", AuditionStage.circleLabel(0));
    }

    @Test
    void circleNameMatchesCircleLabel() {
        assertEquals("A圈", AuditionStage.circleName(1, 1));
        assertEquals("C圈", AuditionStage.circleName(4, 3));
    }

    @Test
    void circleZoneStaysNumericKey() {
        assertEquals("ZONE-1", AuditionStage.circleZone(1));
        assertEquals("ZONE-4", AuditionStage.circleZone(4));
    }
}
