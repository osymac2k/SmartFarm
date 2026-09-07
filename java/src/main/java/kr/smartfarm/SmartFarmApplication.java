package kr.smartfarm;

import kr.smartfarm.config.SmartFarmProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/** 스마트팜 관제 시스템 (Spring Boot). */
@SpringBootApplication
@EnableConfigurationProperties(SmartFarmProperties.class)
public class SmartFarmApplication {

    public static void main(String[] args) {
        SpringApplication.run(SmartFarmApplication.class, args);
    }
}
