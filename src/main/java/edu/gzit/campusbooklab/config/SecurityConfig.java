package edu.gzit.campusbooklab.config;

import edu.gzit.campusbooklab.security.JsonAuthHandlers;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

/**
 * SpringSecurity 多角色权限隔离：
 * 报修人员 REPORTER：提交报修、查本人工单、验收/验收不通过、取消未接单工单、重新提交
 * 维修工程师 ENGINEER：抢单/接单、填写维修记录、驳回工单、查看分派给自己的工单
 * 管理员 ADMIN：全部工单、设备台账、人员管理、统计报表、异常工单干预、超时预警
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http,
                                           JsonAuthHandlers.SuccessHandler successHandler,
                                           JsonAuthHandlers.FailureHandler failureHandler,
                                           JsonAuthHandlers.EntryPoint entryPoint,
                                           JsonAuthHandlers.DeniedHandler deniedHandler,
                                           JsonAuthHandlers.LogoutHandler logoutHandler) throws Exception {
        http.csrf().disable()
                .authorizeRequests()
                // 静态资源与登录页放行
                .antMatchers("/", "/login", "/login.html", "/index.html", "/engineer.html", "/admin.html",
                        "/screen.html", "/api/screen/**",
                        "/css/**", "/js/**", "/lib/**", "/uploads/**", "/favicon.ico", "/error").permitAll()
                // 报修人员接口
                .antMatchers(HttpMethod.POST, "/api/orders").hasRole("REPORTER")
                .antMatchers("/api/orders/my",
                        "/api/orders/*/accept", "/api/orders/*/accept-fail",
                        "/api/orders/*/cancel", "/api/orders/*/resubmit").hasRole("REPORTER")
                .antMatchers("/api/reporter/assistant/**").hasRole("REPORTER")
                // 维修工程师接口
                .antMatchers("/api/orders/pool", "/api/orders/mine").hasRole("ENGINEER")
                .antMatchers("/api/orders/*/claim", "/api/orders/*/repair", "/api/orders/*/reject",
                        "/api/orders/*/transfer", "/api/orders/*/repair-summary").hasRole("ENGINEER")
                .antMatchers("/api/orders/*/repair-advice").hasAnyRole("ENGINEER", "ADMIN")
                // 管理员接口（工单管理/设备台账/人员管理/统计报表/超时预警）
                .antMatchers("/api/admin/**", "/api/stats/**").hasRole("ADMIN")
                // 其余（工单详情、通知、上传、设备下拉）登录即可访问，业务层再做数据权限校验
                .anyRequest().authenticated()
                .and()
                .formLogin()
                .loginPage("/login.html")
                .loginProcessingUrl("/login")
                .successHandler(successHandler)
                .failureHandler(failureHandler)
                .and()
                .logout()
                .logoutUrl("/logout")
                .logoutSuccessHandler(logoutHandler)
                .and()
                .exceptionHandling()
                .authenticationEntryPoint(entryPoint)
                .accessDeniedHandler(deniedHandler);
        return http.build();
    }
}
