// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.common;

import cn.dev33.satoken.exception.NotLoginException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.stream.Collectors;

/**
 * 全局 REST 异常处理器，将认证、业务、校验、数据库冲突与未捕获异常统一映射为结构化 {@link ErrorResponse}。
 * 同时对 SSE 异步流客户端主动断开（{@link AsyncRequestNotUsableException}）做静默吞吐，避免二次序列化异常刷屏。
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** 静默忽略 SSE 客户端主动关闭导致的异步写通道异常，避免触发二次 JSON 序列化报错 */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public ResponseEntity<Void> handleAsyncRequestNotUsable(AsyncRequestNotUsableException ex) {
        log.debug("SSE/async client disconnected: {}", ex.getMessage());
        return null;
    }

    /** 拦截 Sa-Token 未登录或 Token 过期异常，返回 HTTP 401 */
    @ExceptionHandler(NotLoginException.class)
    public ResponseEntity<ErrorResponse> handleNotLoginException(NotLoginException ex) {
        log.debug("Unauthenticated request rejected: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(ErrorResponse.of(ErrorCode.UNAUTHORIZED.getCode(), "请先登录或登录已过期"));
    }

    /** 拦截受控业务异常并按 {@link ErrorCode} 对应的 HTTP 状态码返回结构化错误 */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ErrorResponse> handleBusinessException(BusinessException ex) {
        ErrorCode ec = ex.getErrorCode();
        log.warn("Business error [{}]: {}", ec.getCode(), ex.getMessage());
        return ResponseEntity.status(ec.getHttpStatus())
                .body(ErrorResponse.of(ec.getCode(), ex.getMessage()));
    }

    /** 拦截 Bean Validation 参数校验失败异常，聚合各字段提示并返回 HTTP 400 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidationException(MethodArgumentNotValidException ex) {
        String details = ex.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .collect(Collectors.joining("; "));
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ErrorResponse.of(ErrorCode.BAD_REQUEST.getCode(), details));
    }

    /** 拦截请求体 JSON 语法错误或字段类型不匹配异常，返回 HTTP 400 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleUnreadableBody(HttpMessageNotReadableException ex) {
        log.debug("Invalid request body: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ErrorResponse.of(ErrorCode.BAD_REQUEST.getCode(), "请求体 JSON 格式不正确，请检查参数"));
    }

    /** 拦截数据库唯一约束/外键冲突异常，转换为 HTTP 409 避免泄露底层 SQL 详情 */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponse> handleDataIntegrityViolation(DataIntegrityViolationException ex) {
        log.warn("Database integrity constraint violated: {}", ex.getMostSpecificCause().getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ErrorResponse.of(ErrorCode.USER_ALREADY_EXISTS.getCode(), "数据冲突或记录已存在，请检查后重试"));
    }

    /** 拦截不存在的静态资源或未匹配路由，返回标准 HTTP 404 */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNoResourceFound(NoResourceFoundException ex) {
        log.debug("Resource not found: {}", ex.getResourcePath());
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ErrorResponse.of(ErrorCode.NOT_FOUND.getCode(), "请求的资源不存在"));
    }

    /** 拦截非法参数异常并返回 HTTP 400 */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleIllegalArgument(IllegalArgumentException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ErrorResponse.of(ErrorCode.BAD_REQUEST.getCode(), ex.getMessage()));
    }

    /** 兜底处理所有未预期的系统异常，记录完整错误栈并向客户端返回脱敏 HTTP 500 */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnhandled(Exception ex) {
        log.error("Unhandled exception", ex);
        // 避免向客户端透传底层 SQL/JDBC 异常堆栈信息
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ErrorResponse.of(ErrorCode.INTERNAL_ERROR.getCode(), "服务器内部异常，请稍后重试"));
    }
}
