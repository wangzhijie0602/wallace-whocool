package com.wallace.whocool.service;

import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.ScrapModels;

public interface ScrapGateway {
    PageView<ScrapModels.Bill> page(ManyibaoAccount account,String password,int page);
    ScrapModels.Detail detail(ManyibaoAccount account,String password,ScrapModels.Bill bill);
    ScrapModels.Catalog catalog(ManyibaoAccount account,String password);
}
