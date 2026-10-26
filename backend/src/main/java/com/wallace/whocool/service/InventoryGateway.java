package com.wallace.whocool.service;

import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.vo.InventoryModels;
import java.util.List;
import com.wallace.whocool.vo.PageView;

/** 采集与盘点工作区分离；当前实现由服务器请求满意堡。 */
public interface InventoryGateway {
    List<InventoryModels.Summary> recent(ManyibaoAccount account, String password);
    PageView<InventoryModels.Summary> page(ManyibaoAccount account, String password, int page);
    InventoryModels.Snapshot detail(ManyibaoAccount account, String password, String remoteId);
}
