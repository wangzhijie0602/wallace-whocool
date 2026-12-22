package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.AiSettingsMapper;
import com.wallace.whocool.vo.AiSettings;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 设置页的读写都要求内置超级管理员，业务调用只在服务内部取快照。 */
@Service
public class AiSettingsService {
    // 单实例部署时配置只通过本服务修改。缓存无过期时间，扩容前须增加跨实例失效通知。
    private volatile SnapshotCache cache = new SnapshotCache();
    private final AiSettingsMapper settings;
    private final AccountAuthorization authorization;
    private final AccessMapper access;
    private final AiSettings defaults;

    public AiSettingsService(AiSettingsMapper settings, AccountAuthorization authorization, AccessMapper access,
            @Value("${app.analysis.daily-call-limit}") int dailyLimit) {
        if (dailyLimit < 1) throw new IllegalArgumentException("AI 每日调用上限必须为正整数");
        this.settings = settings;
        this.authorization = authorization;
        this.access = access;
        this.defaults = new AiSettings(dailyLimit, 1, 4, 900, 0, 0L);
    }

    /** 调用期间使用同一份不可变快照。事务内的读取不使用共享缓存，避免发布未提交数据。 */
    AiSettings current() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) return load();
        return cache.read();
    }

    // 同一批并发未命中只查一次库。失效时替换整个对象，旧查询即使迟到也只能写回旧对象。
    private final class SnapshotCache {
        private AiSettings snapshot;

        private synchronized AiSettings read() {
            if (snapshot == null) snapshot = load();
            return snapshot;
        }
    }

    private AiSettings load() {
        var saved = settings.find();
        return saved == null ? defaults : saved;
    }

    /** 读取全站限制，不暴露模型密钥。 */
    public AiSettings get(long actor) {
        authorization.requireSuperAdmin(actor);
        return current();
    }

    /** 写锁内复核权限，拒绝覆盖旧版本。提交成功后才使本实例缓存失效。 */
    @Transactional
    public AiSettings save(long actor, AiSettings request) {
        access.lockAccessChanges();
        authorization.requireSuperAdmin(actor);
        if (request.userConcurrency() > request.instanceConcurrency()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_AI_LIMIT", "每位用户的并发上限不能超过单实例并发上限");
        }
        int changed = request.version() == 0 ? settings.create(request) : settings.update(request);
        if (changed == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "AI_SETTINGS_CHANGED", "设置已在其他窗口修改，请重新加载后再保存。");
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                cache = new SnapshotCache();
            }
        });
        return load();
    }
}
