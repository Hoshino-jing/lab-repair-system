package edu.gzit.campusbooklab.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 定时任务执行记录：每次定时或手动触发一条 */
@Data
@TableName("scheduled_job_log")
public class ScheduledJobLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long jobId;

    private String jobKey;

    private String jobName;

    /** SCHEDULE 定时触发 / MANUAL 手动执行 */
    private String triggerType;

    /** SUCCESS / FAIL / SKIP */
    private String status;

    private String message;

    private LocalDateTime startTime;

    private Long durationMs;

    private LocalDateTime createTime;
}
