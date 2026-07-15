package com.gov.application;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * 申请服务：在线申请、材料附件上传、办件查询，提交后通过 MQ 通知审批服务。
 */
@SpringBootApplication(scanBasePackages = {"com.gov.common.web", "com.gov.application"})
@EnableDiscoveryClient
@EnableFeignClients
@EnableCaching
@MapperScan("com.gov.application.mapper")
public class ApplicationServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(ApplicationServiceApplication.class, args);
    }
}
