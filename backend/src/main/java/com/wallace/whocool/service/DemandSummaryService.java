package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.DemandMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.DemandModels;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class DemandSummaryService {
    private final ManyibaoAccountMapper accounts;
    private final DemandMapper documents;
    private final DemandCacheService cache;
    private final DemandSummaryCalculator calculator;
    private final DemandSupplierService suppliers;
    private final DemandDeliveryPendingService pending;
    private final MaterialPriceService prices;
    private final DemandLedgerService ledgers;
    private final DemandRecordService records;
    private final TransactionTemplate transactions;
    public DemandSummaryService(ManyibaoAccountMapper accounts, DemandMapper documents, DemandCacheService cache,
            DemandSummaryCalculator calculator, DemandSupplierService suppliers, DemandDeliveryPendingService pending,
            TransactionTemplate transactions, MaterialPriceService prices, DemandLedgerService ledgers,
            DemandRecordService records) {
        this.accounts=accounts;this.documents=documents;this.cache=cache;this.calculator=calculator;
        this.suppliers=suppliers;
        this.pending=pending;this.transactions=transactions;this.prices=prices;this.ledgers=ledgers;this.records=records;
    }
    private record Selection(ManyibaoAccount account,List<DemandModels.Source> sources) { }
    record SavedSnapshot(DemandModels.Snapshot snapshot, Long recordId, DemandReportService.Result reported) { }

    public DemandModels.Ledger ledger(long owner,long account,List<String> ids) {
        return ledgers.build(readSelection(owner,account,ids).sources());
    }

    private Selection readSelection(long owner,long account,List<String> ids) {
        var before=accounts.find(owner,account);
        if(before==null)throw DemandService.missing();
        if(ids==null || ids.isEmpty() || ids.size()>15000 || new HashSet<>(ids).size()!=ids.size())
            throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_DEMAND_SELECTION","请选择不重复的货单后汇总");
        var selected=documents.documents(owner,account,ids).stream().collect(Collectors.toMap(item->item.remoteId(),Function.identity()));
        if(selected.size()!=ids.size())throw DemandService.missing();
        // 先读司机主单，避免重复的 XC 再请求旧接口。
        var driverDetails=new HashMap<String,DemandModels.CachedDetail>();
        Set<List<String>> driverChildren=new HashSet<>();
        for (String id : ids) {
            var info=selected.get(id).info();
            if (!info.usesDriverDetails()) continue;
            var detail=cache.detail(owner,account,id);
            driverDetails.put(id,detail);
            for (var line : detail.detail().lines()) driverChildren.add(childKey(info,line.deliveryBillNo()));
        }
        List<DemandModels.Source> sources=new ArrayList<>();
        for (String id : ids) {
            var initial=selected.get(id);
            var info=initial.info();
            var detail=driverDetails.get(id);
            if (detail==null) {
                if (driverChildren.contains(childKey(info,info.billNo()))) continue;
                detail=cache.detail(owner,account,id);
            }
            sources.add(new DemandModels.Source(info,detail.fetchedAt(),initial.rawDetailJson()!=null || detail.shared(),detail.detail().lines()));
        }
        DemandService.unchanged(before,accounts.find(owner,account));
        return new Selection(before,sources);
    }

    private List<String> childKey(DemandModels.Delivery info,String childBill) {
        return List.of(info.storeId(),info.deliverDate().toString(),childBill);
    }

    public DemandModels.Summary summarize(long owner,long account,List<String> ids) {
        return summarize(owner,account,ids,false).snapshot().summary();
    }

    DemandReportService.Result reportUnmatched(long owner, long account, List<String> ids) {
        var counts = summarize(owner, account, ids, false).reported();
        // 旧接口从自动上报后的结果计数，新增草稿也归在已处理项，不再进行第二轮写入。
        return new DemandReportService.Result(0, counts.reportedCount() + counts.existingCount());
    }

    public DemandModels.Summary summarizeAndSave(long owner,long account,List<String> ids) {
        return snapshotAndSave(owner,account,ids).snapshot().summary();
    }

    SavedSnapshot snapshotAndSave(long owner,long account,List<String> ids) {
        return summarize(owner,account,ids,true);
    }

    private SavedSnapshot summarize(long owner,long account,List<String> ids,boolean save) {
        var selection=readSelection(owner,account,ids);
        var before=selection.account();
        var sources=selection.sources();
        var conversions=documents.conversions();
        var result=calculator.summarize(sources,conversions);
        return transactions.execute(status -> {
            DemandService.unchanged(before,accounts.lock(owner,account));
            suppliers.stage(before,sources);
            var reported = pending.stage(result);
            prices.observeDemand(sources,conversions);
            var snapshot = new DemandModels.Snapshot(result, save ? ledgers.build(sources) : null);
            return new SavedSnapshot(snapshot, save ? records.save(before, snapshot) : null, reported);
        });
    }
}
