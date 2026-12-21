package edu.gzit.campusbooklab.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import java.math.BigDecimal;
import java.util.List;

/** 工程师提交维修记录 */
@Data
public class RepairSubmitReq {

    /** 故障根因 */
    @NotBlank(message = "请填写故障根因")
    private String rootCause;

    /** 维修方案 */
    @NotBlank(message = "请填写维修方案")
    private String solution;

    /** 更换配件 */
    private String parts;

    /** 维修费用（可选，元） */
    private BigDecimal cost;

    /** 检修图片 URL 列表 */
    private List<String> photos;
}
