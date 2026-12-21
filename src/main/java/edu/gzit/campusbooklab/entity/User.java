package edu.gzit.campusbooklab.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 用户表：报修人员（学生/教师）、维修工程师、管理员 */
@Data
@TableName("sys_user")
public class User {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String username;

    private String password;

    /** 真实姓名 */
    private String realName;

    /** 角色：ADMIN 管理员 / ENGINEER 维修工程师 / REPORTER 报修人员 */
    private String role;

    private String phone;

    private String email;

    /** 工程师负责的设备分类（逗号分隔，用于预设规则分派），如：光学仪器,分析仪器 */
    private String responsibleCategories;

    /** 工程师负责区域，如：实验楼A */
    private String responsibleArea;

    /** 是否启用：true 启用 / false 停用 */
    private Boolean enabled;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
