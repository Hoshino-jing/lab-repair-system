package edu.gzit.campusbooklab.dto;

import lombok.Data;

import java.util.List;

/** MQ 通知消息体（Jackson JSON 序列化） */
@Data
public class NotifyMessage {

    /** 事件类型，如 order.created */
    private String event;

    private Long orderId;

    private String orderNo;

    private String title;

    private String content;

    /** 推送对象用户 ID 列表 */
    private List<Long> targetIds;
}
