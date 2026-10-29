package com.wallace.whocool.service;

import java.util.List;
import org.springframework.stereotype.Service;

/** 兼容旧客户端；网页汇总流程已自动上报，重复调用只返回已有记录。 */
@Service
public class DemandReportService {
    private final DemandSummaryService summaries;
    private final DemandDeliveryPendingService pending;
    public DemandReportService(DemandSummaryService summaries,DemandDeliveryPendingService pending) {
        this.summaries=summaries;this.pending=pending;
    }
    public record Result(int reportedCount,int existingCount) {}
    public Result report(long owner,long account,List<String> ids) {
        return pending.stage(summaries.summarize(owner,account,ids));
    }
}
