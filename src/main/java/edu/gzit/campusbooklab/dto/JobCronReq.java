package edu.gzit.campusbooklab.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;

/** 修改定时任务 Cron 表达式 */
@Data
public class JobCronReq {

    @NotBlank(message = "Cron 表达式不能为空")
    private String cron;
}
