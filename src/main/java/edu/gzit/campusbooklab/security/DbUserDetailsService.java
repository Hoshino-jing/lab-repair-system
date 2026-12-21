package edu.gzit.campusbooklab.security;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import edu.gzit.campusbooklab.entity.User;
import edu.gzit.campusbooklab.mapper.UserMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

/** 从数据库加载登录用户 */
@Service
public class DbUserDetailsService implements UserDetailsService {

    @Autowired
    private UserMapper userMapper;

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        User u = userMapper.selectOne(
                Wrappers.<User>lambdaQuery().eq(User::getUsername, username));
        if (u == null) {
            throw new UsernameNotFoundException("用户不存在");
        }
        return new LoginUser(u);
    }
}
