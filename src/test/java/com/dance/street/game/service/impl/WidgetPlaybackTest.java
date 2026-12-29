package com.dance.street.game.service.impl;

import com.dance.street.game.common.SnowflakeJson;
import com.dance.street.game.domain.TVisScene;
import com.dance.street.game.domain.TVisWidget;
import com.dance.street.game.mapper.TVisSceneMapper;
import com.dance.street.game.mapper.TVisWidgetMapper;
import org.dromara.common.sse.utils.TournamentSseMessageUtils;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WidgetPlaybackTest {
    @Test
    void playbackOnlyBroadcastsWidgetState() {
        var widgets = mock(TVisWidgetMapper.class);
        var scenes = mock(TVisSceneMapper.class);
        var service = new TVisWidgetServiceImpl(widgets, scenes, null);
        var widget = new TVisWidget();
        widget.setId(9007199254740993L);
        widget.setSceneId(2L);
        widget.setDataConfig("{\"minutes\":5,\"src\":\"private\",\"endAt\":123}");
        var scene = new TVisScene();
        scene.setTournamentId(3L);
        when(widgets.selectById(widget.getId())).thenReturn(widget);
        when(scenes.selectById(2L)).thenReturn(scene);
        for (String type : new String[]{"TIMER", "VIDEO"}) {
            try (var messages = mockStatic(TournamentSseMessageUtils.class)) {
                widget.setType(type);
                if ("TIMER".equals(type)) {
                    service.updateTimerState(widget.getId(), Collections.singletonMap("endAt", null));
                } else {
                    service.updateVideoState(widget.getId(), Map.of("videoPlaying", true));
                }
                var payload = ArgumentCaptor.forClass(String.class);
                messages.verify(() -> TournamentSseMessageUtils.publishToScreens(eq("3"), payload.capture()));
                messages.verifyNoMoreInteractions();
                var json = SnowflakeJson.mapper().readTree(payload.getValue());
                assertEquals("widgetPlayback", json.get("type").asString());
                assertEquals(type, json.get("widgetType").asString());
                assertEquals("2", json.get("sceneId").asString());
                assertEquals("9007199254740993", json.get("widgetId").asString());
                var state = json.get("state");
                if ("TIMER".equals(type)) {
                    assertEquals(2, state.size());
                    assertTrue(state.get("endAt").isNull());
                    assertTrue(state.get("remainMs").isNull());
                } else {
                    assertEquals(4, state.size());
                    assertTrue(state.get("videoPlaying").asBoolean());
                    assertFalse(state.has("src"));
                }
            }
        }
    }
}
