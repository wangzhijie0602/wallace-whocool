package com.wallace.whocool.common;

/** 公共参数限制；供校验注解和程序校验复用的编译期常量。 */
public final class ValidationLimits {
    public static final int USERNAME_MAX_LENGTH = 254;
    public static final String USERNAME_PATTERN = "(?U)[^\\s\\p{Cntrl}]+";

    public static final int PASSWORD_MIN_LENGTH = 12;
    public static final int PASSWORD_MAX_LENGTH = 128;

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
