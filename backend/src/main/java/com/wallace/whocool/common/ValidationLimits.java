package com.wallace.whocool.common;

/** 公共参数限制；供校验注解和程序校验复用的编译期常量。 */
public final class ValidationLimits {
    // 普通用户以邮箱作为 username；管理员登录名使用更严格的独立规则。
    public static final int EMAIL_MAX_LENGTH = 254;
    public static final int USERNAME_MAX_LENGTH = EMAIL_MAX_LENGTH;
    public static final int ADMIN_USERNAME_MIN_LENGTH = 3;
    public static final int ADMIN_USERNAME_MAX_LENGTH = 40;
    public static final String ADMIN_USERNAME_PATTERN = "[a-z][a-z0-9._-]{"
            + (ADMIN_USERNAME_MIN_LENGTH - 1) + "," + (ADMIN_USERNAME_MAX_LENGTH - 1) + "}";

    public static final int PASSWORD_MIN_LENGTH = 12;
    public static final int PASSWORD_MAX_LENGTH = 128;
    public static final int DISPLAY_NAME_MIN_LENGTH = 2;
    public static final int DISPLAY_NAME_MAX_LENGTH = 40;

    public static final int PAGE_MIN = 1;
    public static final int PAGE_DEFAULT = 1;
    public static final int PAGE_SIZE_MIN = 1;
    public static final int PAGE_SIZE_DEFAULT = 20;
    public static final int PAGE_SIZE_MAX = 100;
    public static final int SEARCH_QUERY_MAX_LENGTH = 100;

    public static final int USER_ROLES_MAX_COUNT = 20;
    public static final int ROLE_PERMISSIONS_MAX_COUNT = 100;

    public static final int MANYIBAO_USERNAME_MAX_LENGTH = 256;
    public static final int MANYIBAO_PASSWORD_MAX_LENGTH = 4096;
    public static final int MANYIBAO_REMARK_MAX_LENGTH = 2000;

    private ValidationLimits() { }
}
