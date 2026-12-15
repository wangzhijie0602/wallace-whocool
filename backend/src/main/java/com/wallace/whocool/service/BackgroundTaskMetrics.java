package com.wallace.whocool.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wallace.whocool.mapper.BackgroundTaskMetricsMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 工作线程指标仅代表当前实例，排队和运行数量来自共享数据库，不按账号拆分。 */
@Component
class BackgroundTaskMetrics {
    private static final Logger log = LoggerFactory.getLogger(BackgroundTaskMetrics.class);
    private final MeterRegistry registry;
    private final BackgroundTaskMetricsMapper mapper;
    private final AtomicLong queued;
    private final AtomicLong running;
    private final AtomicLong oldestSeconds;
    private final Counter rejected;
    private final Counter recovered;
    private final Counter interrupted;
    private ThreadPoolExecutor pool;
    private int capacity;

    BackgroundTaskMetrics(MeterRegistry registry, BackgroundTaskMetricsMapper mapper) {
        this.registry = registry;
        this.mapper = mapper;
        queued = registry.gauge("background.tasks.queued", new AtomicLong());
        running = registry.gauge("background.tasks.running", new AtomicLong());
        oldestSeconds = registry.gauge("background.tasks.oldest.seconds", new AtomicLong());
        rejected = registry.counter("background.tasks.rejected");
        recovered = registry.counter("background.tasks.recovered");
        interrupted = registry.counter("background.tasks.interrupted");
    }

    void bind(ThreadPoolExecutor pool, int capacity) {
        this.pool = pool;
        this.capacity = capacity;
        registry.gauge("background.workers.active", pool, ThreadPoolExecutor::getActiveCount);
        registry.gauge("background.workers.max", pool, ThreadPoolExecutor::getMaximumPoolSize);
        registry.gauge("background.tasks.capacity", this, metrics -> metrics.capacity);
    }

    void reject() {
        rejected.increment();
    }

    void recover(int count) {
        recovered.increment(count);
        log.warn("已重新排队 {} 个租约过期的盘点查询或同步任务", count);
    }

    void interrupt(int count) {
        if (count == 0) return;
        interrupted.increment(count);
        log.warn("有 {} 个后台任务中断，需人工确认后重新发起", count);
    }

    // 定时采样，不在每次抓取指标时访问数据库。仅在有积压时记录摘要，不输出用户或请求内容。
    @Scheduled(fixedDelay = 30000)
    void sample() {
        var sample = mapper.sample();
        queued.set(sample.queued());
        running.set(sample.running());
        oldestSeconds.set(sample.oldestSeconds());
        if (queued.get() > 0) {
            log.info("后台线程 {}/{}，全局排队 {}，运行 {}，容量 {}，最早排队任务提交于 {} 秒前",
                pool.getActiveCount(), pool.getMaximumPoolSize(), queued.get(), running.get(), capacity, oldestSeconds.get());
        }
    }
}
