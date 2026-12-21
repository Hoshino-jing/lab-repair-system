package edu.gzit.campusbooklab.common;

/** 业务异常：直接把消息返回给前端 */
public class BizException extends RuntimeException {

    public BizException(String message) {
        super(message);
    }
}
