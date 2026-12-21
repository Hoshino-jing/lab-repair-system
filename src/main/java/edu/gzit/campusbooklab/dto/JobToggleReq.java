package edu.gzit.campusbooklab.dto;

import lombok.Data;

import javax.validation.constraints.NotNull;

/** 启停定时任务 */
@Data
public class JobToggleReq {

    @NotNull(message = "请指定启用或停用")
    private Boolean enabled;
}
