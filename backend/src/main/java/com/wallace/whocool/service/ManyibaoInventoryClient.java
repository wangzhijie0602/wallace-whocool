package com.wallace.whocool.service;

import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.vo.InventoryModels;
import com.wallace.whocool.vo.PageView;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class ManyibaoInventoryClient implements InventoryGateway {
    public static final String LOGIN = ManyibaoClient.LOGIN;
    public static final String PROFILE = ManyibaoClient.PROFILE;
    public static final String LIST = ManyibaoClient.LIST;
    public static final String DETAIL = ManyibaoClient.DETAIL;
    private final ManyibaoClient client;

    @Autowired
    public ManyibaoInventoryClient(ManyibaoClient client) { this.client = client; }

    public ManyibaoInventoryClient(JsonMapper json, String baseUrl, String passportKey, long intervalMillis) {
        this(new ManyibaoClient(json, baseUrl, passportKey, intervalMillis));
    }

    @Override public List<InventoryModels.Summary> recent(ManyibaoAccount account, String password) {
        return client.recent(account, password);
    }
    @Override public PageView<InventoryModels.Summary> page(ManyibaoAccount account, String password, int page) {
        return client.page(account, password, page);
    }
    @Override public InventoryModels.Snapshot detail(ManyibaoAccount account, String password, String remoteId) {
        return client.detail(account, password, remoteId);
    }
    public String signedQuery(long epochSecond) { return client.signedQuery(epochSecond); }
}
