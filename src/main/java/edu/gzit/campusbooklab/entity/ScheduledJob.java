package edu.gzit.campusbooklab.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 定时任务配置：调度中心按本表动态注册 Cron，管理端可启停 / 改表达式 / 立即执行 */
@Data
@TableName("scheduled_job")
public class ScheduledJob {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 任务唯一标识，与执行逻辑绑定 */
    private String jobKey;

    private String jobName;

    private String description;

    /** Cron 表达式（6 位：秒 分 时 日 月 周） */
    private String cron;

    private Boolean enabled;

    private LocalDateTime lastRunTime;

    /** SUCCESS / FAIL / SKIP */
    private String lastStatus;

    private String lastMessage;

    private Long lastDurationMs;

    private Integer runCount;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    /** 下次执行时间（按当前 Cron 实时计算，不落库） */
    @TableField(exist = false)
    private String nextRunTime;
}
