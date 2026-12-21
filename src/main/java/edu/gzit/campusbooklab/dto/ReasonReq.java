package edu.gzit.campusbooklab.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;

/** 通用原因表单：驳回 / 取消 / 验收不通过 / 强制取消 */
@Data
public class ReasonReq {

    @NotBlank(message = "请填写原因")
    private String reason;
}
