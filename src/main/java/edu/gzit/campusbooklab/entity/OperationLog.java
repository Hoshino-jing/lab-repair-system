package edu.gzit.campusbooklab.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 操作日志表：每一步状态变更（接单/驳回/取消/验收/超时等） */
@Data
@TableName("operation_log")
public class OperationLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long orderId;

    private Long operatorId;

    /** 操作人名称，系统自动操作时为“系统” */
    private String operatorName;

    /** 动作：CREATE/CLAIM/DISPATCH/REPAIR_SUBMIT/REJECT/RESUBMIT/CANCEL/ACCEPT/ACCEPT_FAIL/FORCE_CANCEL/OVERDUE */
    private String action;

    /** 变更内容说明 */
    private String detail;

    /** 变更前状态 */
    private String fromStatus;

    /** 变更后状态 */
    private String toStatus;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
