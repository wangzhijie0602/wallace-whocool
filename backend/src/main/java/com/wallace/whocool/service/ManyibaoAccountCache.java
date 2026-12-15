package com.wallace.whocool.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 每个账号独占自己的状态。等待者也持有引用，避免淘汰后同一账号出现两把锁。 */
final class ManyibaoAccountCache<T> {
    private final LinkedHashMap<Long, Slot<T>> slots = new LinkedHashMap<>(16, 0.75f, true);
    private final int capacity;
    private final Supplier<T> factory;
    private final Consumer<T> dispose;
    private boolean closed;

    private static final class Slot<T> {
        final ReentrantLock lock = new ReentrantLock(true);
        final T state;
        int references;

        Slot(T state) {
            this.state = state;
        }
    }

    ManyibaoAccountCache(int capacity, Supplier<T> factory, Consumer<T> dispose) {
        this.capacity = capacity;
        this.factory = factory;
        this.dispose = dispose;
    }

    Lease acquire(long id) throws InterruptedException {
        Slot<T> slot;
        synchronized (this) {
            if (closed) throw new IllegalStateException("账号缓存已关闭");
            slot = slots.computeIfAbsent(id, ignored -> new Slot<>(factory.get()));
            slot.references++;
        }
        try {
            slot.lock.lockInterruptibly();
            return new Lease(slot);
        } catch (InterruptedException error) {
            release(slot);
            throw error;
        }
    }

    synchronized T current(long id) {
        Slot<T> slot = slots.get(id);
        if (slot == null || !slot.lock.isHeldByCurrentThread()) {
            throw new IllegalStateException("未持有账号锁");
        }
        return slot.state;
    }

    // 只清理无人持有的状态，不能在其他线程更新会话时回收其凭据。
    synchronized void visitIdle(Consumer<T> visitor) {
        for (Slot<T> slot : slots.values()) {
            if (slot.references == 0) visitor.accept(slot.state);
        }
    }

    void shutdown() {
        List<T> retired;
        synchronized (this) {
            closed = true;
            retired = trim();
        }
        retired.forEach(dispose);
    }

    private void release(Slot<T> slot) {
        List<T> retired;
        synchronized (this) {
            slot.references--;
            retired = trim();
        }
        // 关闭网络客户端不占用缓存锁，其他账号仍可借用连接。
        retired.forEach(dispose);
    }

    // 满载时允许在途账号临时超过缓存上限，归还后再淘汰，不能关闭正在发送的连接。
    private List<T> trim() {
        int limit = closed ? 0 : capacity;
        if (slots.size() <= limit) return List.of();
        List<T> retired = new ArrayList<>();
        var iterator = slots.values().iterator();
        while (slots.size() > limit && iterator.hasNext()) {
            Slot<T> slot = iterator.next();
            if (slot.references == 0) {
                iterator.remove();
                retired.add(slot.state);
            }
        }
        return retired;
    }

    final class Lease implements AutoCloseable {
        private final Slot<T> slot;

        private Lease(Slot<T> slot) {
            this.slot = slot;
        }

        @Override
        public void close() {
            slot.lock.unlock();
            release(slot);
        }
    }
}
