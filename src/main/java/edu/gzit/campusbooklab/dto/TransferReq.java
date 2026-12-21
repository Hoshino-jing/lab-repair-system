package edu.gzit.campusbooklab.dto;

import lombok.Data;

import javax.validation.constraints.NotNull;

/** 工单转派表单：工程师接单后转交其他工程师协作 */
@Data
public class TransferReq {

    @NotNull(message = "请选择接收转派的工程师")
    private Long engineerId;

    /** 转派原因（选填） */
    private String reason;
}
