package com.wallace.whocool.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wallace.whocool.controller.BackgroundTaskController;
import com.wallace.whocool.security.SessionPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class BackgroundTaskEventsTests {
    @Test
    void eventSourceGetsEmpty429OnlyForOwnerAtLimit() throws Exception {
        var events = new BackgroundTaskEvents();
        var owner = new SessionPrincipal(1, "user", 1);
        for (int index = 0; index < 8; index++) {
            assertThat(events.subscribe(owner.id())).isPresent();
        }
        var controller = new BackgroundTaskController(mock(BackgroundTaskService.class), events);
        MockMvcBuilders.standaloneSetup(controller).build()
                .perform(get("/background-tasks/events").principal(owner).accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().string(""));
        assertThat(events.subscribe(2)).isPresent();
    }
}
