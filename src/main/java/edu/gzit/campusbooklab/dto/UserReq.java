package edu.gzit.campusbooklab.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;

/** 管理员新增账号 */
@Data
public class UserReq {

    @NotBlank(message = "请填写登录账号")
    private String username;

    private String password;

    @NotBlank(message = "请填写姓名")
    private String realName;

    /** ADMIN / ENGINEER / REPORTER */
    @NotBlank(message = "请选择角色")
    private String role;

    private String phone;

    private String email;

    /** 工程师负责设备分类（逗号分隔） */
    private String responsibleCategories;

    /** 工程师负责区域 */
    private String responsibleArea;
}
