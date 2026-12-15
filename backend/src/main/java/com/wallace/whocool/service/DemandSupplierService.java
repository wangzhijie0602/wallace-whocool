package com.wallace.whocool.service;

import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.DemandModels;
import java.util.*;
import com.wallace.whocool.mapper.DemandSupplierMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 新货单按配送编码补齐供应商资料，旧货单仍使用服务端已校验的物料 ID。 */
@Service
public class DemandSupplierService {
    private final DemandSupplierMapper mapper;
    private final ManyibaoAccountMapper accounts;
    public DemandSupplierService(DemandSupplierMapper mapper,ManyibaoAccountMapper accounts) {this.mapper=mapper;this.accounts=accounts;}
    private record Candidate(DemandModels.Line line,DemandModels.Delivery info) {}
    @Transactional
    public void stage(ManyibaoAccount account,List<DemandModels.Source> sources) {
        var candidates=new TreeMap<String,Candidate>();
        var deliveryCandidates=new TreeMap<String,Candidate>();
        sources.stream().sorted(Comparator.comparing((DemandModels.Source source)->source.info().deliverDate()).reversed()
                .thenComparing(source->source.info().id())).forEach(source->{
            for (var line : source.lines()) {
                if (source.info().usesDriverDetails()) {
                    deliveryCandidates.putIfAbsent(line.code(),new Candidate(line,source.info()));
                } else if (!line.materialId().isBlank() && !line.materialId().equals("0")) {
                    candidates.putIfAbsent(line.materialId(),new Candidate(line,source.info()));
                }
            }
        });
        if(candidates.isEmpty() && deliveryCandidates.isEmpty())return;
        DemandService.unchanged(account,accounts.lock(account.ownerId(),account.id()));
        mapper.lockPending();
        if (!deliveryCandidates.isEmpty()) stageDeliverySuppliers(deliveryCandidates);
        for(var entry:candidates.entrySet()) {
            var line=entry.getValue().line();var info=entry.getValue().info();
            String supplier=line.supplierName().isBlank()?info.supplierName():line.supplierName();
            mapper.stage(entry.getKey(), line.name(), supplier, info.storeName(), info.deliverDate().toString(), info.billNo());
        }
    }

    private void stageDeliverySuppliers(Map<String,Candidate> candidates) {
        var args = candidates.entrySet().stream().map(entry -> {
            var candidate = entry.getValue();
            var info = candidate.info();
            return new DemandSupplierMapper.Supplier(info.storeName(), info.deliverDate().toString(), info.billNo(),
                entry.getKey(), candidate.line().name());
        }).toList();
        // 分批绑定，避免大批货单超过数据库单条语句的参数上限。
        for (int start = 0; start < args.size(); start += 500) {
            mapper.stageDelivery(args.subList(start, Math.min(start + 500, args.size())));
        }
    }
}
