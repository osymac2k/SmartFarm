package kr.smartfarm.config;

import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/**
 * 빈 값으로 둔 SMARTFARM_* 환경변수를 지정하지 않은 것으로 본다(META-INF/spring.factories 로 등록).
 *
 * <p>그대로 두면 application.yml 의 기본값이 쓰이지 않는다. 빈 SMARTFARM_HOST 는 모든 주소에서 접속을 받게 한다.
 */
public class EmptyVariableFilter implements EnvironmentPostProcessor {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Map<String, Object> variables = new HashMap<>(environment.getSystemEnvironment());
        variables.entrySet().removeIf(variable ->
                variable.getKey().startsWith("SMARTFARM_") && variable.getValue().toString().isBlank());
        String name = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
        environment.getPropertySources().replace(name, new SystemEnvironmentPropertySource(name, variables));
    }
}
