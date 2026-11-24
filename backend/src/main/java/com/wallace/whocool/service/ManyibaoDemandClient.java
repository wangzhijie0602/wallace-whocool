package com.wallace.whocool.service;

import com.wallace.whocool.entity.ManyibaoAccount;
import java.time.LocalDate;
import java.util.List;
import com.wallace.whocool.vo.DemandModels;
import com.wallace.whocool.vo.PageView;
import org.springframework.stereotype.Component;

@Component
public class ManyibaoDemandClient implements DemandGateway {
    private final ManyibaoClient client;
    public ManyibaoDemandClient(ManyibaoClient client) { this.client = client; }
    @Override
    public byte[] driverPdf(ManyibaoAccount account, String password, DemandModels.Delivery requested) {
        return client.driverPdf(account, password, requested);
    }

    @Override public List<DemandModels.Detail> demandDetails(ManyibaoAccount account, String password, DemandModels.Delivery requested) {
        return client.demandDetails(account,password,requested);
    }
    @Override public PageView<DemandModels.Delivery> driverPage(ManyibaoAccount account,String password,int page,LocalDate startDate,LocalDate endDate) {
        return client.driverPage(account,password,page,startDate,endDate);
    }
    @Override public PageView<DemandModels.Delivery> demandPage(ManyibaoAccount account, String password, int page) {
        return client.demandPage(account, password, page);
    }
}
