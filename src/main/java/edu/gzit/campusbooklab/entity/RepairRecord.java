package edu.gzit.campusbooklab.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 维修记录表（每次维修一条，支持二次维修多轮记录） */
@Data
@TableName("repair_record")
public class RepairRecord {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long orderId;

    private Long engineerId;

    private String engineerName;

    /** 第几次维修：1 首次 / 2 二次（验收不通过回流后） */
    private Integer repairRound;

    /** 故障根因 */
    private String rootCause;

    /** 维修方案 */
    private String solution;

    /** 更换配件 */
    private String parts;

    /** 维修费用（可选，元） */
    private BigDecimal cost;

    /** 检修图片 URL（逗号分隔） */
    private String photos;

    /** 维修时间 */
    private LocalDateTime repairTime;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
