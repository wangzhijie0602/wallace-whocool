package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.DemandMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.DemandModels;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class DemandSummaryService {
    private final ManyibaoAccountMapper accounts;
    private final DemandMapper documents;
    private final DemandCacheService cache;
    private final DemandSummaryCalculator calculator;
    private final DemandSupplierService suppliers;
    private final DemandDeliveryPendingService pending;
    private final MaterialPriceService prices;
    private final org.springframework.transaction.support.TransactionTemplate transactions;
    public DemandSummaryService(ManyibaoAccountMapper accounts,DemandMapper documents,DemandCacheService cache,DemandSummaryCalculator calculator,DemandSupplierService suppliers,DemandDeliveryPendingService pending,org.springframework.transaction.support.TransactionTemplate transactions,MaterialPriceService prices) {
        this.accounts=accounts;this.documents=documents;this.cache=cache;this.calculator=calculator;
        this.suppliers=suppliers;
        this.pending=pending;this.transactions=transactions;this.prices=prices;
    }
    public DemandModels.Summary summarize(long owner,long account,List<String> ids) {
        var before=accounts.find(owner,account);
        if(before==null)throw DemandService.missing();
        if(ids==null || ids.isEmpty() || ids.size()>15000 || new HashSet<>(ids).size()!=ids.size())
            throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_DEMAND_SELECTION","请选择不重复的货单后汇总");
        var selected=documents.documents(owner,account,ids).stream().collect(Collectors.toMap(item->item.remoteId(),Function.identity()));
        if(selected.size()!=ids.size())throw DemandService.missing();
        List<DemandModels.Source> sources=new ArrayList<>();
        for(String id:ids) {
            var initial=selected.get(id);
            var detail=cache.detail(owner,account,id);
            sources.add(new DemandModels.Source(initial.info(),detail.fetchedAt(),initial.rawDetailJson()!=null,detail.detail().lines()));
        }
        DemandService.unchanged(before,accounts.find(owner,account));
        var conversions=documents.conversions();
        var result=calculator.summarize(sources,conversions);
        transactions.executeWithoutResult(status -> {
            DemandService.unchanged(before,accounts.lock(owner,account));
            suppliers.stage(before,sources);
            pending.stage(result);
            prices.observeDemand(owner,account,sources,conversions);
        });
        return result;
    }
}
