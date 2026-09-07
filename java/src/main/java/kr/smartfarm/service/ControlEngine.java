package kr.smartfarm.service;

import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import kr.smartfarm.config.SmartFarmProperties;
import kr.smartfarm.repository.SensorRepository;
import kr.smartfarm.util.TimeUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * 제어 엔진 루프.
 *
 * <p>한 tick 마다 다음을 수행한다.
 * <ol>
 *   <li>센서/기상 수집(시뮬레이터 또는 실제 설비 드라이버)</li>
 *   <li>임계치 평가 → 알람 생성</li>
 *   <li>자동 제어 규칙 평가 → 장비 제어</li>
 *   <li>일정 제어 도래 확인 → 장비 제어</li>
 *   <li>보관기간이 지난 계측값 정리(하루 1회)</li>
 * </ol>
 */
@Service
public class ControlEngine {

    private static final Logger log = LoggerFactory.getLogger(ControlEngine.class);

    private final SmartFarmProperties properties;
    private final SensorSimulator sensorSimulator;
    private final WeatherSimulator weatherSimulator;
    private final AlarmService alarmService;
    private final AutomationEngine automationEngine;
    private final ScheduleEngine scheduleEngine;
    private final SensorRepository sensors;
    private final Clock clock;

    private ScheduledExecutorService executor;
    private Instant lastPurge;
    private volatile String lastTickAt;

    public ControlEngine(
            SmartFarmProperties properties,
            SensorSimulator sensorSimulator,
            WeatherSimulator weatherSimulator,
            AlarmService alarmService,
            AutomationEngine automationEngine,
            ScheduleEngine scheduleEngine,
            SensorRepository sensors,
            Clock clock) {
        this.properties = properties;
        this.sensorSimulator = sensorSimulator;
        this.weatherSimulator = weatherSimulator;
        this.alarmService = alarmService;
        this.automationEngine = automationEngine;
        this.scheduleEngine = scheduleEngine;
        this.sensors = sensors;
        this.clock = clock;
        this.lastPurge = TimeUtil.nowUtc(clock);
    }

    /** 1 tick 실행. */
    public TickResult tick() {
        String nowIso = TimeUtil.toIso(TimeUtil.nowUtc(clock));
        int readings = 0;
        if (properties.isSimulatorEnabled()) {
            readings = sensorSimulator.tick(null);
            weatherSimulator.tick(sensorSimulator.isRaining());
        }

        List<AlarmService.RaisedAlarm> raised = alarmService.runOnce(nowIso);
        List<AutomationEngine.FiredRule> fired = automationEngine.runOnce(nowIso);
        List<ScheduleEngine.ExecutedSchedule> executed = scheduleEngine.runOnce(null);

        int purged = 0;
        if (Duration.between(lastPurge, TimeUtil.nowUtc(clock)).toHours() >= 24) {
            purged = purge();
            lastPurge = TimeUtil.nowUtc(clock);
        }

        lastTickAt = nowIso;
        return new TickResult(nowIso, readings, raised, fired, executed, purged);
    }

    public int purge() {
        String cutoff = TimeUtil.toIso(
                TimeUtil.nowUtc(clock).minus(Duration.ofDays(properties.getReadingRetentionDays())));
        return sensors.purgeBefore(cutoff);
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void startOnReady() {
        if (!properties.isEngineEnabled() || executor != null) {
            return;
        }
        safeTick(); // 기동 직후 1회 수집하여 화면이 비지 않도록 한다
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "smartfarm-engine");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(
                this::safeTick, properties.getTickSeconds(), properties.getTickSeconds(), TimeUnit.SECONDS);
        log.info(
                "제어 엔진 시작 (tick={}s, simulator={})",
                properties.getTickSeconds(),
                properties.isSimulatorEnabled());
    }

    @PreDestroy
    public synchronized void stop() {
        if (executor == null) {
            return;
        }
        executor.shutdownNow();
        executor = null;
        log.info("제어 엔진 종료");
    }

    public boolean isRunning() {
        return executor != null && !executor.isShutdown();
    }

    public String getLastTickAt() {
        return lastTickAt;
    }

    /** 엔진은 어떤 오류에도 멈추지 않는다. */
    private void safeTick() {
        try {
            TickResult result = tick();
            if (!result.automation().isEmpty() || !result.schedule().isEmpty()) {
                log.info(
                        "자동제어 {}건 / 일정제어 {}건 실행",
                        result.automation().size(),
                        result.schedule().size());
            }
        } catch (Exception e) {
            log.error("제어 엔진 tick 실패", e);
        }
    }

    /** tick 실행 결과. */
    public record TickResult(
            String tickAt,
            int readings,
            List<AlarmService.RaisedAlarm> alarms,
            List<AutomationEngine.FiredRule> automation,
            List<ScheduleEngine.ExecutedSchedule> schedule,
            int purgedReadings) {
    }
}
