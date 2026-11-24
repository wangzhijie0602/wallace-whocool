package com.wallace.whocool.service;

import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.ScrapModels;
import java.time.LocalDate;

public interface ScrapGateway {
    /** 起止日均包含在查询范围内，两个参数均为 {@code null} 时查询全部记录。 */
    PageView<ScrapModels.Bill> page(ManyibaoAccount account, String password, int page, LocalDate startDate, LocalDate endDate);
    ScrapModels.Detail detail(ManyibaoAccount account,String password,ScrapModels.Bill bill);
    ScrapModels.Catalog catalog(ManyibaoAccount account,String password);
}
