package kr.smartfarm;

import java.util.Arrays;
import kr.smartfarm.config.SmartFarmProperties;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/** 스마트팜 관제 시스템 (Spring Boot). */
@SpringBootApplication
@EnableConfigurationProperties(SmartFarmProperties.class)
public class SmartFarmApplication {

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(SmartFarmApplication.class);
        String[] arguments = args;
        if (new DefaultApplicationArguments(args).containsOption("task")) {
            // 명령행 작업은 실행 중인 서버와 포트가 겹치거나 제어 엔진을 따로 돌리지 않아야 한다
            application.setWebApplicationType(WebApplicationType.NONE);
            arguments = Arrays.copyOf(args, args.length + 1);
            arguments[args.length] = "--smartfarm.engine-autostart=false";
        }
        application.run(arguments);
    }
}
