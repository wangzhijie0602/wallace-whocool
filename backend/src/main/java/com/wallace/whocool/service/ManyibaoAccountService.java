package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.SaveManyibaoAccountRequest;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.ManyibaoAccountView;
import com.wallace.whocool.vo.PageView;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ManyibaoAccountService {
    private final ManyibaoAccountMapper accounts;
    private final ManyibaoPasswordCipher cipher;

    public ManyibaoAccountService(ManyibaoAccountMapper accounts, ManyibaoPasswordCipher cipher) {
        this.accounts = accounts;
        this.cipher = cipher;
    }

    @Transactional(readOnly = true)
    public PageView<ManyibaoAccountView> list(long owner, int page, int size, String query) {
        // 按字面量搜索，避免账号中的 % 和 _ 被当成通配符。
        String search = "%" + query.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return new PageView<>(accounts.list(owner, search, size, (long) (page - 1) * size).stream()
                .map(ManyibaoAccountView::from).toList(), accounts.count(owner, search), page, size);
    }

    @Transactional
    public ManyibaoAccountView save(long owner, Long id, SaveManyibaoAccountRequest body) {
        ManyibaoAccount previous = id == null ? null : require(owner, id);
        String password = body.password();
        if (password == null || password.isEmpty()) {
            if (previous == null) throw new ApiException(HttpStatus.BAD_REQUEST, "PASSWORD_REQUIRED", "添加账号时请填写密码");
            password = cipher.decrypt(owner, previous.username(), previous.passwordCiphertext());
        }
        String encrypted = cipher.encrypt(owner, body.username(), password);
        try {
            var saved = id == null ? accounts.create(owner, body.username(), encrypted, body.remark())
                    : accounts.update(owner, id, body.username(), encrypted, body.remark());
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
