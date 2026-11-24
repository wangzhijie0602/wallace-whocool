package com.wallace.whocool.service;

import com.wallace.whocool.entity.ManyibaoAccount;
import java.time.LocalDate;
import java.util.List;
import com.wallace.whocool.vo.DemandModels;
import com.wallace.whocool.vo.PageView;

public interface DemandGateway {
    /** 实时返回指定司机货单的原件，不保存 PDF。 */
    byte[] driverPdf(ManyibaoAccount account, String password, DemandModels.Delivery requested);

    List<DemandModels.Detail> demandDetails(ManyibaoAccount account, String password, DemandModels.Delivery requested);
    PageView<DemandModels.Delivery> demandPage(ManyibaoAccount account, String password, int page);
    PageView<DemandModels.Delivery> driverPage(ManyibaoAccount account,String password,int page,LocalDate startDate,LocalDate endDate);
}
