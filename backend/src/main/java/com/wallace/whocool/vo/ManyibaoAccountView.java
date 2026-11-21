package com.wallace.whocool.vo;

import com.wallace.whocool.entity.ManyibaoAccount;
import java.time.OffsetDateTime;

/** 对外公开的满意堡账号资料。未查询到门店名或仅选择省份时，相应字段为 null。 */
public record ManyibaoAccountView(long id, String username, String remark,
        OffsetDateTime createdAt, OffsetDateTime updatedAt, String storeName, String provinceCode, String cityCode) {
    public static ManyibaoAccountView from(ManyibaoAccount account) {
        return new ManyibaoAccountView(account.id(), account.username(), account.remark(),
                account.createdAt(), account.updatedAt(), null, account.provinceCode(), account.cityCode());
    }

    public ManyibaoAccountView withStoreName(String name) {
        return new ManyibaoAccountView(id, username, remark, createdAt, updatedAt, name, provinceCode, cityCode);
    }
}
