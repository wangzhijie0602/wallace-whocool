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
    private ManyibaoHttpExchange() { }

    static <T> HttpResponse<T> send(HttpClient client,HttpRequest request,HttpResponse.BodyHandler<T> handler)
            throws IOException,InterruptedException {
        long timeout=request.timeout().orElseThrow().toNanos();
        var pending=client.sendAsync(request,handler);
        try {
            return pending.get(timeout,TimeUnit.NANOSECONDS);
        } catch(TimeoutException error) {
            pending.cancel(true);
            throw new HttpTimeoutException("HTTP exchange timed out");
        } catch(InterruptedException error) {
            pending.cancel(true);
            throw error;
        } catch(ExecutionException error) {
            if(error.getCause() instanceof IOException io) throw io;
            if(error.getCause() instanceof RuntimeException runtime) throw runtime;
            if(error.getCause() instanceof Error fatal) throw fatal;
            throw new IOException("HTTP exchange failed",error.getCause());
        }
    }
}
