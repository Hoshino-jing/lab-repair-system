package edu.gzit.campusbooklab.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/** 管理端运营助手：对话请求 */
@Data
public class AgentChatReq {

    @NotBlank(message = "请输入您的问题")
    @Size(max = 500, message = "问题过长，请精简到 500 字以内")
    private String message;

    /** 最近几轮对话（role: user/assistant，content: 文本），由前端维护并回传 */
    private List<Map<String, String>> history;
}
