package com.wallace.whocool.common;

/**
 * 对外错误响应，供客户端按 code 分支处理并向用户展示 message。
 *
 * @param code 机器可读的错误码
 * @param message 可直接展示且不含敏感数据的说明
 */
public record ApiError(String code, String message) {
}
