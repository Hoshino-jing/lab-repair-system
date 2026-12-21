package edu.gzit.campusbooklab.dto;

import lombok.Data;

import java.util.List;
import java.util.Map;

/** 报修端「对话式报修助手」请求 */
@Data
public class ReporterChatReq {

    /** 用户这一轮输入 */
    private String message;

    /** 最近若干轮对话（role: user/assistant，content: 文本） */
    private List<Map<String, String>> history;

    /** 报修表单当前草稿：deviceId / deviceCode / deviceName / location / faultDesc */
    private Map<String, Object> draft;
}
