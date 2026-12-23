package com.wallace.whocool.service;

import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.mapper.AiUsageMapper;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 模型调用前独立提交计量。取消、断连或业务回滚都不返还已发起的调用。 */
@Service
public class AiUsageService {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private final AiUsageMapper mapper;
    private final TransactionTemplate transaction;

    public AiUsageService(AiUsageMapper mapper, PlatformTransactionManager manager) {
        this.mapper = mapper;
        transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 扣次和登记使用同一数据库时刻，避免跨重置点记入不同日期。达到上限返回 0。 */
    public int reserve(UUID id, Scope scope, String model, int limit, int resetMinute) {
        return transaction.execute(status -> {
            long owner = scope.owner();
            var started = mapper.lockClock(owner);
            if (started == null) throw new IllegalStateException("计量用户不存在");
            var day = started.atZoneSameInstant(SHANGHAI).minusMinutes(resetMinute).toLocalDate();
            var calls = mapper.calls(owner, day);
            if (limit < 1 || (calls != null && calls >= limit)) return 0;
            int changed = calls == null ? mapper.first(owner, day) : mapper.increment(owner, day, limit);
            if (changed != 1 || mapper.register(id, scope, model, day, started) != 1) {
                throw new IllegalStateException("AI 调用计量失败");
            }
            return 1;
        });
    }

    /** 仅首次结束生效，未上报的令牌数保留为空。 */
    public int finish(UUID id, Integer input, Integer output, long duration, String outcome) {
        return mapper.finish(id, input, output, duration, outcome);
    }
}
