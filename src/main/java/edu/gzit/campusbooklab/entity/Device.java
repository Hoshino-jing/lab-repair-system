package edu.gzit.campusbooklab.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** 设备台账表 */
@Data
@TableName("device")
public class Device {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 设备编号（唯一） */
    private String deviceCode;

    private String deviceName;

    /** 设备分类：光学仪器/分析仪器/机床/电子设备/计算机设备等 */
    private String category;

    /** 实验室位置 */
    private String location;

    /** 购置信息（购置日期、金额等说明） */
    private String purchaseInfo;

    /** 维保周期（月） */
    private Integer maintenanceCycleMonths;

    /** 最近一次维保日期 */
    private LocalDate lastMaintenanceDate;

    /** 归属单位/负责人 */
    private String ownerDept;

    /** 设备状态：NORMAL 正常 / SCRAPPED 已报废 */
    private String status;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
