package com.dance.street.game.roster;

import com.dance.street.game.domain.bo.TStageRosterGroupBo;
import com.dance.street.game.roster.RosterProjector;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 边类型口径(AUTO/MANUAL/STREAM)的纯函数测试。 */
class RosterEdgeRulesTest {

    private static TStageRosterGroupBo edge(String fill, Long source) {
        TStageRosterGroupBo g = new TStageRosterGroupBo();
        g.setFillMode(fill);
        g.setSourceStageId(source);
        return g;
    }

    @Test
    void edgeKinds() {
        assertTrue(RosterProjector.isAutoEdge(edge("AUTO", 1L)));
        assertFalse(RosterProjector.isAutoEdge(edge("AUTO", null)));
        assertFalse(RosterProjector.isAutoEdge(edge("MANUAL", 1L)));
        assertFalse(RosterProjector.isAutoEdge(edge("STREAM", null)));
        assertTrue(RosterProjector.isManualEdge(edge("MANUAL", null)));
    }

    @Test
    void readinessCountsAutoAndManualWithSourceButNotStream() {
        assertTrue(RosterProjector.countsForReadiness(edge("AUTO", 1L)));
        assertTrue(RosterProjector.countsForReadiness(edge("MANUAL", 1L)));
        assertFalse(RosterProjector.countsForReadiness(edge("MANUAL", null)));
        assertFalse(RosterProjector.countsForReadiness(edge("STREAM", 1L)));
    }

    @Test
    void multiEntryIsDecidedByEdgeEntitiesAndIgnoresManualEdges() {
        TStageRosterGroupBo a = edge("AUTO", 1L);
        TStageRosterGroupBo b = edge("AUTO", 2L);
        TStageRosterGroupBo m = edge("MANUAL", 3L);
        assertFalse(RosterProjector.isMultiEntry(List.of(a)));
        assertFalse(RosterProjector.isMultiEntry(List.of(a, m)));
        assertTrue(RosterProjector.isMultiEntry(List.of(a, b)));
        assertTrue(RosterProjector.isMultiEntry(List.of(a, b, m)));
        assertFalse(RosterProjector.isMultiEntry(List.of(edge("STREAM", null))));
        assertEquals(List.of(a), RosterProjector.entryEdges(List.of(a, m)));
        assertTrue(RosterProjector.hasManualEdge(List.of(a, m)));
        assertFalse(RosterProjector.hasManualEdge(List.of(a, b)));
    }
}
