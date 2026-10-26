package com.wallace.whocool.common;

import com.wallace.whocool.entity.UserAccount;

/** 超级管理员身份固定，不允许通过角色分配获得。 */
public final class AccountPolicy {
    public static final String SUPER_USERNAME = "admin";

    public static boolean isSuper(UserAccount user) {
        return SUPER_USERNAME.equals(user.username());
    }

    private AccountPolicy() { }
}
