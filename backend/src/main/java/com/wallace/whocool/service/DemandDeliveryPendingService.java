package com.wallace.whocool.service;

import com.wallace.whocool.vo.DemandModels;
import java.util.TreeMap;
import com.wallace.whocool.mapper.DemandDeliveryPendingMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class DemandDeliveryPendingService {
    private final DemandDeliveryPendingMapper mapper;
    private final TransactionTemplate transactions;
    public DemandDeliveryPendingService(DemandDeliveryPendingMapper mapper, TransactionTemplate transactions) {
        this.mapper = mapper;
        this.transactions = transactions;
    }

    /** 按货单上的配送编码和单位暂存待核对规格，已有草稿和正式规格优先。 */
    public DemandReportService.Result stage(DemandModels.Summary summary) {
        var candidates = new TreeMap<String, DemandModels.Goods>();
        for (var row : summary.goods()) {
            String status = row.mapping().status();
            // 实际配送单位是必填业务键，缺失时保留汇总提示，避免创建无法补齐的草稿。
            if (!row.unit().isBlank() && (status.equals("配送编码未匹配") || status.startsWith("配送单位不一致："))) {
                candidates.putIfAbsent(row.code() + "\u0000" + row.unit(), row);
            }
        }
        if (candidates.isEmpty()) {
            return new DemandReportService.Result(0, 0);
        }

        return transactions.execute(status -> {
            mapper.lockPending();
            int added = 0;
            for (var row : candidates.values()) {
                // 在锁内复查当前资料。只有该编码已有规格一致指向同一个物料时才预填。
                added += mapper.stage(row.code(), row.name(), row.specification(), row.unit());
            }
            return new DemandReportService.Result(added, candidates.size() - added);
        });
    }
}
