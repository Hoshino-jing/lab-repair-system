package edu.gzit.campusbooklab.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import edu.gzit.campusbooklab.common.BizException;
import edu.gzit.campusbooklab.common.Roles;
import edu.gzit.campusbooklab.dto.UserReq;
import edu.gzit.campusbooklab.entity.User;
import edu.gzit.campusbooklab.mapper.UserMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Set;

/** 用户管理服务：工程师负责范围走 Redis 缓存 */
@Service
public class UserService {

    private static final Set<String> VALID_ROLES = Set.of(Roles.ADMIN, Roles.ENGINEER, Roles.REPORTER);

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    /** 启用中的工程师列表（缓存工程师负责范围，供规则分派/手动分派使用） */
    @Cacheable("engineers")
    public List<User> enabledEngineers() {
        return userMapper.selectList(Wrappers.<User>lambdaQuery()
                .eq(User::getRole, Roles.ENGINEER)
                .eq(User::getEnabled, true)
                .orderByAsc(User::getId));
    }

    public List<User> adminList(String role) {
        return userMapper.selectList(Wrappers.<User>lambdaQuery()
                .eq(StringUtils.hasText(role), User::getRole, role)
                .orderByAsc(User::getId));
    }

    @CacheEvict("engineers")
    public User add(UserReq req) {
        if (!VALID_ROLES.contains(req.getRole())) {
            throw new BizException("角色不合法");
        }
        User exist = userMapper.selectOne(Wrappers.<User>lambdaQuery()
                .eq(User::getUsername, req.getUsername()));
        if (exist != null) {
            throw new BizException("登录账号已存在：" + req.getUsername());
        }
        User u = new User();
        u.setUsername(req.getUsername().trim());
        u.setRealName(req.getRealName().trim());
        u.setRole(req.getRole());
        u.setPhone(req.getPhone());
        u.setEmail(req.getEmail());
        u.setResponsibleCategories(req.getResponsibleCategories());
        u.setResponsibleArea(req.getResponsibleArea());
        u.setEnabled(true);
        // 初始密码默认 123456
        String rawPwd = StringUtils.hasText(req.getPassword()) ? req.getPassword() : "123456";
        u.setPassword(passwordEncoder.encode(rawPwd));
        userMapper.insert(u);
        return u;
    }

    @CacheEvict("engineers")
    public void updateStatus(Long id, boolean enabled) {
        User u = userMapper.selectById(id);
        if (u == null) {
            throw new BizException("用户不存在");
        }
        u.setEnabled(enabled);
        userMapper.updateById(u);
    }
}
