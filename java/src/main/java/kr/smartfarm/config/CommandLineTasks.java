package kr.smartfarm.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.Console;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import kr.smartfarm.service.AlarmService;
import kr.smartfarm.service.AuthService;
import kr.smartfarm.service.ControlEngine;
import kr.smartfarm.service.DashboardService;
import kr.smartfarm.service.NotFoundException;
import kr.smartfarm.service.SensorSimulator;
import kr.smartfarm.service.WeatherSimulator;
import kr.smartfarm.util.TimeUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

/**
 * 명령행 작업.
 *
 * <pre>
 *   java -jar smartfarm.jar --task=seed --hours=24   차트용 과거 계측값/알람 생성
 *   java -jar smartfarm.jar --task=tick              제어 엔진 1회 실행
 *   java -jar smartfarm.jar --task=status            현재 상태 요약 출력
 *   java -jar smartfarm.jar --task=purge             보관기간 지난 계측값 정리
 *   java -jar smartfarm.jar --task=set-password --username=evk0402   로그인 비밀번호 변경
 * </pre>
 *
 * <p>작업을 지정하면 수행 후 즉시 종료한다(실패하면 종료 코드 1). 지정하지 않으면 웹 서버로 동작한다.
 */
@Component
public class CommandLineTasks implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CommandLineTasks.class);

    private static final String NEW_PASSWORD_VARIABLE = "SMARTFARM_NEW_PASSWORD";

    private final ConfigurableApplicationContext context;
    private final SensorSimulator sensorSimulator;
    private final WeatherSimulator weatherSimulator;
    private final AlarmService alarmService;
    private final ControlEngine engine;
    private final DashboardService dashboard;
    private final AuthService auth;
    private final ObjectMapper objectMapper;
    private final java.time.Clock clock;

    public CommandLineTasks(
            ConfigurableApplicationContext context,
            SensorSimulator sensorSimulator,
            WeatherSimulator weatherSimulator,
            AlarmService alarmService,
            ControlEngine engine,
            DashboardService dashboard,
            AuthService auth,
            ObjectMapper objectMapper,
            java.time.Clock clock) {
        this.context = context;
        this.sensorSimulator = sensorSimulator;
        this.weatherSimulator = weatherSimulator;
        this.alarmService = alarmService;
        this.engine = engine;
        this.dashboard = dashboard;
        this.auth = auth;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!args.containsOption("task")) {
            return;
        }
        String task = String.join(",", args.getOptionValues("task"));
        boolean succeeded = true;
        switch (task) {
            case "seed" -> seed(intOption(args, "hours", 24), intOption(args, "step", 10));
            case "tick" -> print(engine.tick());
            case "status" -> status();
            case "purge" -> log.info("계측값 {}건을 정리했습니다.", engine.purgeAll());
            case "set-password" -> succeeded = setPassword(stringOption(args, "username", "evk0402"));
            default -> {
                log.error("알 수 없는 작업: {} (seed | tick | status | purge | set-password)", task);
                succeeded = false;
            }
        }
        int exitCode = succeeded ? 0 : 1;
        System.exit(SpringApplication.exit(context, () -> exitCode));
    }

    private boolean setPassword(String username) {
        try {
            auth.changePassword(username, readNewPassword());
        } catch (NotFoundException | IllegalArgumentException e) {
            log.error(e.getMessage());
            return false;
        }
        log.info("{} 계정의 비밀번호를 바꿨습니다. 기존 로그인은 모두 해제됩니다.", username);
        return true;
    }

    /** 콘솔에서 두 번 입력받는다. 콘솔이 없으면(스크립트, 컨테이너) 환경변수를 쓴다. */
    private static String readNewPassword() {
        Console console = System.console();
        char[] password = console == null ? null : console.readPassword("새 비밀번호(8자 이상): ");
        if (password == null) {
            String variable = System.getenv(NEW_PASSWORD_VARIABLE);
            if (variable == null || variable.isEmpty()) {
                throw new IllegalArgumentException(
                        "콘솔이 없으면 환경변수 %s 로 새 비밀번호를 지정하세요.".formatted(NEW_PASSWORD_VARIABLE));
            }
            return variable;
        }
        if (!Arrays.equals(password, console.readPassword("한 번 더 입력: "))) {
            throw new IllegalArgumentException("두 입력이 다릅니다.");
        }
        return new String(password);
    }

    private void seed(int hours, int stepMinutes) throws Exception {
        int readings = sensorSimulator.backfill(hours, stepMinutes);
        weatherSimulator.tick(sensorSimulator.isRaining());
        int alarms = alarmService.backfill(
                TimeUtil.toIso(TimeUtil.nowUtc(clock).minus(Duration.ofHours(hours))));
        log.info("계측값 {}건, 알람 {}건을 생성했습니다 (최근 {}시간).", readings, alarms, hours);
    }

    private void status() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", dashboard.health());
        body.put("counts", dashboard.counts());
        body.put("today", dashboard.todaySummary());
        body.put("sensors", dashboard.sensors().all().stream()
                .map(sensor -> Map.of("name", sensor.name(), "value", sensor.display()))
                .toList());
        print(body);
    }

    /** 로캘이 없는 환경(ssh, cron)에서는 표준 출력이 한글을 '?' 로 바꾸므로 UTF-8 로 출력한다. */
    private void print(Object value) throws Exception {
        PrintStream out = System.out.charset().newEncoder().canEncode('가')
                ? System.out
                : new PrintStream(System.out, true, StandardCharsets.UTF_8);
        out.println(objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(value));
    }

    private static int intOption(ApplicationArguments args, String name, int defaultValue) {
        return Integer.parseInt(stringOption(args, name, String.valueOf(defaultValue)));
    }

    private static String stringOption(ApplicationArguments args, String name, String defaultValue) {
        return args.containsOption(name) ? args.getOptionValues(name).get(0) : defaultValue;
    }
}
