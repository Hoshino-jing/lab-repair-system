package edu.gzit.campusbooklab.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;
import java.util.List;

/** 报修提交表单 */
@Data
public class OrderCreateReq {

    /** 从台账选择时传设备 ID */
    private Long deviceId;

    /** 手动输入设备编号（台账不存在则建单标记“设备待核实”，由工程师核实处理） */
    private String deviceCode;

    /** 手动输入时的设备名称 */
    private String deviceName;

    /** 实验室位置（选台账设备时可自动带出） */
    private String location;

    /** 故障现象 */
    @NotBlank(message = "请填写故障现象")
    @Size(max = 500, message = "故障描述不能超过 500 字")
    private String faultDesc;

    /** 故障照片 URL 列表 */
    private List<String> faultPhotos;

    /** 联系方式 */
    @NotBlank(message = "请填写联系方式")
    private String contact;
}
