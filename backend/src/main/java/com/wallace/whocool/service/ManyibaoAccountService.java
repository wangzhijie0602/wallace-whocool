package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.SaveManyibaoAccountRequest;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.InventoryMapper;
import com.wallace.whocool.vo.ManyibaoAccountView;
import com.wallace.whocool.vo.PageView;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class ManyibaoAccountService {
    private final ManyibaoAccountMapper accounts;
    private final ManyibaoPasswordCipher cipher;
    private final InventoryMapper inventory;
    private final ChinaRegions regions;

    public ManyibaoAccountService(ManyibaoAccountMapper accounts, ManyibaoPasswordCipher cipher, InventoryMapper inventory, ChinaRegions regions) {
        this.accounts = accounts;
        this.cipher = cipher;
        this.inventory = inventory;
        this.regions = regions;
    }

    @Transactional(readOnly = true)
    public PageView<ManyibaoAccountView> list(long owner, int page, int size, String query) {
        // 按字面量搜索，避免账号中的 % 和 _ 被当成通配符。
        String search = "%" + query.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        var pageAccounts = accounts.list(owner, search, size, (long) (page - 1) * size);
        var stores = pageAccounts.isEmpty() ? java.util.Map.<Long,String>of() : inventory.stores(owner, pageAccounts.stream().map(ManyibaoAccount::id).toList()).stream()
                .collect(Collectors.toMap(com.wallace.whocool.vo.InventoryModels.AccountStore::accountId,com.wallace.whocool.vo.InventoryModels.AccountStore::storeName));
        return new PageView<>(pageAccounts.stream().map(item -> new ManyibaoAccountView(item.id(),item.username(),item.remark(),item.createdAt(),item.updatedAt(),stores.get(item.id()),item.provinceCode(),item.cityCode())).toList(), accounts.count(owner, search), page, size);
    }

    @Transactional
    public ManyibaoAccountView save(long owner, Long id, SaveManyibaoAccountRequest body) {
        ManyibaoAccount previous = id == null ? null : accounts.lock(owner, id);
        if (id != null && previous == null) throw missing();
        if (previous != null && !previous.username().equals(body.username()) && accounts.hasInventory(owner, id))
            throw new ApiException(HttpStatus.CONFLICT, "MANYIBAO_ACCOUNT_HAS_INVENTORY", "此账号已有盘点数据，请另添加满意堡账号，不能修改登录账号");
        if (previous != null && !previous.username().equals(body.username()) && accounts.hasDemand(owner,id))
            throw new ApiException(HttpStatus.CONFLICT,"MANYIBAO_ACCOUNT_HAS_DEMAND","此账号已有货单缓存，请另添加满意堡账号，不能修改登录账号");
        if (previous != null && !previous.username().equals(body.username()) && accounts.hasScrap(owner,id))
            throw new ApiException(HttpStatus.CONFLICT,"MANYIBAO_ACCOUNT_HAS_SCRAP","此账号已有报废数据，请另添加满意堡账号，不能修改登录账号");
        if (previous != null && !previous.username().equals(body.username()) && accounts.hasSales(owner,id))
            throw new ApiException(HttpStatus.CONFLICT,"MANYIBAO_ACCOUNT_HAS_SALES","此账号已有销售数据，请另添加满意堡账号，不能修改登录账号");
        String province = body.provinceCode(), city = body.cityCode();
        province = province == null || province.isEmpty() ? null : province;
        city = city == null || city.isEmpty() ? null : city;
        regions.validate(province, city);
        String password = body.password();
        if (password == null || password.isEmpty()) {
            if (previous == null) throw new ApiException(HttpStatus.BAD_REQUEST, "PASSWORD_REQUIRED", "添加账号时请填写密码");
            password = cipher.decrypt(owner, previous.username(), previous.passwordCiphertext());
        }
        String encrypted = cipher.encrypt(owner, body.username(), password);
        try {
            var saved = id == null ? accounts.create(owner, body.username(), encrypted, body.remark(), province, city)
                    : accounts.update(owner, id, body.username(), encrypted, body.remark(), province, city);
            if (saved == null) throw missing();
            return ManyibaoAccountView.from(saved);
        } catch (DuplicateKeyException error) {
            throw new ApiException(HttpStatus.CONFLICT, "MANYIBAO_ACCOUNT_EXISTS", "你已添加过这个满意堡账号");
        }
    }

    public String password(long owner, long id) {
        var account = require(owner, id);
        return cipher.decrypt(owner, account.username(), account.passwordCiphertext());
    }

    public ManyibaoAccountView get(long owner, long id) {
        var account = require(owner,id);
        var stores = inventory.stores(owner,List.of(id));
        return new ManyibaoAccountView(account.id(),account.username(),account.remark(),account.createdAt(),account.updatedAt(),stores.isEmpty()?null:stores.getFirst().storeName(),account.provinceCode(),account.cityCode());
    }

    @Transactional
    public void delete(long owner, long id) {
        if (accounts.delete(owner, id) == 0) throw missing();
    }

    private ManyibaoAccount require(long owner, long id) {
        var account = accounts.find(owner, id);
        if (account == null) throw missing();
        return account;
    }

    private ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "MANYIBAO_ACCOUNT_NOT_FOUND", "满意堡账号不存在");
    }
}
