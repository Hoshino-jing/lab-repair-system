package edu.gzit.campusbooklab.dto;

import lombok.Data;

import javax.validation.constraints.NotNull;

/** 管理员手动分派 */
@Data
public class DispatchReq {

    @NotNull(message = "请选择维修工程师")
    private Long engineerId;
}
