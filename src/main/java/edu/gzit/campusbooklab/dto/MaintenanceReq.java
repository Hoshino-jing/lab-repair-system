package edu.gzit.campusbooklab.dto;

import lombok.Data;

import javax.validation.constraints.NotNull;

/** 设备保养登记 */
@Data
public class MaintenanceReq {

    @NotNull(message = "请填写维保日期")
    private java.time.LocalDate maintainDate;

    private String operatorName;

    private String content;
}
