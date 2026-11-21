package com.wallace.whocool.service;

import java.util.List;
import org.springframework.stereotype.Service;

/** 兼容旧客户端；网页汇总流程已自动上报，重复调用只返回已有记录。 */
@Service
public class DemandReportService {
    private final DemandSummaryService summaries;

    public DemandReportService(DemandSummaryService summaries) {
        this.summaries = summaries;
    }

    public record Result(int reportedCount, int existingCount) {}

    /** 按旧客户端约定返回自动上报后的已处理数量。 */
    public Result report(long owner, long account, List<String> ids) {
        return summaries.reportUnmatched(owner, account, ids);
    }
}
