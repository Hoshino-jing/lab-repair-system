package edu.gzit.campusbooklab.security;

import edu.gzit.campusbooklab.entity.User;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.UserDetailsService;

/**
 * 登录用户主体：在 Spring Security 的 UserDetails 基础上扩展业务字段，
 * 控制器里通过 @AuthenticationPrincipal LoginUser 直接拿到用户 ID/姓名/角色。
 */
public class LoginUser extends org.springframework.security.core.userdetails.User {

    private final Long id;
    private final String realName;
    private final String role;

    public LoginUser(User u) {
        super(u.getUsername(), u.getPassword(),
                Boolean.TRUE.equals(u.getEnabled()),
                true, true, true,
                AuthorityUtils.createAuthorityList("ROLE_" + u.getRole()));
        this.id = u.getId();
        this.realName = u.getRealName();
        this.role = u.getRole();
    }

    public Long getId() {
        return id;
    }

    public String getRealName() {
        return realName;
    }

    public String getRole() {
        return role;
    }
}
