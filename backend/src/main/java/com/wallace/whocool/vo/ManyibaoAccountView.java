package com.wallace.whocool.vo;

import com.wallace.whocool.entity.ManyibaoAccount;
import java.time.OffsetDateTime;

public record ManyibaoAccountView(long id, String username, String remark,
                                 OffsetDateTime createdAt, OffsetDateTime updatedAt, String storeName, String provinceCode, String cityCode) {
    public static ManyibaoAccountView from(ManyibaoAccount account) {
        return new ManyibaoAccountView(account.id(), account.username(), account.remark(),
                account.createdAt(), account.updatedAt(), null, account.provinceCode(), account.cityCode());
    }
}
