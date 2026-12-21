package edu.gzit.campusbooklab.dto;

import lombok.Data;

import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import javax.validation.constraints.NotNull;

/** 服务评价：验收通过后由报修人打分 */
@Data
public class RateReq {

    @NotNull(message = "请选择服务评分")
    @Min(value = 1, message = "评分最低为 1 星")
    @Max(value = 5, message = "评分最高为 5 星")
    private Integer rating;

    private String comment;
}
