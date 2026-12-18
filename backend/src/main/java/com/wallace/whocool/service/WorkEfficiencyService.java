package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.SalesRecordMapper;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.ScheduleModels;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkEfficiencyService {
    /** 只有显式选定排班或门店才读取对应模块。工时表没有门店外键，不能从部门、文件名或当前门店推断。 */
    public record Request(long version, String scheduleId, Long scheduleVersion, Long accountId,
            boolean confirmed, boolean explain) { }

    /** 销售来源编号只供本地复核，不进入模型。 */
    public record Summary(Facts facts, String salesId) { }

    private final WorkHoursService hours;
    private final ScheduleService schedules;
    private final ManyibaoAccountMapper accounts;
    private final SalesRecordMapper records;
    private final SalesRecordService sales;
    private final AccountAuthorization authorization;

    public WorkEfficiencyService(WorkHoursService hours, ScheduleService schedules, ManyibaoAccountMapper accounts,
            SalesRecordMapper records, SalesRecordService sales, AccountAuthorization authorization) {
        this.hours = hours;
        this.schedules = schedules;
        this.accounts = accounts;
        this.records = records;
        this.sales = sales;
        this.authorization = authorization;
    }

    /** 在同一快照内复核本人记录、所选模块权限和版本，模型调用在事务外执行。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Summary summarize(long owner, String id, Request request) {
        authorization.requireAuthority(owner, "ai:use");
        authorization.requireAuthority(owner, "work-hours:access");
        var detail = hours.get(owner, id);
        var record = detail.record();
        if (record.version() != request.version()) throw changed();
        ScheduleModels.Content schedule = null;
        if (request.scheduleId() != null) {
            authorization.requireAuthority(owner, "schedules:access");
            var selected = schedules.get(owner, request.scheduleId());
            var plan = selected.record();
            if (request.scheduleVersion() == null || request.scheduleVersion() != plan.version()
                    || !"PUBLISHED".equals(plan.status()) || plan.startDate().isAfter(record.startDate())
                    || plan.endDate().isBefore(record.endDate())) throw changed();
            schedule = selected.content();
        }
        String source = null;
        BigDecimal net = null;
        if (request.accountId() != null) {
            authorization.requireAuthority(owner, "sales:access");
            long account = request.accountId();
            if (!request.confirmed()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "UNCONFIRMED_STORE", "请先确认工时覆盖所选门店及完整营业期间");
            }
            if (accounts.findView(owner, account) == null) throw DemandService.missing();
            source = records.latestPeriod(owner, account, record.startDate(), record.endDate());
            if (source != null) {
                var saved = records.detail(owner, account, source);
                // 日期范围即使相同，末日尚未结束时获取的原件也可能只包含部分销量。
                if (saved.fetchedAt().atZoneSameInstant(ZoneId.of("Asia/Shanghai")).toLocalDate().isAfter(record.endDate())) {
                    var rows = sales.analysisRows(saved);
                    if (!rows.isEmpty()) net = rows.stream().map(row -> row.quantity()).reduce(BigDecimal.ZERO, BigDecimal::add);
                }
            }
        }
        return new Summary(WorkEfficiencyAnalysis.summarize(detail.calculation(), schedule, request.accountId() != null,
                net, LocalDate.now(ZoneId.of("Asia/Shanghai"))), source);
    }

    /** 报告与所选快照不再一致时禁止展示过时解读。 */
    public static ApiException changed() {
        return new ApiException(HttpStatus.CONFLICT, "HOURS_SOURCE_CHANGED", "请刷新工时，确认排班已发布并覆盖完整期间，重新核对来源");
    }
}
