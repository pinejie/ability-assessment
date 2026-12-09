package com.company.ability;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 能力测评系统启动类
 */
@SpringBootApplication
@EnableScheduling
@MapperScan({"com.company.ability.mapper", "com.company.ability.idp.mapper"})
public class AbilityAssessmentApplication {

    public static void main(String[] args) {
        SpringApplication.run(AbilityAssessmentApplication.class, args);
    }
}
