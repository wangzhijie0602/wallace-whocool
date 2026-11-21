package com.wallace.whocool.service;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** JDK 的请求超时不覆盖完整响应正文；额外限制整个交换，防止代理拖住读取。 */
final class ManyibaoHttpExchange {
    private ManyibaoHttpExchange() {
    }

    static <T> HttpResponse<T> send(HttpClient client, HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws IOException, InterruptedException {
        long timeout = request.timeout().orElseThrow().toNanos();
        var pending = client.sendAsync(request, handler);
        try {
            return pending.get(timeout, TimeUnit.NANOSECONDS);
        } catch (TimeoutException error) {
            pending.cancel(true);
            throw new HttpTimeoutException("HTTP exchange timed out");
        } catch (InterruptedException error) {
            pending.cancel(true);
            throw error;
        } catch (ExecutionException error) {
            // 调用方需要原始 IO 异常类型来区分响应超限和可重试的连接异常。
            Throwable cause = error.getCause();
            if (cause instanceof IOException io) {
                throw io;
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error fatal) {
                throw fatal;
            }
            throw new IOException("HTTP exchange failed", cause);
        }
    }
}
