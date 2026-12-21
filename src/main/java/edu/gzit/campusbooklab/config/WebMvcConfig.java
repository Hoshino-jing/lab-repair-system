package edu.gzit.campusbooklab.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import javax.annotation.PostConstruct;
import java.nio.file.Paths;

/** 静态资源映射：上传的检修照片通过 /uploads/** 访问 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    @Value("${repair.upload-dir}")
    private String uploadDir;

    private String absoluteUploadDir;

    @PostConstruct
    public void init() {
        absoluteUploadDir = Paths.get(uploadDir).toAbsolutePath().normalize()
                .toString().replace('\\', '/');
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/uploads/**")
                .addResourceLocations("file:" + absoluteUploadDir + "/");
    }

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        // 首页跳转登录页
        registry.addRedirectViewController("/", "/login.html");
    }
}
