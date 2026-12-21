package edu.gzit.campusbooklab.common;

import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/** 全局异常处理：统一转成 ApiResult 返回 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** 业务异常：直接提示 */
    @ExceptionHandler(BizException.class)
    public ApiResult<Void> handleBiz(BizException e) {
        return ApiResult.error(e.getMessage());
    }

    /** 参数校验失败：取第一条错误提示 */
    @ExceptionHandler(BindException.class)
    public ApiResult<Void> handleValid(BindException e) {
        FieldError fe = e.getBindingResult().getFieldError();
        String msg = fe == null ? "参数不合法" : fe.getDefaultMessage();
        return ApiResult.error(msg);
    }

    /** 上传文件过大 */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ApiResult<Void> handleUpload(MaxUploadSizeExceededException e) {
        return ApiResult.error("图片文件不能超过 5MB");
    }

    /** 其他未知异常 */
    @ExceptionHandler(Exception.class)
    public ApiResult<Void> handleOther(Exception e) {
        log.error("系统异常", e);
        return ApiResult.error("系统繁忙，请稍后重试");
    }
}
