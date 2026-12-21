package edu.gzit.campusbooklab.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.gzit.campusbooklab.common.ApiResult;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;
import org.springframework.stereotype.Component;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 登录/登出/401/403 统一返回 JSON，供 Vue 页面 axios 处理 */
public class JsonAuthHandlers {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static void write(HttpServletResponse response, int status, ApiResult<?> body) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(MAPPER.writeValueAsString(body));
    }

    /** 登录成功 */
    @Component
    public static class SuccessHandler implements AuthenticationSuccessHandler {
        @Override
        public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                                            org.springframework.security.core.Authentication authentication) throws IOException {
            write(response, 200, ApiResult.ok());
        }
    }

    /** 登录失败 */
    @Component
    public static class FailureHandler implements AuthenticationFailureHandler {
        @Override
        public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
                                            AuthenticationException exception) throws IOException {
            write(response, 200, ApiResult.error("用户名或密码错误"));
        }
    }

    /** 未登录访问受保护接口：返回 401 */
    @Component
    public static class EntryPoint implements AuthenticationEntryPoint {
        @Override
        public void commence(HttpServletRequest request, HttpServletResponse response,
                             AuthenticationException authException) throws IOException {
            write(response, 401, ApiResult.error("未登录或登录已过期，请重新登录"));
        }
    }

    /** 已登录但权限不足：返回 403 */
    @Component
    public static class DeniedHandler implements AccessDeniedHandler {
        @Override
        public void handle(HttpServletRequest request, HttpServletResponse response,
                           AccessDeniedException accessDeniedException) throws IOException {
            write(response, 403, ApiResult.error("权限不足，无权访问该功能"));
        }
    }

    /** 退出登录 */
    @Component
    public static class LogoutHandler implements LogoutSuccessHandler {
        @Override
        public void onLogoutSuccess(HttpServletRequest request, HttpServletResponse response,
                                    org.springframework.security.core.Authentication authentication) throws IOException {
            write(response, 200, ApiResult.ok());
        }
    }
}
