package edu.gzit.campusbooklab.dto;

import lombok.Data;

import java.util.Map;

/** 管理端运营助手：确认执行待办操作 */
@Data
public class AgentConfirmReq {

    /** 操作类型：URGE / DISPATCH / SMART_DISPATCH */
    private String type;

    /** 操作参数：orderId / orderNo / engineerId / engineerName */
    private Map<String, Object> params;
}
