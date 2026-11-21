package com.wallace.whocool.common;

import java.util.Locale;

/** 登录、创建和改名共用的账号标识规则。 */
public final class AccountIdentifier {
    private AccountIdentifier() {
    }

    /**
     * 使用与运行环境无关的大小写规则处理账号标识。
     *
     * @param username 输入用户名
     * @return 规范化的用户名。输入不提供时返回 null，由请求校验处理
     */
    public static String normalize(String username) {
        return username == null ? null : username.strip().toLowerCase(Locale.ROOT);
    }
}
