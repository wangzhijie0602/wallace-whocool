package com.wallace.whocool.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wallace.whocool.controller.BackgroundTaskController;
import com.wallace.whocool.security.SessionPrincipal;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class BackgroundTaskEventsTests {
    @Test
    void slowStreamDoesNotBlockTaskOrAnotherSubscriber() throws Exception {
        var events = spy(new BackgroundTaskEvents());
        var slow = mock(SseEmitter.class);
        var fast = mock(SseEmitter.class);
        doReturn(slow, fast).when(events).createEmitter();
        events.subscribe(1);
        events.subscribe(2);
        var writing = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var delivered = new CountDownLatch(1);
        doAnswer(call -> {
            writing.countDown();
            release.await(5, TimeUnit.SECONDS);
            return null;
        }).when(slow).send(any(SseEmitter.SseEventBuilder.class));
        doAnswer(call -> {
            delivered.countDown();
            return null;
        }).when(fast).send(any(SseEmitter.SseEventBuilder.class));
        try {
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(2),
                    () -> events.changed(1));
            assertThat(writing.await(2, TimeUnit.SECONDS)).isTrue();
            events.changed(2);
            assertThat(delivered.await(2, TimeUnit.SECONDS)).isTrue();
        } finally {
            release.countDown();
            events.shutdown();
        }
    }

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
