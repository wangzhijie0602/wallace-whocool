package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.BusinessActionMapper;
import com.wallace.whocool.mapper.BusinessActionMapper.Action;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class BusinessActionService {
    private final BusinessActionMapper actions;
    private final ManyibaoAccountMapper accounts;
    private final AccountAuthorization authorization;
    private final AccessMapper access;
    private final BusinessIntent intents;
    private final BusinessActionTargets targets;
    private final TransactionTemplate transaction;

    public BusinessActionService(BusinessActionMapper actions, ManyibaoAccountMapper accounts,
            AccountAuthorization authorization, AccessMapper access, BusinessIntent intents,
            BusinessActionTargets targets, PlatformTransactionManager manager) {
        this.actions = actions;
        this.accounts = accounts;
        this.authorization = authorization;
        this.access = access;
        this.intents = intents;
        this.targets = targets;
        this.transaction = new TransactionTemplate(manager);
    }

    /** 仅生成审计快照。可选模型识别在事务外完成，避免网络请求占用门店锁。 */
    public Action preview(long owner, long account, String input, boolean useAi) {
        checkAccount(owner, account);
        var intent = intents.parse(owner, account, input, useAi);
        return transaction.execute(status -> {
            var store = lockAccount(owner, account);
            authorize(owner, intent.module());
            var target = targets.current(owner, account, intent.module(), intent.operation());
            if (target == null || intent.value().equals(target.value())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "NO_ACTION_TARGET", "没有可操作的记录，或已是目标状态");
            }
            UUID id = UUID.randomUUID();
            actions.insert(owner, new Action(id, account, store.username(), store.updatedAt(), intent.module(),
                    intent.operation(), target.id(), target.version(), target.period(), target.value(), intent.value(),
                    "PENDING", null, null, null));
            return actions.lock(owner, account, id);
        });
    }

    /** 确认和取消共用锁顺序及事务，终态直接回放，凭据不可重复执行或跨店复用。 */
    @Transactional
    public Action decide(long owner, long account, UUID id, boolean confirm) {
        var store = lockAccount(owner, account);
        var action = actions.lock(owner, account, id);
        if (action == null) throw new ApiException(HttpStatus.NOT_FOUND, "ACTION_NOT_FOUND", "找不到该操作预览");
        authorize(owner, action.module());
        if (!"PENDING".equals(action.state())) return action;

        String state = "CANCELLED";
        if (confirm) {
            var expected = new BusinessActionTargets.Target(action.targetId(), action.targetVersion(),
                    action.period(), action.beforeValue());
            if (store.username().equals(action.username()) && action.accountUpdatedAt().isEqual(store.updatedAt())
                    && expected.equals(targets.current(owner, account, action.module(), action.operation()))) {
                targets.apply(owner, action);
                state = "EXECUTED";
            } else {
                state = "STALE";
            }
        }
        if (actions.finish(owner, account, id, state) != 1) {
            throw new ApiException(HttpStatus.CONFLICT, "ACTION_CONFLICT", "操作状态已变化，请刷新记录");
        }
        return actions.lock(owner, account, id);
    }

    /** 最近二十条中仅返回本人当前仍有权限查看的操作。 */
    public List<Action> history(long owner, long account) {
        checkAccount(owner, account);
        var permissions = access.findUserPermissions(owner);
        return actions.recent(owner, account).stream().filter(a -> permissions.contains(a.module() + ":access")).toList();
    }

    private void checkAccount(long owner, long account) {
        authorization.requireAuthority(owner, "ai:use");
        if (accounts.findView(owner, account) == null) throw DemandService.missing();
    }

    private ManyibaoAccount lockAccount(long owner, long account) {
        var store = accounts.lock(owner, account);
        if (store == null) throw DemandService.missing();
        return store;
    }

    private void authorize(long owner, String module) {
        authorization.requireAuthority(owner, "ai:use");
        authorization.requireAuthority(owner, module + ":access");
    }
}
