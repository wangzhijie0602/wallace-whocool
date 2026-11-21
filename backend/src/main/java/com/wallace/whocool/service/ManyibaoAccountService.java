package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.SaveManyibaoAccountRequest;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.InventoryMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.InventoryModels.AccountStore;
import com.wallace.whocool.vo.ManyibaoAccountView;
import com.wallace.whocool.vo.PageView;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 以网站用户为边界管理满意堡账号及其加密凭据。 */
@Service
public class ManyibaoAccountService {
    private final ManyibaoAccountMapper accounts;
    private final ManyibaoPasswordCipher cipher;
    private final InventoryMapper inventory;
    private final ChinaRegions regions;

    public ManyibaoAccountService(ManyibaoAccountMapper accounts, ManyibaoPasswordCipher cipher,
            InventoryMapper inventory, ChinaRegions regions) {
        this.accounts = accounts;
        this.cipher = cipher;
        this.inventory = inventory;
        this.regions = regions;
    }

    /** 使用同一数据库快照读取账号分页、门店名称和总数。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<ManyibaoAccountView> list(long owner, int page, int size, String query) {
        // 按字面量搜索，避免账号中的 % 和 _ 被当成通配符。
        String search = "%" + query.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        long total = accounts.count(owner, search);
        if (total == 0) {
            return new PageView<>(List.of(), total, page, size);
        }

        var pageAccounts = accounts.list(owner, search, size, (long) (page - 1) * size);
        if (pageAccounts.isEmpty()) {
            return new PageView<>(List.of(), total, page, size);
        }

        var ids = pageAccounts.stream().map(ManyibaoAccountView::id).toList();
        var stores = inventory.stores(owner, ids).stream()
                .collect(Collectors.toMap(AccountStore::accountId, AccountStore::storeName));
        var items = pageAccounts.stream().map(account -> account.withStoreName(stores.get(account.id()))).toList();
        return new PageView<>(items, total, page, size);
    }

    /**
     * 创建或更新当前用户的账号。更新时密码留空表示保留原凭据。
     *
     * @param owner 当前网站用户
     * @param id 账号 ID，创建时为 null
     * @param body 已校验的账号资料
     * @return 不含凭据的账号资料
     */
    @Transactional
    public ManyibaoAccountView save(long owner, Long id, SaveManyibaoAccountRequest body) {
        ManyibaoAccount previous = id == null ? null : accounts.lock(owner, id);
        if (id != null && previous == null) {
            throw missing();
        }
        if (previous != null && !previous.username().equals(body.username())) {
            rejectHistoricalAccountRename(owner, previous.id());
        }

        String city = body.cityCode();
        if (city != null && city.isEmpty()) {
            city = null;
        }
        regions.validate(body.provinceCode(), city);
        String ciphertext = resolveCiphertext(owner, previous, body);
        try {
            var saved = id == null
                    ? accounts.create(owner, body.username(), ciphertext, body.remark(), body.provinceCode(), city)
                    : accounts.update(owner, id, body.username(), ciphertext, body.remark(), body.provinceCode(), city);
            if (saved == null) {
                throw missing();
            }
            return ManyibaoAccountView.from(saved);
        } catch (DuplicateKeyException error) {
            throw new ApiException(HttpStatus.CONFLICT, "MANYIBAO_ACCOUNT_EXISTS", "你已添加过这个满意堡账号");
        }
    }

    /** 仅向所属用户返回其主动请求查看的密码。 */
    public String password(long owner, long id) {
        var account = accounts.find(owner, id);
        if (account == null) {
            throw missing();
        }
        return cipher.decrypt(owner, account.username(), account.passwordCiphertext());
    }

    public ManyibaoAccountView get(long owner, long id) {
        var account = accounts.findView(owner, id);
        if (account == null) {
            throw missing();
        }
        var stores = inventory.stores(owner, List.of(id));
        return stores.isEmpty() ? account : account.withStoreName(stores.getFirst().storeName());
    }

    @Transactional
    public void delete(long owner, long id) {
        if (accounts.delete(owner, id) == 0) {
            throw missing();
        }
    }

    private String resolveCiphertext(long owner, ManyibaoAccount previous, SaveManyibaoAccountRequest body) {
        String password = body.password();
        if (password != null && !password.isEmpty()) {
            return cipher.encrypt(owner, body.username(), password);
        }
        if (previous == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "PASSWORD_REQUIRED", "添加账号时请填写密码");
        }
        // 备注或地区变化不应让业务缓存误判为凭据变化。改名则必须按新账号名重新绑定密文。
        if (previous.username().equals(body.username())) {
            return previous.passwordCiphertext();
        }
        String savedPassword = cipher.decrypt(owner, previous.username(), previous.passwordCiphertext());
        return cipher.encrypt(owner, body.username(), savedPassword);
    }

    // 账号行已锁定。在保有历史记录时改登录名会把旧门店数据错误地挂到新账号上。
    private void rejectHistoricalAccountRename(long owner, long id) {
        if (accounts.hasInventory(owner, id)) {
            throw new ApiException(HttpStatus.CONFLICT, "MANYIBAO_ACCOUNT_HAS_INVENTORY",
                    "此账号已有盘点数据，请另添加满意堡账号，不能修改登录账号");
        }
        if (accounts.hasDemand(owner, id)) {
            throw new ApiException(HttpStatus.CONFLICT, "MANYIBAO_ACCOUNT_HAS_DEMAND",
                    "此账号已有货单缓存，请另添加满意堡账号，不能修改登录账号");
        }
        if (accounts.hasScrap(owner, id)) {
            throw new ApiException(HttpStatus.CONFLICT, "MANYIBAO_ACCOUNT_HAS_SCRAP",
                    "此账号已有报废数据，请另添加满意堡账号，不能修改登录账号");
        }
        if (accounts.hasSales(owner, id)) {
            throw new ApiException(HttpStatus.CONFLICT, "MANYIBAO_ACCOUNT_HAS_SALES",
                    "此账号已有销售数据，请另添加满意堡账号，不能修改登录账号");
        }
    }

    private ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "MANYIBAO_ACCOUNT_NOT_FOUND", "满意堡账号不存在");
    }
}
