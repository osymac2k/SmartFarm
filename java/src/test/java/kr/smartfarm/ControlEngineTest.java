package kr.smartfarm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import kr.smartfarm.config.SmartFarmProperties;
import kr.smartfarm.domain.ControlAction;
import kr.smartfarm.domain.ControlSource;
import kr.smartfarm.domain.DeviceState;
import kr.smartfarm.domain.Records.Device;
import kr.smartfarm.repository.AutomationRepository;
import kr.smartfarm.repository.ControlLogRepository;
import kr.smartfarm.repository.DeviceRepository;
import kr.smartfarm.repository.TimerRepository;
import kr.smartfarm.service.AlarmService;
import kr.smartfarm.service.AutomationEngine;
import kr.smartfarm.service.ControlEngine;
import kr.smartfarm.service.ControlService;
import kr.smartfarm.service.ScheduleEngine;
import kr.smartfarm.service.SensorSimulator;
import kr.smartfarm.service.SiteClock;
import kr.smartfarm.service.WeatherSimulator;
import kr.smartfarm.util.TimeUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.transaction.support.TransactionTemplate;

/** 제어 엔진 루프와 표준시. tests/test_engine.py 와 같은 경우를 확인한다. */
@DisplayName("제어 엔진")
class ControlEngineTest extends AbstractApiTest {

    private static final long LIGHT = 1;
    private static final long SWITCH = 5;

    @Autowired
    ControlService control;

    @Autowired
    AutomationEngine automation;

    @Autowired
    ScheduleEngine scheduler;

    @Autowired
    AutomationRepository rules;

    @Autowired
    TimerRepository timers;

    @Autowired
    DeviceRepository devices;

    @Autowired
    ControlLogRepository logs;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    SiteClock siteClock;

    private final SmartFarmProperties properties = new SmartFarmProperties();
    private final SensorSimulator sensorSimulator = mock(SensorSimulator.class);
    private final AlarmService alarms = mock(AlarmService.class);

    private ControlEngine engine(AutomationEngine automation) {
        return new ControlEngine(
                properties,
                sensorSimulator,
                mock(WeatherSimulator.class),
                alarms,
                automation,
                scheduler,
                sensors,
                siteClock,
                Clock.systemUTC());
    }

    @Test
    @DisplayName("한 단계가 실패해도 나머지는 실행한다")
    void failureInOneStepDoesNotStopTheOthers() {
        devices.updateState(SWITCH, DeviceState.ON, "2026-01-01T00:00:00Z");
        timers.set(SWITCH, false, ControlAction.OFF, "2026-01-01T00:10:00Z", 10, null);
        AutomationEngine broken = mock(AutomationEngine.class);
        when(sensorSimulator.tick(any())).thenThrow(new IllegalStateException("고장"));
        when(alarms.runOnce(any())).thenThrow(new IllegalStateException("고장"));
        doThrow(new IllegalStateException("고장")).when(broken).observe(any());
        when(broken.act(any())).thenThrow(new IllegalStateException("고장"));

        engine(broken).tick();
        assertThat(devices.findById(SWITCH).orElseThrow().state()).isEqualTo(DeviceState.OFF);
    }

    @Test
    @DisplayName("주기 실행과 즉시 실행이 겹치지 않는다")
    void ticksDoNotOverlap() throws Exception {
        AtomicInteger active = new AtomicInteger();
        List<Boolean> overlaps = Collections.synchronizedList(new ArrayList<>());
        when(alarms.runOnce(any())).thenAnswer(call -> {
            overlaps.add(active.incrementAndGet() > 1);
            Thread.sleep(20);
            active.decrementAndGet();
            return List.of();
        });

        ControlEngine engine = engine(automation);
        try (ExecutorService pool = Executors.newFixedThreadPool(5)) {
            pool.invokeAll(Collections.nCopies(5, engine::tick));
        }
        assertThat(overlaps).containsExactly(false, false, false, false, false);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("같은 장비에 내린 명령은 앞 명령이 끝나기를 기다린다")
    void commandWaitsForTheOneBeforeIt(boolean toggle) throws Exception {
        // 응답이 느린 장비에 명령이 겹치면, 나중 명령은 앞 명령의 결과를 보고 판단한다
        SlowControl slow = new SlowControl();
        Thread first = new Thread(() -> slow.execute(SWITCH, ControlAction.ON, ControlSource.MANUAL, null));
        first.start();
        slow.started.await();
        if (toggle) {
            slow.toggle(SWITCH, null);
        } else {
            slow.execute(SWITCH, ControlAction.OFF, ControlSource.MANUAL, null);
        }
        first.join();
        assertThat(slow.sent).containsExactly(ControlAction.ON, ControlAction.OFF);
        assertThat(devices.findById(SWITCH).orElseThrow().state()).isEqualTo(DeviceState.OFF);
    }

    @Test
    @DisplayName("여러 명령이 기다리면 들어온 순서대로 처리한다")
    void waitingCommandsRunInTheOrderGiven() throws Exception {
        SlowControl slow = new SlowControl();
        List<Thread> threads = new ArrayList<>();
        for (ControlAction action : List.of(ControlAction.ON, ControlAction.ON, ControlAction.OFF)) {
            Thread thread = new Thread(() -> slow.execute(SWITCH, action, ControlSource.MANUAL, null));
            threads.add(thread);
            thread.start();
            slow.started.await();
            Thread.sleep(50); // 앞 명령을 기다리기 시작할 때까지
        }
        for (Thread thread : threads) {
            thread.join();
        }
        assertThat(slow.sent).containsExactly(ControlAction.ON, ControlAction.OFF);
        assertThat(devices.findById(SWITCH).orElseThrow().state()).isEqualTo(DeviceState.OFF);
    }

    /** 응답하는 데 0.2초 걸리는 장비. */
    private class SlowControl extends ControlService {

        final CountDownLatch started = new CountDownLatch(1);
        final List<ControlAction> sent = Collections.synchronizedList(new ArrayList<>());

        SlowControl() {
            super(devices, logs, rules, timers, transaction, properties, Clock.systemUTC());
        }

        @Override
        public void send(Device device, ControlAction action) throws Exception {
            started.countDown();
            Thread.sleep(200);
            sent.add(action);
        }
    }

    @Test
    @DisplayName("오래된 계측값은 1시간마다 나누어 정리한다")
    void oldReadingsAreRemovedLittleByLittle() {
        properties.setTickSeconds(600);
        ControlEngine engine = engine(automation);
        String old = TimeUtil.toIso(Instant.now().minus(Duration.ofDays(40)));
        List<Object[]> rows = new ArrayList<>();
        for (int count = 0; count < ControlEngine.PURGE_BATCH + 3; count++) {
            rows.add(new Object[] {1L + count % 5, old, 1.0, null});
        }
        sensors.insertReadings(rows);
        long kept = reading("EXT_RAIN", 0.0);
        // 날짜가 틀린 채 켜졌을 때 바로잡을 수 있게, 켜고 1시간(6주기)이 지나야 시작한다
        assertThat(purged(engine, 7)).containsExactly(0, 0, 0, 0, 0, ControlEngine.PURGE_BATCH, 3);
        assertThat(jdbc.queryForList("SELECT id FROM sensor_reading", Long.class)).containsExactly(kept);

        reading("EXT_RAIN", 0.0, null, old);
        assertThat(purged(engine, 6)).containsExactly(0, 0, 0, 0, 0, 1);

        sensors.insertReadings(rows);
        assertThat(engine.purgeAll()).isEqualTo(rows.size());
    }

    private static List<Integer> purged(ControlEngine engine, int ticks) {
        return Stream.generate(() -> engine.tick().purgedReadings()).limit(ticks).toList();
    }

    @Test
    @DisplayName("조건을 평가하는 동안 들어온 수동 제어를 잊지 않는다")
    void commandDuringEvaluationIsNotForgotten() throws Exception {
        reading("EXT_RAIN", 0.0);
        automation.observe(TimeUtil.toIso(Instant.now()));
        Thread manual =
                new Thread(() -> control.execute(LIGHT, ControlAction.CLOSE, ControlSource.MANUAL, null));
        AutomationRepository watched = spy(new AutomationRepository(jdbc));
        doAnswer(call -> { // 규칙을 읽은 직후에 명령이 들어온다
                    Object read = call.callRealMethod();
                    manual.start();
                    manual.join(300);
                    return read;
                })
                .when(watched)
                .findAll(anyLong(), anyBoolean());

        new AutomationEngine(watched, sensors, control, transaction, properties, Clock.systemUTC())
                .observe(TimeUtil.toIso(Instant.now()));
        manual.join();
        assertThat(rules.findById(1).orElseThrow().conditionHandled()).isTrue();
    }

    @Test
    @DisplayName("tick 에서 오류가 나도 엔진은 계속 돈다")
    void errorInATickDoesNotStopTheEngine() {
        properties.setTickSeconds(1);
        when(sensorSimulator.tick(null)).thenAnswer(call -> {
            throw new StackOverflowError() {
                @Override
                public String getMessage() { // 오류를 기록하는 것도 실패한다
                    throw new StackOverflowError("시험");
                }
            };
        });

        ControlEngine engine = engine(automation);
        engine.startOnReady(); // 첫 tick 의 오류가 서버 기동을 막지 않는다
        try {
            verify(sensorSimulator, timeout(5000).atLeast(3)).tick(null);
            assertThat(engine.isRunning()).isTrue();
        } finally {
            engine.stop();
        }
        assertThat(engine.isRunning()).isFalse();
    }

    @Test
    @DisplayName("일정은 서버 설정이 아니라 사업장 표준시로 판단한다")
    void schedulesFollowTheSiteTimezone() throws Exception {
        jdbc.update("UPDATE site SET timezone = 'America/New_York'");
        String runTime = ZonedDateTime.now(ZoneId.of("America/New_York"))
                .minusMinutes(1)
                .format(DateTimeFormatter.ofPattern("HH:mm"));
        String created = mvc.perform(post("/api/schedules")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"house_id\":1,\"device_id\":5,\"name\":\"관수\",\"action\":\"on\",\"run_time\":\"%s\"}"
                                .formatted(runTime)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        Instant nextRun = Instant.parse(JsonPath.<String>read(created, "$.next_run_at"));
        assertThat(Duration.between(Instant.now(), nextRun)).isBetween(Duration.ofHours(22), Duration.ofHours(26));

        jdbc.update("UPDATE schedule_rule SET created_at = '2020-01-01T00:00:00Z'");
        mvc.perform(post("/api/engine/tick"));
        assertThat(devices.findById(SWITCH).orElseThrow().state()).isEqualTo(DeviceState.ON);
    }
}
