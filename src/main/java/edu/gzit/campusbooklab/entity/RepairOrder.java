package edu.gzit.campusbooklab.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 工单主表 */
@Data
@TableName("repair_order")
public class RepairOrder {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 工单编号，建单后按主键生成：RO00000001 */
    private String orderNo;

    private Long reporterId;

    /** 报修人姓名（快照，便于列表展示） */
    private String reporterName;

    /** 关联台账设备 ID；手动输入编号且台账中不存在时为 null */
    private Long deviceId;

    /** 设备编号（快照） */
    private String deviceCode;

    /** 设备名称（快照） */
    private String deviceName;

    /** 设备分类（快照，用于规则分派） */
    private String category;

    /** 实验室位置 */
    private String location;

    /** 故障现象描述 */
    private String faultDesc;

    /** 故障照片 URL（逗号分隔） */
    private String faultPhotos;

    /** 联系方式 */
    private String contact;

    /** 工单状态，见 OrderStatus 常量 */
    private String status;

    /** 当前/最近处理工程师 */
    private Long engineerId;

    private String engineerName;

    /** 验收状态：NONE/PASSED/FAILED */
    private String acceptStatus;

    /** 工程师驳回原因 */
    private String rejectReason;

    /** 验收不通过的异议理由 */
    private String acceptFailReason;

    /** 取消原因 */
    private String cancelReason;

    /** 超时预警标记 */
    private Boolean overdue;

    /** 重新提交次数（被驳回后） */
    private Integer resubmitCount;

    /** 故障等级：P0紧急/P1高/P2中/P3低（AI自动判断） */
    private String priority;

    /** AI判断依据 */
    private String aiReason;

    /** AI维修建议 */
    private String aiSuggestion;

    /** 服务评分：1-5 星（验收后由报修人评价） */
    private Integer rating;

    /** 服务评价评语 */
    private String ratingComment;

    /** 评价时间 */
    private LocalDateTime rateTime;

    /** 工单转派次数 */
    private Integer transferCount;

    /** 催办次数 */
    private Integer urgeCount;

    /** 最近催办时间（用于催办限频） */
    private LocalDateTime lastUrgeTime;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    /** 完成（验收通过）时间 */
    private LocalDateTime finishTime;
}
