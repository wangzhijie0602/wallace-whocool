package com.wallace.whocool.service;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.Flow;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class LimitedHttpBodyTests {
    @Test
    void keepsTheSizeLimitErrorWhenCancelAlsoReportsAnError() {
        var subscriber = new LimitedHttpBody(3);
        var subscription = mock(Flow.Subscription.class);
        doAnswer(invocation -> {
            subscriber.onError(new IOException("Cancelled"));
            return null;
        }).when(subscription).cancel();

        subscriber.onSubscribe(subscription);
        subscriber.onNext(List.of(ByteBuffer.wrap(new byte[] {1, 2})));
        subscriber.onNext(List.of(ByteBuffer.wrap(new byte[] {3, 4})));
        subscriber.onNext(List.of(ByteBuffer.wrap(new byte[] {5})));
        subscriber.onComplete();

        assertThatThrownBy(() -> subscriber.getBody().toCompletableFuture().join())
                .hasCauseInstanceOf(LimitedHttpBody.LimitExceeded.class);
        verify(subscription, times(2)).request(1);
        verify(subscription).cancel();
    }

    @Test
    void acceptsABodyAtTheSizeLimit() {
        var subscriber = new LimitedHttpBody(3);
        subscriber.onSubscribe(mock(Flow.Subscription.class));
        subscriber.onNext(List.of(ByteBuffer.wrap(new byte[] {1}), ByteBuffer.wrap(new byte[] {2, 3})));
        subscriber.onComplete();

        assertThat(subscriber.getBody().toCompletableFuture().join()).containsExactly((byte) 1, (byte) 2, (byte) 3);
    }
}
