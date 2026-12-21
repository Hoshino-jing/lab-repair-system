package edu.gzit.campusbooklab.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 通知记录表：MQ 消费后落库，前端轮询展示 */
@Data
@TableName("notification")
public class Notification {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 推送对象用户 ID */
    private Long targetUserId;

    private String title;

    private String content;

    /** 事件类型：order.created / order.claimed / order.repair.done 等 */
    private String type;

    private Long orderId;

    private String orderNo;

    /** 是否已读 */
    private Boolean readFlag;

    /** 推送时间 */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
