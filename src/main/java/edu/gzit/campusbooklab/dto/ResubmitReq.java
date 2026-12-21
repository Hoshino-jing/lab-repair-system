package edu.gzit.campusbooklab.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import java.util.List;

/** 报修人被驳回后补充信息重新提交 */
@Data
public class ResubmitReq {

    /** 修改/补充故障描述 */
    @NotBlank(message = "请补充完善故障信息")
    private String faultDesc;

    private String location;

    private String contact;

    private List<String> faultPhotos;

    /** 可选：修改设备（重新解析台账） */
    private Long deviceId;

    private String deviceCode;

    private String deviceName;
}
