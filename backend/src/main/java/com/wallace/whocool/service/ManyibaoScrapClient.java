package com.wallace.whocool.service;

import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.ScrapModels;
import org.springframework.stereotype.Component;

@Component
public class ManyibaoScrapClient implements ScrapGateway {
    private final ManyibaoClient client;
    public ManyibaoScrapClient(ManyibaoClient client) { this.client=client; }
    public PageView<ScrapModels.Bill> page(ManyibaoAccount account,String password,int page) { return client.scrapPage(account,password,page); }
    public ScrapModels.Detail detail(ManyibaoAccount account,String password,ScrapModels.Bill bill) { return client.scrapDetail(account,password,bill); }
    public ScrapModels.Catalog catalog(ManyibaoAccount account,String password) { return client.scrapCatalog(account,password); }
}
