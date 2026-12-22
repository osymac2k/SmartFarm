package kr.smartfarm.service;

import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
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
 *   <li>자동 제어 조건 평가</li>
 *   <li>도래한 일정 제어 실행(닫힘 조건이 충족된 장비는 열지 않는다)</li>
 *   <li>새로 충족된 자동 제어 규칙 실행</li>
 *   <li>보관기간이 지난 계측값 정리(1시간마다)</li>
 * </ol>
 */
@Service
public class ControlEngine {

    /** 한 번에 지우는 계측값. 지우는 동안에는 제어 결과를 저장할 수 없으므로, 많이 밀려 있으면 여러 주기에 나누어 지운다. */
    public static final int PURGE_BATCH = 5000;

    private static final int PURGE_INTERVAL_SEC = 3600;

    private static final Logger log = LoggerFactory.getLogger(ControlEngine.class);

    private final SmartFarmProperties properties;
    private final SensorSimulator sensorSimulator;
    private final WeatherSimulator weatherSimulator;
    private final AlarmService alarmService;
    private final AutomationEngine automationEngine;
    private final ScheduleEngine scheduleEngine;
    private final SensorRepository sensors;
    private final SiteClock siteClock;
    private final Clock clock;

    private final Object tickLock = new Object();

    private ScheduledExecutorService executor;
    private volatile ScheduledFuture<?> loop;
    private int ticksSincePurge;
    private volatile String lastTickAt;

    public ControlEngine(
            SmartFarmProperties properties,
            SensorSimulator sensorSimulator,
            WeatherSimulator weatherSimulator,
            AlarmService alarmService,
            AutomationEngine automationEngine,
            ScheduleEngine scheduleEngine,
            SensorRepository sensors,
            SiteClock siteClock,
            Clock clock) {
        this.properties = properties;
        this.sensorSimulator = sensorSimulator;
        this.weatherSimulator = weatherSimulator;
        this.alarmService = alarmService;
        this.automationEngine = automationEngine;
        this.scheduleEngine = scheduleEngine;
        this.sensors = sensors;
        this.siteClock = siteClock;
        this.clock = clock;
    }

    /** 1 tick 실행. 주기 실행과 '즉시 실행'이 겹쳐 같은 제어가 두 번 나가지 않게 한다. */
    public TickResult tick() {
        return tick(null);
    }

    /** now 를 기준 시각으로 1 tick 실행한다. null 이면 현재 시각. */
    public TickResult tick(Instant now) {
        synchronized (tickLock) {
            return runTick(now != null ? now : TimeUtil.nowUtc(clock));
        }
    }

    private TickResult runTick(Instant now) {
        String nowIso = TimeUtil.toIso(now);
        int readings = step("센서 수집", 0, this::simulate);
        List<AlarmService.RaisedAlarm> raised = step("알람", List.of(), () -> alarmService.runOnce(nowIso));
        step("자동 제어 조건", null, () -> {
            automationEngine.observe(nowIso);
            return null;
        });
        List<ScheduleEngine.ExecutedSchedule> executed =
                step("일정 제어", List.of(), () -> scheduleEngine.runOnce(now.atZone(siteClock.zone())));
        List<AutomationEngine.FiredRule> fired =
                step("자동 제어", List.of(), () -> automationEngine.act(nowIso));

        int purged = step("계측값 정리", 0, () -> purgeHourly(now));

        lastTickAt = nowIso;
        return new TickResult(nowIso, readings, raised, fired, executed, purged);
    }

    private int simulate() {
        if (!properties.isSimulatorEnabled()) {
            return 0;
        }
        int readings = sensorSimulator.tick(null);
        weatherSimulator.tick(sensorSimulator.isRaining());
        return readings;
    }

    /** 한 단계가 실패해도 나머지는 실행한다. 알람 오류 때문에 장비를 끄지 못하면 안 된다. */
    private static <T> T step(String name, T fallback, Supplier<T> run) {
        try {
            return run.get();
        } catch (Throwable e) {
            log.error("{} 처리 실패", name, e);
            return fallback;
        }
    }

    /** 기동 직후에는 지우지 않는다. 날짜가 틀린 채 켜졌다면 기록이 모두 사라지기 전에 바로잡을 시간이 필요하다. */
    private int purgeHourly(Instant now) {
        ticksSincePurge++;
        if ((long) ticksSincePurge * properties.getTickSeconds() < PURGE_INTERVAL_SEC) {
            return 0;
        }
        int purged = purge(now);
        if (purged < PURGE_BATCH) {
            ticksSincePurge = 0;
        }
        return purged;
    }

    /** 보관기간이 지난 계측값을 모두 지운다. 실행 중인 서버가 사이사이 저장할 수 있게 쉬어 가며 나누어 지운다. */
    public int purgeAll() {
        int total = 0;
        while (true) {
            int purged = purge(TimeUtil.nowUtc(clock));
            total += purged;
            if (purged < PURGE_BATCH) {
                return total;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return total;
            }
        }
    }

    private int purge(Instant now) {
        String cutoff = TimeUtil.toIso(now.minus(Duration.ofDays(properties.getReadingRetentionDays())));
        return sensors.purgeBefore(cutoff, PURGE_BATCH);
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void startOnReady() {
        if (!properties.isEngineEnabled() || !properties.isEngineAutostart() || executor != null) {
            return;
        }
        safeTick(); // 기동 직후 1회 수집하여 화면이 비지 않도록 한다
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "smartfarm-engine");
            thread.setDaemon(true);
            return thread;
        });
        loop = executor.scheduleWithFixedDelay(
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
        // 장비를 제어하는 도중에 끊기지 않도록 진행 중인 tick 이 끝나기를 기다린다
        executor.shutdown();
        try {
            executor.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        executor = null;
        log.info("제어 엔진 종료");
    }

    public boolean isRunning() {
        return loop != null && !loop.isDone();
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
                        "자동제어 {}건 / 일정제어 {}건 처리",
                        result.automation().size(),
                        result.schedule().size());
            }
        } catch (Throwable e) { // 메모리 부족 같은 Error 도 빠져나가면 주기 실행이 영구히 취소된다
            try {
                log.error("제어 엔진 tick 실패", e);
            } catch (Throwable ignored) {
                // 기록할 메모리조차 없어도 다음 주기는 실행한다
            }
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
