package com.wallace.whocool.service;

import com.wallace.whocool.dto.RenameDemandRecordRequest;
import com.wallace.whocool.dto.RenameInventoryLedgerRequest;
import com.wallace.whocool.dto.RenameSalesRecordRequest;
import com.wallace.whocool.mapper.BusinessActionMapper.Action;
import com.wallace.whocool.mapper.OperatingAlertMapper;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** 只开放单条改名与净销量误报反馈，读写均沿用对应业务模块的范围与版本约束。 */
@Component
class BusinessActionTargets {
    record Target(String id, long version, String period, String value) { }

    private final SalesRecordService sales;
    private final ScrapRecordService scrap;
    private final DemandRecordService demand;
    private final InventoryService inventory;
    private final OperatingAlertMapper alerts;
    private final OperatingAlertService feedback;

    BusinessActionTargets(SalesRecordService sales, ScrapRecordService scrap, DemandRecordService demand,
            InventoryService inventory, OperatingAlertMapper alerts, OperatingAlertService feedback) {
        this.sales = sales;
        this.scrap = scrap;
        this.demand = demand;
        this.inventory = inventory;
        this.alerts = alerts;
        this.feedback = feedback;
    }

    /** 最新以对应列表首条为准。没有唯一可操作的目标时返回空，确认时据此使旧预览失效。 */
    Target current(long owner, long account, String module, String operation) {
        if ("sales".equals(module) && ("DISMISS".equals(operation) || "RESTORE".equals(operation))) {
            var rows = alerts.list(owner, account, module);
            if (rows.size() != 1) return null;
            var row = rows.getFirst();
            if ("RECOVERED".equals(row.state())) return null;
            return new Target(row.id().toString(), row.version(), row.lastDay().toString(),
                    "ACTIVE".equals(row.state()) ? "待核查" : "已标误报");
        }
        if (!"RENAME".equals(operation)) return null;
        return switch (module) {
            case "sales" -> sales.list(owner, account, 1).items().stream().findFirst()
                    .map(r -> new Target(r.id(), r.version(), r.startDate() + " 至 " + r.endDate(), r.name())).orElse(null);
            case "scrap" -> scrap.list(owner, account, 1).items().stream().findFirst()
                    .map(r -> new Target(Long.toString(r.id()), r.version(), r.startDate() + " 至 " + r.endDate(), r.name())).orElse(null);
            case "demand" -> demand.list(owner, account, 1).items().stream().findFirst()
                    .map(r -> new Target(Long.toString(r.id()), r.version(), r.startDate() + " 至 " + r.endDate(), r.name())).orElse(null);
            case "inventory" -> inventory.ledgers(owner, account, 1, 1).items().stream().findFirst()
                    .map(r -> new Target(r.id(), r.version(), r.inventoryDate().toString(), r.name())).orElse(null);
            default -> null;
        };
    }

    /** 仅使用已锁定且通过复核的审计参数，业务层再按版本条件写入。 */
    void apply(long owner, Action a) {
        long account = a.accountId();
        String id = a.targetId();
        long version = a.targetVersion();
        if ("sales".equals(a.module()) && ("DISMISS".equals(a.operation()) || "RESTORE".equals(a.operation()))) {
            feedback.feedback(owner, account, UUID.fromString(id), version, "DISMISS".equals(a.operation()));
            return;
        }
        if (!"RENAME".equals(a.operation())) throw new IllegalArgumentException("未知业务操作");
        switch (a.module()) {
            case "sales" -> sales.rename(owner, account, id, new RenameSalesRecordRequest(version, a.afterValue()));
            case "inventory" -> inventory.rename(owner, account, id, new RenameInventoryLedgerRequest(version, a.afterValue()));
            case "scrap" -> scrap.rename(owner, account, Long.parseLong(id), new RenameDemandRecordRequest(version, a.afterValue()));
            case "demand" -> demand.rename(owner, account, Long.parseLong(id), new RenameDemandRecordRequest(version, a.afterValue()));
            default -> throw new IllegalArgumentException("未知业务模块");
        }
    }
}
