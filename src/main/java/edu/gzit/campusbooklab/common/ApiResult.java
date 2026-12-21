package edu.gzit.campusbooklab.common;

import lombok.Data;

/** 统一响应结构：code=0 成功，code!=0 失败 */
@Data
public class ApiResult<T> {

    private int code;
    private String msg;
    private T data;

    public static <T> ApiResult<T> ok() {
        return ok(null);
    }

    public static <T> ApiResult<T> ok(T data) {
        ApiResult<T> r = new ApiResult<>();
        r.code = 0;
        r.msg = "ok";
        r.data = data;
        return r;
    }

    public static <T> ApiResult<T> error(String msg) {
        ApiResult<T> r = new ApiResult<>();
        r.code = 1;
        r.msg = msg;
        return r;
    }
}
