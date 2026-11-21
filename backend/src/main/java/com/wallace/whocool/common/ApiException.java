package com.wallace.whocool.common;

import org.springframework.http.HttpStatus;

/** 携带 HTTP 状态与公开错误说明的业务异常，由公共异常处理器转换为响应。 */
public class ApiException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    /**
     * 创建可返回给客户端的业务异常。
     *
     * @param status HTTP 响应状态
     * @param code 客户端用于识别错误的业务码
     * @param message 可直接展示且不含敏感数据的说明
     */
    public ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}
