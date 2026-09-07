package kr.smartfarm.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import kr.smartfarm.service.AlarmService;
import kr.smartfarm.service.ControlEngine;
import kr.smartfarm.service.DashboardService;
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
 * </pre>
 *
 * <p>작업을 지정하면 수행 후 즉시 종료한다. 지정하지 않으면 웹 서버로 동작한다.
 */
@Component
public class CommandLineTasks implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CommandLineTasks.class);

    private final ConfigurableApplicationContext context;
    private final SensorSimulator sensorSimulator;
    private final WeatherSimulator weatherSimulator;
    private final AlarmService alarmService;
    private final ControlEngine engine;
    private final DashboardService dashboard;
    private final ObjectMapper objectMapper;
    private final java.time.Clock clock;

    public CommandLineTasks(
            ConfigurableApplicationContext context,
            SensorSimulator sensorSimulator,
            WeatherSimulator weatherSimulator,
            AlarmService alarmService,
            ControlEngine engine,
            DashboardService dashboard,
            ObjectMapper objectMapper,
            java.time.Clock clock) {
        this.context = context;
        this.sensorSimulator = sensorSimulator;
        this.weatherSimulator = weatherSimulator;
        this.alarmService = alarmService;
        this.engine = engine;
        this.dashboard = dashboard;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!args.containsOption("task")) {
            return;
        }
        String task = args.getOptionValues("task").get(0);
        switch (task) {
            case "seed" -> seed(intOption(args, "hours", 24), intOption(args, "step", 10));
            case "tick" -> print(engine.tick());
            case "status" -> status();
            case "purge" -> log.info("계측값 {}건을 정리했습니다.", engine.purge());
            default -> log.error("알 수 없는 작업: {} (seed | tick | status | purge)", task);
        }
        System.exit(SpringApplication.exit(context, () -> 0));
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

    private void print(Object value) throws Exception {
        System.out.println(objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(value));
    }

    private static int intOption(ApplicationArguments args, String name, int defaultValue) {
        if (!args.containsOption(name)) {
            return defaultValue;
        }
        return Integer.parseInt(args.getOptionValues(name).get(0));
    }
}
