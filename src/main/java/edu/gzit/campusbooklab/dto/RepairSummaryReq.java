package edu.gzit.campusbooklab.dto;

import lombok.Data;

/** 工程师端「维修记录自动总结」请求 */
@Data
public class RepairSummaryReq {

    /** 工程师口述或零散记录的现场检修过程 */
    private String text;
}
