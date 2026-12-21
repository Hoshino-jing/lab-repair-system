package edu.gzit.campusbooklab;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 实验室设备报修工单系统 启动类
 * @EnableCaching  开启 Redis 缓存（设备台账、工程师负责范围）
 * @EnableScheduling 开启定时任务（工单超时预警）
 */
@EnableCaching
@EnableScheduling
@SpringBootApplication
public class RepairSystemApplication {

    public static void main(String[] args) {
        SpringApplication.run(RepairSystemApplication.class, args);
    }
}
