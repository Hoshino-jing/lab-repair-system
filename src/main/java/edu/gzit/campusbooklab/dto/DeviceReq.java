package edu.gzit.campusbooklab.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;

/** 设备台账新增/编辑 */
@Data
public class DeviceReq {

    @NotBlank(message = "请填写设备编号")
    private String deviceCode;

    @NotBlank(message = "请填写设备名称")
    private String deviceName;

    @NotBlank(message = "请填写设备分类")
    private String category;

    private String location;

    private String purchaseInfo;

    private Integer maintenanceCycleMonths;

    private String ownerDept;

    /** NORMAL / SCRAPPED */
    private String status;
}
