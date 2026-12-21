package edu.gzit.campusbooklab.controller;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import edu.gzit.campusbooklab.common.ApiResult;
import edu.gzit.campusbooklab.entity.Notification;
import edu.gzit.campusbooklab.entity.User;
import edu.gzit.campusbooklab.mapper.NotificationMapper;
import edu.gzit.campusbooklab.mapper.UserMapper;
import edu.gzit.campusbooklab.security.LoginUser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/** 当前登录用户信息 + 站内通知（前端轮询） */
@RestController
public class AuthController {

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private NotificationMapper notificationMapper;

    /** 当前登录用户信息（不含密码） */
    @GetMapping("/api/me")
    public ApiResult<Map<String, Object>> me(@AuthenticationPrincipal LoginUser me) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", me.getId());
        m.put("username", me.getUsername());
        m.put("realName", me.getRealName());
        m.put("role", me.getRole());
        User u = userMapper.selectById(me.getId());
        if (u != null) {
            m.put("phone", u.getPhone());
            m.put("responsibleCategories", u.getResponsibleCategories());
            m.put("responsibleArea", u.getResponsibleArea());
        }
        return ApiResult.ok(m);
    }

    /** 我的通知列表（分页）+ 未读数 */
    @GetMapping("/api/notifications")
    public ApiResult<Map<String, Object>> notifications(@AuthenticationPrincipal LoginUser me,
                                                        @RequestParam(defaultValue = "1") int page,
                                                        @RequestParam(defaultValue = "10") int size) {
        Page<Notification> p = notificationMapper.selectPage(new Page<>(page, size),
                Wrappers.<Notification>lambdaQuery()
                        .eq(Notification::getTargetUserId, me.getId())
                        .orderByDesc(Notification::getId));
        Integer unread = notificationMapper.selectCount(Wrappers.<Notification>lambdaQuery()
                .eq(Notification::getTargetUserId, me.getId())
                .eq(Notification::getReadFlag, false));
        Map<String, Object> m = new HashMap<>();
        m.put("records", p.getRecords());
        m.put("total", p.getTotal());
        m.put("unread", unread);
        return ApiResult.ok(m);
    }

    /** 全部标记已读 */
    @PostMapping("/api/notifications/read-all")
    public ApiResult<Void> readAll(@AuthenticationPrincipal LoginUser me) {
        notificationMapper.update(null, Wrappers.<Notification>lambdaUpdate()
                .eq(Notification::getTargetUserId, me.getId())
                .eq(Notification::getReadFlag, false)
                .set(Notification::getReadFlag, true));
        return ApiResult.ok();
    }

    /** 单条标记已读 */
    @PostMapping("/api/notifications/{id}/read")
    public ApiResult<Void> read(@AuthenticationPrincipal LoginUser me, @PathVariable Long id) {
        notificationMapper.update(null, Wrappers.<Notification>lambdaUpdate()
                .eq(Notification::getId, id)
                .eq(Notification::getTargetUserId, me.getId())
                .set(Notification::getReadFlag, true));
        return ApiResult.ok();
    }
}
