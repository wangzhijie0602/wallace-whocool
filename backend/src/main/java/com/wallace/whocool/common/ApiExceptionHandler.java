package com.wallace.whocool.common;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.BindException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.HandlerMapping;

/** 把业务异常及 Spring MVC 请求错误转换成统一的 API 响应。 */
@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);
    private static final ApiError INVALID_REQUEST = new ApiError("INVALID_REQUEST", "请求格式或字段不符合要求");

    // 异步连接已不可写，不能再向已提交的 SSE 响应追加 JSON 错误。
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    void disconnected() {
        log.debug("异步响应连接已断开");
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ApiError> businessError(ApiException error) {
        return ResponseEntity.status(error.status()).body(new ApiError(error.code(), error.getMessage()));
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<ApiError> authenticationError() {
        // 返回统一提示，避免向未登录的请求暴露账号是否存在或已停用。
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(new ApiError("INVALID_CREDENTIALS", "用户名或密码错误，或账号不可用"));
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ApiError> accessDenied() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ApiError("FORBIDDEN", "没有执行此操作的权限"));
    }

    @ExceptionHandler({
        BindException.class,
        HttpMessageNotReadableException.class,
        MethodArgumentTypeMismatchException.class,
        MissingServletRequestParameterException.class,
        MissingServletRequestPartException.class
    })
    ResponseEntity<ApiError> invalidRequest() {
        // 请求体可能包含密码，因此错误响应不回显校验失败的字段值。
        return ResponseEntity.badRequest().body(INVALID_REQUEST);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ApiError> uploadTooLarge() {
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
                .body(new ApiError("WORK_HOURS_FILE_TOO_LARGE", "Excel 文件不能超过 10 MB，请拆分后上传"));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiError> unexpectedError(Exception error, HttpServletRequest request) {
        if (error instanceof ErrorResponse frameworkError && frameworkError.getStatusCode().is4xxClientError()) {
            // 保留 Spring 给出的状态及 Allow 等协议响应头，响应正文不包含请求中的值。
            return ResponseEntity.status(frameworkError.getStatusCode())
                    .headers(frameworkError.getHeaders())
                    .body(INVALID_REQUEST);
        }
        // 使用框架匹配的路由模板定位异常，避免在日志字段里记录实际路径和查询参数。
        log.error("API 请求发生未处理的异常，方法={}，路由={}", request.getMethod(),
                request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE), error);
        return ResponseEntity.internalServerError()
                .body(new ApiError("INTERNAL_ERROR", "服务暂时不可用，请稍后重试"));
    }
}
