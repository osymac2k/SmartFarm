package kr.smartfarm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;

import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
import kr.smartfarm.config.SmartFarmProperties;
import kr.smartfarm.domain.ControlAction;
import kr.smartfarm.domain.ControlSource;
import kr.smartfarm.domain.DeviceState;
import kr.smartfarm.domain.LogicOp;
import kr.smartfarm.domain.Operator;
import kr.smartfarm.domain.Records.NewCondition;
import kr.smartfarm.domain.ScheduleType;
import kr.smartfarm.repository.AutomationRepository;
import kr.smartfarm.repository.ControlLogRepository;
import kr.smartfarm.repository.DeviceRepository;
import kr.smartfarm.repository.ScheduleRepository;
import kr.smartfarm.repository.TimerRepository;
import kr.smartfarm.service.AlarmService;
import kr.smartfarm.service.AutomationEngine;
import kr.smartfarm.service.ControlEngine;
import kr.smartfarm.service.ControlService;
import kr.smartfarm.service.DashboardService;
import kr.smartfarm.service.ScheduleEngine;
import kr.smartfarm.service.SensorSimulator;
import kr.smartfarm.service.SiteClock;
import kr.smartfarm.service.WeatherSimulator;
import kr.smartfarm.util.TimeUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 자동·일정·수동 제어가 부딪힐 때의 규칙.
 *
 * <p>실제 장비가 연결되는 부분이라 상황별로 시간을 흘려보내며 확인한다.
 * tests/test_control_policy.py 와 같은 시나리오를 유지한다.
 */
@DisplayName("제어 우선순위")
class ControlPolicyTest extends AbstractIntegrationTest {

    private static final long LIGHT = 1;
    private static final long FAN = 4;
    private static final long SWITCH = 5;
    private static final long RAIN_SENSOR = 3;
    private static final long TEMPERATURE_SENSOR = 4;
    private static final long OPEN_WHEN_DRY_OR_HOT = 1;

    @MockitoSpyBean
    ControlService control;

    @Autowired
    ControlEngine engine;

    @Autowired
    AutomationEngine automation;

    @Autowired
    AlarmService alarmService;

    @Autowired
    DashboardService dashboard;

    @Autowired
    AutomationRepository rules;

    @Autowired
    ScheduleRepository schedules;

    @Autowired
    TimerRepository timers;

    @Autowired
    DeviceRepository devices;

    @Autowired
    ControlLogRepository logs;

    @Autowired
    SmartFarmProperties properties;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    SiteClock siteClock;

    // -- 시계를 직접 움직이며 엔진을 돌리는 도우미 ------------------------------
    private Instant now;
    private boolean raining;
    private double temperature;

    /** 값을 보내지 않는 센서. */
    private Set<Long> dead;

    /** 시작 시각은 한국 시간 9월 6일(일) 12:00. */
    @BeforeEach
    void startAtNoon() {
        now = Instant.parse("2026-09-06T03:00:00Z");
        jdbc.update("UPDATE schedule_rule SET enabled = 0");
        weather(false, 22.0);
        dead = Set.of();
    }

    private void weather(boolean raining, double temperature) {
        this.raining = raining;
        this.temperature = temperature;
    }

    private void sense() {
        String at = TimeUtil.toIso(now);
        sensors.insertReadings(Stream.of(
                        new Object[] {3L, at, raining ? 1.0 : 0.0, null},
                        new Object[] {4L, at, temperature, null},
                        new Object[] {5L, at, 50.0, null})
                .filter(row -> !dead.contains(row[0]))
                .toList());
    }

    private void tick() {
        sense();
        engine.tick(now);
    }

    private void run(double minutes) {
        int step = minutes < 30 ? 10 : 30; // 긴 구간은 주기를 늘려 빠르게 확인한다
        for (int count = 0; count < (int) (minutes * 60 / step); count++) {
            now = now.plusSeconds(step);
            tick();
        }
    }

    private void pass(Duration duration) {
        now = now.plus(duration);
    }

    private void manual(long deviceId, ControlAction action) {
        control.execute(deviceId, action, ControlSource.MANUAL, null, null, false, TimeUtil.toIso(now), null);
    }

    private long schedule(long deviceId, ControlAction action, String runTime, Integer durationMin) {
        return schedule(deviceId, action, runTime, durationMin, ScheduleType.DAILY, null);
    }

    private long schedule(
            long deviceId,
            ControlAction action,
            String runTime,
            Integer durationMin,
            ScheduleType type,
            String runDate) {
        long id = schedules.create(1, deviceId, "시험", action, type, runTime, runDate, null, durationMin, true, 0);
        jdbc.update("UPDATE schedule_rule SET created_at = ? WHERE id = ?", TimeUtil.toIso(now), id);
        return id;
    }

    private DeviceState state(long deviceId) {
        return devices.findById(deviceId).orElseThrow().state();
    }

    private long rule(long deviceId, ControlAction action, long sensorId, Operator operator, double value) {
        return rules.createRule(
                1,
                deviceId,
                "시험",
                action,
                LogicOp.AND,
                60,
                true,
                0,
                List.of(new NewCondition(sensorId, operator, value, null, 0)));
    }

    private long switches(long deviceId) {
        return results(deviceId, "success");
    }

    private long results(long deviceId, String result) {
        return logs.findRecent(1, 5000, null, deviceId).stream()
                .filter(log -> log.result().equals(result))
                .count();
    }

    /** 이 장비들만 응답하지 않게 한다. */
    private void breakDevices(Long... deviceIds) throws Exception {
        Set<Long> broken = Set.of(deviceIds);
        doThrow(new SocketTimeoutException("응답 없음"))
                .when(control)
                .send(argThat(device -> device != null && broken.contains(device.id())), any());
    }

    // -- 수동 제어와 자동 제어 ---------------------------------------------------
    @Test
    @DisplayName("조건이 계속 충족돼 있어도 수동 제어를 되돌리지 않는다")
    void manualControlIsNotUndoneWhileConditionStaysTrue() {
        run(1);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.OPEN); // 감우 = 비안옴 → 열림

        manual(LIGHT, ControlAction.CLOSE);
        run(180);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED);
    }

    @Test
    @DisplayName("비가 새로 내리면 수동 제어보다 우선해 바로 닫는다")
    void newConditionOverridesEarlierManualControl() {
        run(1);
        manual(LIGHT, ControlAction.OPEN);
        weather(true, 22.0);
        run(1);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED);
    }

    @Test
    @DisplayName("기준 근처에서 흔들리는 값이 수동 제어를 되돌리지 않는다")
    void noiseAroundThresholdDoesNotUndoManualControl() {
        weather(false, 28.5);
        run(1);
        assertThat(state(FAN)).isEqualTo(DeviceState.OPEN); // 온도1 > 28 → 열림
        manual(FAN, ControlAction.CLOSE);
        for (int step = 0; step < 12; step++) { // 24분 동안 27.9 / 28.1 로 흔들린다
            weather(false, step % 2 == 0 ? 27.9 : 28.1);
            run(2);
            assertThat(state(FAN)).isEqualTo(DeviceState.CLOSED);
        }
        run(10);
        assertThat(state(FAN)).isEqualTo(DeviceState.OPEN); // 유지 시간(30분) 뒤에는 새 충족으로 본다
    }

    @Test
    @DisplayName("오래 멈췄다 돌아오면 그때의 조건으로 다시 판단한다")
    void longOutageRearmsRule() {
        weather(false, 33.0);
        run(1);
        manual(FAN, ControlAction.CLOSE);
        pass(Duration.ofHours(8)); // 서버가 꺼져 있던 동안 상황을 알 수 없다
        run(1);
        assertThat(state(FAN)).isEqualTo(DeviceState.OPEN);
    }

    @Test
    @DisplayName("잠깐 재기동해도 수동 제어가 유지된다")
    void shortRestartKeepsManualControl() {
        weather(false, 33.0);
        run(1);
        manual(FAN, ControlAction.CLOSE);
        pass(Duration.ofMinutes(3));
        Clock clock = Clock.systemUTC();
        var automation = new AutomationEngine(rules, sensors, control, transaction, properties, clock);
        var scheduler = new ScheduleEngine(schedules, timers, logs, control, automation, transaction, properties);
        engine = new ControlEngine(
                properties,
                mock(SensorSimulator.class),
                mock(WeatherSimulator.class),
                alarmService,
                automation,
                scheduler,
                sensors,
                siteClock,
                clock);
        run(2);
        assertThat(state(FAN)).isEqualTo(DeviceState.CLOSED);
    }

    @Test
    @DisplayName("규칙을 껐다 켜면 현재 조건으로 동작한다")
    void reenabledRuleActsOnCurrentCondition() {
        run(1);
        manual(LIGHT, ControlAction.CLOSE);
        rules.setEnabled(OPEN_WHEN_DRY_OR_HOT, false);
        run(1);
        rules.setEnabled(OPEN_WHEN_DRY_OR_HOT, true);
        run(3);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.OPEN);
    }

    @Test
    @DisplayName("닫으라는 명령이 비 규칙을 멈추지 않는다")
    void closeCommandDoesNotSilenceRainRule() {
        weather(true, 22.0);
        run(1);
        manual(LIGHT, ControlAction.CLOSE); // 이미 닫혀 있는데 한 번 더 닫는다
        weather(false, 22.0);
        run(3);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.OPEN);
        weather(true, 22.0);
        run(3);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED); // 비가 다시 오면 기다리지 않고 닫는다
    }

    @Test
    @DisplayName("대기 중인 규칙도 나중에 내린 명령을 되돌리지 않는다")
    void laterCommandAlsoStopsAWaitingRule() {
        weather(false, 29.0);
        run(1);
        manual(FAN, ControlAction.CLOSE); // 12:31 까지 유지
        weather(false, 27.5);
        run(1);
        weather(false, 29.0);
        schedule(FAN, ControlAction.CLOSE, "12:28", null);
        run(60);
        assertThat(state(FAN)).isEqualTo(DeviceState.CLOSED); // 12:28 의 닫기가 12:31 에 뒤집히지 않는다
    }

    @Test
    @DisplayName("장비가 지원하지 않는 옛 규칙은 무시한다")
    void unsupportedRuleFromOlderVersionIsIgnored() {
        jdbc.update(
                "INSERT INTO automation_rule (id, house_id, device_id, name, action) VALUES (90, 1, ?, '옛 규칙', 'off')",
                FAN);
        jdbc.update(
                "INSERT INTO automation_condition (rule_id, sensor_id, operator, value_num) VALUES (90, 4, '>', 0)");
        weather(false, 33.0);
        run(1);
        assertThat(state(FAN)).isEqualTo(DeviceState.OPEN);
    }

    // -- 서로 반대되는 규칙 -------------------------------------------------------
    @Test
    @DisplayName("반대되는 규칙이 겹치면 닫힘이 이기고 장비가 흔들리지 않는다")
    void closingRuleWinsAndDeviceDoesNotFlap() {
        weather(true, 31.0); // 온도는 열림, 비는 닫힘을 요구
        run(60);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED);
        assertThat(switches(LIGHT)).isZero();
    }

    @Test
    @DisplayName("밀려난 규칙은 충돌이 끝나면 다시 동작한다")
    void overruledRuleActsWhenConflictEnds() {
        weather(false, 31.0);
        run(3);
        weather(true, 31.0);
        run(3);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED);
        weather(false, 31.0);
        run(3);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.OPEN);
        assertThat(switches(LIGHT)).isEqualTo(3);
    }

    // -- 오래된 계측값 ------------------------------------------------------------
    @Test
    @DisplayName("오래된 계측값으로 장비를 움직이거나 알람을 내지 않는다")
    void staleReadingDoesNotSwitchOrAlarm() {
        reading("H1_TEMP1", 40.0, null, TimeUtil.toIso(now.minus(Duration.ofDays(3))));
        engine.tick(now);
        assertThat(switches(FAN)).isZero();
        assertThat(alarmService.runOnce(TimeUtil.toIso(now))).isEmpty();
    }

    @Test
    @DisplayName("센서가 잠깐 끊긴 것을 조건 변화로 보지 않는다")
    void sensorDropoutIsNotTreatedAsConditionChange() {
        weather(false, 33.0);
        run(1);
        manual(FAN, ControlAction.CLOSE);
        dead = Set.of(TEMPERATURE_SENSOR);
        run(4);
        dead = Set.of();
        run(35);
        assertThat(state(FAN)).isEqualTo(DeviceState.CLOSED);
    }

    @Test
    @DisplayName("비가 오는 중에 감우 센서가 끊기면 비가 그친 것이 확인될 때까지 열지 않는다")
    void deadRainSensorKeepsDeviceClosed() {
        weather(true, 31.0);
        run(3);
        schedule(LIGHT, ControlAction.OPEN, "12:20", null);
        dead = Set.of(RAIN_SENSOR);
        run(60);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED);
        dead = Set.of();
        weather(false, 31.0);
        run(3);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.OPEN);
    }

    @Test
    @DisplayName("충족된 적 없는 닫힘 조건은 센서가 없어도 열기를 막지 않는다")
    void unknownClosingConditionDoesNotBlockOpening() {
        dead = Set.of(RAIN_SENSOR); // 한 번도 비가 확인된 적이 없다
        weather(false, 31.0);
        run(3);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.OPEN);
    }

    @Test
    @DisplayName("미래 시각이나 숫자가 아닌 값이 정상 값을 가리지 않는다")
    void futureOrBrokenReadingsDoNotHideGoodOnes() {
        reading("EXT_RAIN", 0.0, null, "2036-01-01T00:00:00Z");
        manual(LIGHT, ControlAction.OPEN);
        weather(true, 22.0);
        run(1);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED);

        jdbc.update(
                "INSERT INTO sensor_reading (sensor_id, measured_at, value) VALUES (?, ?, 'ERR')",
                TEMPERATURE_SENSOR,
                TimeUtil.toIso(now.plusSeconds(1)));
        dead = Set.of(TEMPERATURE_SENSOR);
        run(1);
        assertThat(state(FAN)).isEqualTo(DeviceState.CLOSED); // 'ERR' 를 0도로 읽거나 멈추지 않는다
        assertThat(dashboard.sensors().internal().get(0).sensors().get(0).display()).isEqualTo("-");
    }

    @Test
    @DisplayName("시계가 틀렸던 동안의 기록이 이후의 제어를 막지 않는다")
    void clockJumpDoesNotBlockControl() {
        weather(false, 33.0);
        pass(Duration.ofDays(400));
        run(1);
        manual(FAN, ControlAction.CLOSE);
        pass(Duration.ofDays(-400)); // 틀어졌던 시계가 바로잡혔다
        schedule(SWITCH, ControlAction.ON, "12:05", null);
        jdbc.update("UPDATE schedule_rule SET last_run_at = '2027-10-11T03:05:00Z' WHERE run_time = '12:05'");
        run(8);
        assertThat(List.of(state(FAN), state(SWITCH))).containsExactly(DeviceState.OPEN, DeviceState.ON);
    }

    @Test
    @DisplayName("센서가 하나라도 끊기면 수신지연으로 표시한다")
    void healthReportsAnyStaleSensor() {
        for (String code : List.of("EXT_TEMP", "EXT_HUMI", "EXT_RAIN", "H1_HUMI1", "H1_STEMP", "H1_SMOIS", "H1_EC")) {
            reading(code, 1.0);
        }
        reading("H1_TEMP1", 20.0, null, "2026-01-01T00:00:00Z");

        var health = dashboard.health();
        assertThat(health.state()).isEqualTo("stale");
        assertThat(health.staleSensors()).containsExactly("온도1");
    }

    @Test
    @DisplayName("0/1 만 적재된 감우 값으로도 비 규칙이 동작한다")
    void rainValueWithoutTextTriggersRainRule() {
        manual(LIGHT, ControlAction.OPEN);
        weather(true, 22.0); // tick 은 state_text 없이 0/1 만 적재한다
        run(1);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED);
    }

    // -- 일정 제어 ---------------------------------------------------------------
    @Test
    @DisplayName("새로 등록하거나 다시 켠 일정은 지난 시각을 따라잡지 않는다")
    void newOrReenabledScheduleIgnoresPastTime() {
        long created = schedule(SWITCH, ControlAction.ON, "11:40", null); // 20분 전 시각으로 등록
        run(1);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);

        jdbc.update("UPDATE schedule_rule SET created_at = '2020-01-01T00:00:00Z' WHERE id = ?", created);
        schedules.setEnabled(created, false, TimeUtil.toIso(now));
        schedules.setEnabled(created, true, TimeUtil.toIso(now));
        run(1);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
    }

    @Test
    @DisplayName("이미 켜진 일정을 다시 켜도 도래한 실행이 취소되지 않는다")
    void enablingAnEnabledScheduleDoesNotCancelIt() {
        long scheduleId = schedule(SWITCH, ControlAction.ON, "12:05", null);
        pass(Duration.ofMinutes(6));
        schedules.setEnabled(scheduleId, true, TimeUtil.toIso(now));
        run(1);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
    }

    @Test
    @DisplayName("놓친 일정이 여러 건이면 마지막 상태로만 맞춘다")
    void missedSchedulesEndInTheLatestState() {
        schedule(SWITCH, ControlAction.OFF, "12:20", null); // 먼저 등록했지만 나중 시각
        schedule(SWITCH, ControlAction.ON, "12:10", null);
        pass(Duration.ofMinutes(30)); // 12:00~12:30 서버 중단
        run(1);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
        assertThat(switches(SWITCH)).isZero(); // 켰다 끄는 불필요한 동작도 없다
    }

    @Test
    @DisplayName("일정으로 닫은 장비를 자동 제어가 다시 열지 않는다")
    void scheduledCloseIsNotReopenedByAutomation() {
        run(1);
        schedule(LIGHT, ControlAction.CLOSE, "12:05", null);
        run(120);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED);
    }

    @Test
    @DisplayName("닫힘 조건이 충족돼 있으면 일정이 열지 않고 이력에 남긴다")
    void scheduleDoesNotOpenAgainstClosingRule() {
        weather(true, 22.0);
        schedule(LIGHT, ControlAction.OPEN, "12:05", 10);
        run(30);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED);

        var log = logs.findRecent(1, 1, null, LIGHT).get(0);
        assertThat(log.result()).isEqualTo("failed");
        assertThat(log.message()).isEqualTo("자동 제어 조건(감우 = 비내림)이 충족되어 실행하지 않았습니다.");
    }

    @Test
    @DisplayName("지속 시간이 끝나면 반대 동작을 한다")
    void durationEndsWithOppositeAction() {
        schedule(SWITCH, ControlAction.ON, "12:05", 10);
        run(10);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
        run(6);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
        assertThat(switches(SWITCH)).isEqualTo(2);
    }

    @Test
    @DisplayName("오래 멈추거나 일정을 꺼도 종료 동작은 실행된다")
    void durationSurvivesLongOutageAndDisable() {
        long scheduleId = schedule(SWITCH, ControlAction.ON, "12:05", 10);
        run(6);
        schedules.setEnabled(scheduleId, false, TimeUtil.toIso(now));
        pass(Duration.ofHours(5));
        tick();
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
    }

    @Test
    @DisplayName("손으로 끈 장비를 일정의 종료 동작이 다시 켜지 않는다")
    void manualOffIsNotReopenedByDurationEnd() {
        manual(SWITCH, ControlAction.ON);
        schedule(SWITCH, ControlAction.OFF, "12:05", 10);
        run(6);
        manual(SWITCH, ControlAction.OFF);
        run(20);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-02-30", "0001-01-01", "9999-12-31"})
    @DisplayName("잘못 저장된 일정 하나가 다른 일정을 막지 않는다")
    void brokenScheduleDoesNotStopOthers(String runDate) {
        schedule(SWITCH, ControlAction.OFF, "00:00", null, ScheduleType.ONCE, runDate);
        schedule(SWITCH, ControlAction.ON, "12:05", 10);
        run(6);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
        run(10);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
    }

    @Test
    @DisplayName("이전 버전이 저장한 정지의 지속 시간은 무시한다")
    void durationOfAStopFromAnOlderVersionIsIgnored() {
        schedule(SWITCH, ControlAction.STOP, "12:05", 5);
        schedule(SWITCH, ControlAction.OFF, "12:05", 10);
        manual(SWITCH, ControlAction.ON);
        run(29);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
        assertThat(switches(SWITCH)).isEqualTo(2);
    }

    @Test
    @DisplayName("켜져 있는 장비를 한 번 더 켜도 예약된 끄기는 남는다")
    void manualCommandKeepsPendingOff() {
        schedule(SWITCH, ControlAction.ON, "12:05", 10);
        run(6);
        manual(SWITCH, ControlAction.ON);
        run(12);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 3, 9})
    @DisplayName("이어지는 일정은 마지막 종료 시각까지 켜 둔다")
    void backToBackDurationsRunToTheLastEnd(int offset) {
        pass(Duration.ofSeconds(offset)); // 확인 주기가 정각과 어긋나 있어도 같아야 한다
        schedule(SWITCH, ControlAction.ON, "12:05", 10);
        schedule(SWITCH, ControlAction.ON, "12:15", 10);
        run(21);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
        run(6);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
    }

    @Test
    @DisplayName("겹쳐 실행된 짧은 일정이 긴 일정을 끊지 않는다")
    void shorterOverlappingRunDoesNotCutTheLongerOne() {
        schedule(SWITCH, ControlAction.ON, "12:05", 60);
        schedule(SWITCH, ControlAction.ON, "12:15", 5);
        run(29);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
        run(37);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
    }

    @Test
    @DisplayName("종료 시각이 없는 실행은 이전 실행의 종료로 꺼지지 않는다")
    void openEndedRunOutlivesAnEarlierDuration() {
        schedule(SWITCH, ControlAction.ON, "12:05", 10);
        schedule(SWITCH, ControlAction.ON, "12:10", null);
        run(29);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
    }

    @Test
    @DisplayName("하루 종일 켜는 일정이 다음 날 실행을 끄지 않는다")
    void allDayDurationDoesNotSwitchOffItsNextRun() {
        pass(Duration.ofSeconds(4));
        schedule(SWITCH, ControlAction.ON, "12:05", 1440);
        run(6);
        pass(Duration.ofHours(23).plusMinutes(55));
        run(29);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
    }

    @Test
    @DisplayName("끊긴 실행의 종료가 손으로 연 장비를 닫지 않는다")
    void endOfACutRunDoesNotUndoAManualOpen() {
        schedule(LIGHT, ControlAction.OPEN, "12:05", 20);
        run(6);
        weather(true, 22.0);
        run(3);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED); // 비가 와서 실행이 끊겼다
        manual(LIGHT, ControlAction.OPEN);
        run(28);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.OPEN); // 끊긴 실행의 종료 시각(12:25)에 다시 닫지 않는다
    }

    @Test
    @DisplayName("더 늦은 일정에 밀린 시작은 종료를 예약하지 않는다")
    void supersededStartLeavesNoEnd() {
        schedule(SWITCH, ControlAction.ON, "12:05", 10);
        schedule(SWITCH, ControlAction.ON, "12:20", null);
        pass(Duration.ofMinutes(30));
        run(29);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON); // 나중 일정에는 종료 시각이 없다
    }

    @Test
    @DisplayName("너무 늦은 '다시 켜기'는 하지 않는다")
    void lateReopeningIsDropped() {
        manual(SWITCH, ControlAction.ON);
        schedule(SWITCH, ControlAction.OFF, "12:05", 10);
        run(6);
        pass(Duration.ofHours(3));
        run(1);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
    }

    @Test
    @DisplayName("제때 도래한 '다시 켜기'는 실행한다")
    void reopeningWorksOnTime() {
        manual(SWITCH, ControlAction.ON);
        schedule(SWITCH, ControlAction.OFF, "12:05", 10);
        run(17);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
    }

    // -- 명령이 남긴 효과가 끝나는 시점 -------------------------------------------
    @Test
    @DisplayName("장비가 다시 움직이면 이전 명령을 지키던 것도 끝난다")
    void holdEndsWhenTheDeviceMovesAgain() {
        weather(true, 22.0);
        run(1);
        manual(LIGHT, ControlAction.OPEN); // 비 규칙이 12:31 까지 쉰다
        run(1);
        manual(LIGHT, ControlAction.CLOSE);
        run(1);
        weather(false, 22.0);
        run(3);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.OPEN); // 비가 그쳐 자동 제어가 열었다
        weather(true, 22.0);
        run(3);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED); // 취소된 열기 명령 때문에 비를 맞지 않는다
    }

    @Test
    @DisplayName("비가 오는 동안 내린 닫기 명령은 비가 그친 뒤에도 지킨다")
    void closeCommandDuringRainIsKeptAfterTheRain() {
        weather(false, 31.0);
        run(1);
        weather(true, 31.0);
        run(2);
        manual(LIGHT, ControlAction.CLOSE); // 이미 비 때문에 닫혀 있지만 닫아 두라고 했다
        run(2);
        weather(false, 31.0);
        jdbc.update("DELETE FROM automation_condition WHERE rule_id = 1 AND sensor_id = 3"); // 더우면 열림만 남긴다
        run(120);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED);
    }

    @Test
    @DisplayName("단계 제어 장비의 꺼짐은 닫힘 규칙과 같은 방향이다")
    void levelDeviceOffAgreesWithClosingRule() {
        jdbc.update("UPDATE device SET control_kind = 'level' WHERE id = ?", LIGHT);
        weather(true, 22.0);
        run(1);
        manual(LIGHT, ControlAction.OFF); // 화면은 단계 제어 장비에 켜짐/꺼짐을 보낸다
        weather(false, 22.0);
        run(3);
        weather(true, 22.0);
        run(3);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED);
    }

    @Test
    @DisplayName("비가 그친 뒤의 상태는 마지막 명령이 정한다")
    void lastCommandDecidesWhatHappensAfterTheRain() {
        weather(false, 31.0);
        run(1);
        manual(LIGHT, ControlAction.CLOSE);
        run(1);
        manual(LIGHT, ControlAction.OPEN);
        weather(true, 31.0);
        run(3);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED);
        weather(false, 31.0);
        run(3);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.OPEN); // 이미 취소된 닫기 명령에 묶이지 않는다
    }

    @Test
    @DisplayName("같은 명령을 한 번 더 내려도 유지 시간이 짧아지지 않는다")
    void repeatedCommandDoesNotShortenTheHold() {
        weather(false, 29.0);
        run(1);
        manual(FAN, ControlAction.CLOSE); // 12:31 까지 유지
        weather(false, 27.0);
        run(4);
        manual(FAN, ControlAction.CLOSE);
        run(1);
        weather(false, 29.0);
        run(20);
        assertThat(state(FAN)).isEqualTo(DeviceState.CLOSED);
    }

    @Test
    @DisplayName("기다리던 규칙이 오래된 계측값으로 동작하지 않는다")
    void waitingRuleDoesNotActOnAnOldReading() {
        weather(false, 29.0);
        run(1);
        manual(FAN, ControlAction.CLOSE); // 12:31 까지 유지
        weather(false, 27.0);
        run(1);
        weather(false, 29.0);
        run(20);
        dead = Set.of(TEMPERATURE_SENSOR);
        run(60);
        assertThat(state(FAN)).isEqualTo(DeviceState.CLOSED);
    }

    // -- 한 주기에 여러 제어가 겹칠 때 --------------------------------------------
    @Test
    @DisplayName("장비는 한 주기에 한 번만 움직인다")
    void deviceMovesAtMostOncePerTick() {
        weather(true, 22.0);
        run(1);
        long before = switches(LIGHT);
        schedule(LIGHT, ControlAction.CLOSE, "12:05", null);
        pass(Duration.ofMinutes(8));
        weather(false, 22.0); // 꺼져 있던 동안 비가 그치고 닫힘 일정도 지났다
        tick();
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED);
        assertThat(switches(LIGHT)).isEqualTo(before);
    }

    @ParameterizedTest
    @CsvSource({"60, 10", "10, 60", ", 10", "10, "})
    @DisplayName("같은 시각의 일정은 가장 오래 유지하는 것을 따른다")
    void sameTimeRunsLastAsLongAsTheLongest(Integer first, Integer second) {
        schedule(SWITCH, ControlAction.ON, "12:05", first);
        schedule(SWITCH, ControlAction.ON, "12:05", second);
        boolean openEnded = first == null || second == null;
        run(29);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
        run(50);
        assertThat(state(SWITCH)).isEqualTo(openEnded ? DeviceState.ON : DeviceState.OFF);
        assertThat(switches(SWITCH)).isEqualTo(openEnded ? 1 : 2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"manual", "schedule", "rule"})
    @DisplayName("도중에 끊긴 실행이 이후의 실행을 늘리지 않는다")
    void runThatWasCutShortDoesNotExtendLaterRuns(String by) {
        schedule(SWITCH, ControlAction.ON, "12:05", 60);
        schedule(SWITCH, ControlAction.ON, "12:20", 5);
        if (by.equals("schedule")) {
            schedule(SWITCH, ControlAction.OFF, "12:10", null);
        }
        if (by.equals("rule")) {
            rule(SWITCH, ControlAction.OFF, TEMPERATURE_SENSOR, Operator.GT, 40);
        }
        run(10);
        if (by.equals("manual")) {
            manual(SWITCH, ControlAction.OFF);
        }
        if (by.equals("rule")) {
            weather(false, 45.0);
        }
        run(5);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
        weather(false, 22.0);
        run(8);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
        run(5);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF); // 12:25. 끊긴 실행의 종료 시각(13:05)을 기다리지 않는다
    }

    @ParameterizedTest
    @CsvSource({"5, OFF, 2", "20, OFF, 2", "2, ON, 4"})
    @DisplayName("잠시 끈 장비는 원래 실행이 남아 있을 때만 다시 켠다")
    void pauseResumesOnlyWhileTheRunLasts(int minutes, DeviceState after, int switches) {
        schedule(SWITCH, ControlAction.ON, "12:05", 10);
        schedule(SWITCH, ControlAction.OFF, "12:10", minutes);
        run(12.5);
        assertThat(state(SWITCH)).isEqualTo(after);
        run(29);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF); // 원래 실행이 끝날 시각을 넘겨 켜 두지 않는다
        assertThat(switches(SWITCH)).isEqualTo(switches);
    }

    @Test
    @DisplayName("닫힘 조건이 충족돼 있으면 '다시 켜기'를 거부한다")
    void reopeningIsRefusedWhileAClosingRuleHolds() {
        rule(SWITCH, ControlAction.OFF, TEMPERATURE_SENSOR, Operator.GT, 40);
        manual(SWITCH, ControlAction.ON);
        schedule(SWITCH, ControlAction.OFF, "12:05", 10);
        run(8);
        weather(false, 45.0);
        run(10);
        weather(false, 22.0);
        run(28);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF); // 거부된 '다시 켜기'를 나중에 실행하지도 않는다
        assertThat(results(SWITCH, "failed")).isEqualTo(1);
    }

    @Test
    @DisplayName("잠시 꺼 둔 동안 손으로 켜면 '다시 켜기'는 취소된다")
    void manualOnDuringAPauseCancelsTheResume() {
        manual(SWITCH, ControlAction.ON);
        schedule(SWITCH, ControlAction.OFF, "12:05", 10);
        run(6);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
        manual(SWITCH, ControlAction.ON);
        assertThat(timers.findAll(1)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"manual", "rule", "refused", "outage", "unresponsive"})
    @DisplayName("이미 끝난 실행을 잠시 끄기가 되살리지 않는다")
    void pauseDoesNotReviveARunThatIsOver(String endedBy) throws Exception {
        rule(SWITCH, ControlAction.OFF, TEMPERATURE_SENSOR, Operator.GT, 40);
        schedule(SWITCH, ControlAction.ON, "12:05", 60);
        schedule(SWITCH, ControlAction.OFF, "12:20", 10);
        if (endedBy.equals("refused")) {
            weather(false, 45.0);
        }
        if (endedBy.equals("outage")) {
            pass(Duration.ofMinutes(22));
        }
        if (endedBy.equals("unresponsive")) {
            breakDevices(SWITCH);
        }
        run(8);
        if (endedBy.equals("manual")) {
            manual(SWITCH, ControlAction.OFF);
        }
        if (endedBy.equals("rule")) {
            weather(false, 45.0);
        }
        run(4);
        weather(false, 22.0);
        run(9);
        reset(control);
        run(120);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF); // 이미 꺼져 있던 장비를 켜 두고 잊어버리지 않는다
    }

    @Test
    @DisplayName("잠시 끄기가 겹치면 마지막 것이 끝난 뒤에 다시 켠다")
    void overlappingPausesResumeAfterTheLastOne() {
        manual(SWITCH, ControlAction.ON);
        schedule(SWITCH, ControlAction.OFF, "12:05", 10);
        schedule(SWITCH, ControlAction.OFF, "12:10", 10);
        run(18);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
        run(3);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
    }

    @Test
    @DisplayName("마지막 끄기 뒤의 실행만 합친다")
    void onlyRunsAfterTheLastOffAreMerged() {
        schedule(SWITCH, ControlAction.ON, "12:05", 60);
        schedule(SWITCH, ControlAction.OFF, "12:06", null);
        schedule(SWITCH, ControlAction.ON, "12:08", 5);
        pass(Duration.ofMinutes(10)); // 셋 다 놓쳤다가 한꺼번에 도래한다
        run(1);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
        run(6);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
    }

    // -- 장비 고장 ----------------------------------------------------------------
    @Test
    @DisplayName("응답 없는 장비는 다시 시도하고, 다른 장비를 막지 않는다")
    void unresponsiveDeviceIsRetriedAndDoesNotStopOthers() throws Exception {
        schedule(FAN, ControlAction.OPEN, "12:05", 10);
        schedule(SWITCH, ControlAction.ON, "12:05", 10);
        breakDevices(FAN);
        run(7);
        assertThat(state(FAN)).isEqualTo(DeviceState.CLOSED);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
        reset(control);
        run(1);
        assertThat(state(FAN)).isEqualTo(DeviceState.OPEN); // 응답하면 놓친 시작을 실행하고, 종료도 예약한다
        breakDevices(FAN);
        run(20);
        assertThat(state(FAN)).isEqualTo(DeviceState.OPEN);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
        reset(control);
        run(1);
        assertThat(state(FAN)).isEqualTo(DeviceState.CLOSED);
        assertThat(results(FAN, "failed")).isEqualTo(2); // 재시도할 때마다 이력을 남기지 않는다
    }

    @Test
    @DisplayName("실패한 일정에 밀렸던 일정도 이어서 다시 시도한다")
    void scheduleLeftOutForAFailedOneIsStillRetried() throws Exception {
        schedule(FAN, ControlAction.CLOSE, "12:05", null);
        schedule(FAN, ControlAction.CLOSE, "12:55", 30);
        manual(FAN, ControlAction.OPEN);
        breakDevices(FAN);
        run(70);
        reset(control);
        run(1);
        assertThat(state(FAN)).isEqualTo(DeviceState.CLOSED); // 12:05 일정의 재시도는 끝났지만 12:55 일정은 13:55 까지 한다
    }

    @Test
    @DisplayName("응답 없는 장비가 이력을 채우지 않는다")
    void unresponsiveDeviceDoesNotFloodTheHistory() throws Exception {
        rule(SWITCH, ControlAction.OFF, TEMPERATURE_SENSOR, Operator.GT, 40);
        rule(SWITCH, ControlAction.STOP, TEMPERATURE_SENSOR, Operator.GT, 40);
        schedule(SWITCH, ControlAction.ON, "12:05", 10);
        run(10);
        List<ControlAction> sent = new ArrayList<>();
        doAnswer(call -> {
                    sent.add(call.getArgument(1));
                    throw new SocketTimeoutException("응답 없음");
                })
                .when(control)
                .send(argThat(device -> device != null && device.id() == SWITCH), any());
        weather(false, 45.0);
        run(29); // 규칙과 일정 종료가 번갈아 실패한다
        assertThat(results(SWITCH, "failed")).isEqualTo(2);
        run(60);
        assertThat(results(SWITCH, "failed")).isEqualTo(4); // 계속 응답하지 않으면 한 시간에 한 번씩만 남긴다
        sent.clear();
        pass(Duration.ofSeconds(10));
        tick();
        assertThat(sent).containsExactly(ControlAction.OFF, ControlAction.OFF); // 한 주기에 규칙마다 다시 시도하느라 기다리지 않는다
    }

    @Test
    @DisplayName("서로 다른 실패는 각각 이력에 남긴다")
    void eachKindOfFailureIsLogged() throws Exception {
        rule(SWITCH, ControlAction.OFF, TEMPERATURE_SENSOR, Operator.GT, 40);
        schedule(SWITCH, ControlAction.ON, "12:05", null);
        schedule(SWITCH, ControlAction.ON, "12:20", null);
        schedule(SWITCH, ControlAction.ON, "12:30", null);
        weather(false, 45.0);
        run(10); // 12:05 일정은 규칙 때문에 거부된다
        weather(false, 22.0);
        breakDevices(SWITCH);
        run(12);
        assertThat(results(SWITCH, "failed")).isEqualTo(2);
        reset(control);
        run(2);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
        manual(SWITCH, ControlAction.OFF);
        breakDevices(SWITCH);
        run(8);
        assertThat(results(SWITCH, "failed")).isEqualTo(3); // 응답했다가 다시 끊기면 새로 남긴다
    }

    @Test
    @DisplayName("응답 없던 장비는 응답하는 대로 규칙이 닫는다")
    void unresponsiveDeviceIsClosedByRuleWhenItAnswers() throws Exception {
        run(1);
        breakDevices(LIGHT);
        weather(true, 22.0);
        run(5);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.OPEN); // 닫지 못했으면 닫힌 것으로 기록하지 않는다
        reset(control);
        run(1);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED);
    }

    @Test
    @DisplayName("사용하지 않는 장비의 규칙은 한 번만 알린다")
    void ruleForADisabledDeviceReportsOnce() {
        jdbc.update("UPDATE device SET is_active = 0 WHERE id = ?", FAN);
        weather(false, 33.0);
        List<String> errors = new ArrayList<>();
        for (int count = 0; count < 12; count++) {
            pass(Duration.ofSeconds(10));
            sense();
            engine.tick(now).automation().stream()
                    .map(AutomationEngine.FiredRule::error)
                    .filter(Objects::nonNull)
                    .forEach(errors::add);
        }
        assertThat(errors).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"rule", "schedule"})
    @DisplayName("한 장비의 오류가 다른 장비의 제어를 막지 않는다")
    void errorOnOneDeviceDoesNotStopTheOthers(String by) {
        run(1);
        boolean byRule = by.equals("rule");
        if (!byRule) {
            schedule(FAN, ControlAction.OPEN, "12:05", null);
            schedule(SWITCH, ControlAction.ON, "12:05", null);
        }
        doThrow(new IllegalStateException("고장"))
                .when(control)
                .execute(eq(byRule ? LIGHT : FAN), any(), any(), any(), any(), anyBoolean(), any(), any());
        if (byRule) {
            weather(true, 33.0);
        }
        run(6);
        assertThat(state(byRule ? FAN : SWITCH)).isIn(DeviceState.OPEN, DeviceState.ON);
    }

    // -- 응답이 느린 장비 ---------------------------------------------------------
    @Test
    @DisplayName("시작하는 사이에 일정을 지워도 종료 동작은 실행한다")
    void deletingAScheduleWhileItStartsStillEndsIt() throws Exception {
        run(1);
        long scheduleId = schedule(SWITCH, ControlAction.ON, "12:05", 10);
        doAnswer(call -> {
                    schedules.delete(scheduleId);
                    return null;
                })
                .when(control)
                .send(any(), any());
        run(5);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
        run(10);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
    }

    @Test
    @DisplayName("명령을 보내는 사이에 충족된 조건은 새 상황으로 본다")
    void conditionMetWhileACommandIsSentStillCounts() throws Exception {
        weather(true, 22.0);
        run(1);
        weather(false, 22.0);
        run(0.5);
        manual(LIGHT, ControlAction.CLOSE);
        doAnswer(call -> {
                    weather(true, 22.0);
                    sense();
                    automation.observe(TimeUtil.toIso(now));
                    return null;
                })
                .when(control)
                .send(any(), any());
        manual(LIGHT, ControlAction.OPEN);
        reset(control);
        run(1);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED); // 명령을 내릴 때는 오지 않던 비다
    }

    @ParameterizedTest
    @ValueSource(strings = {"manual", "disable", "schedule", "timer"})
    @DisplayName("다른 장비가 느린 동안 바뀐 내용을 보고 제어한다")
    void tickSeesChangesMadeWhileAnotherDeviceWasSlow(String change) throws Exception {
        run(1);
        long id;
        if (change.equals("manual") || change.equals("disable")) {
            id = rule(SWITCH, ControlAction.ON, TEMPERATURE_SENSOR, Operator.GT, 40);
            jdbc.update("UPDATE automation_rule SET sort_order = 99 WHERE id = ?", id);
            weather(false, 45.0);
        } else {
            schedule(FAN, ControlAction.OPEN, "12:05", 10);
            id = schedule(SWITCH, ControlAction.ON, "12:05", 10);
        }
        if (change.equals("timer")) {
            run(5);
        }
        doAnswer(call -> { // 창문이 움직이는 동안 사람이 스위치 쪽을 바꾼다
                    switch (change) {
                        case "manual" -> manual(SWITCH, ControlAction.OFF);
                        case "disable" -> rules.setEnabled(id, false);
                        case "schedule" -> schedules.delete(id);
                        default -> {
                            manual(SWITCH, ControlAction.OFF);
                            manual(SWITCH, ControlAction.ON);
                        }
                    }
                    return null;
                })
                .when(control)
                .send(argThat(device -> device != null && device.id() == FAN), any());

        DeviceState before = state(FAN);
        run(change.equals("timer") ? 12 : 5);
        assertThat(state(FAN)).isNotEqualTo(before);
        assertThat(state(SWITCH)).isEqualTo(change.equals("timer") ? DeviceState.ON : DeviceState.OFF);
    }

    @ParameterizedTest
    @ValueSource(strings = {"register", "enable"})
    @DisplayName("느린 장비를 기다리는 동안 등록하거나 켠 일정은 다음 실행 시각부터 동작한다")
    void scheduleAddedDuringASlowTickWaitsForItsNextTime(String change) throws Exception {
        long[] passed = new long[1];
        if (change.equals("enable")) {
            passed[0] = schedule(SWITCH, ControlAction.ON, "12:02", null);
            schedules.setEnabled(passed[0], false, TimeUtil.toIso(now));
        }
        schedule(FAN, ControlAction.OPEN, "12:05", null);
        schedule(SWITCH, ControlAction.ON, "12:05", 10);
        doAnswer(call -> { // 창문이 움직이는 3초 동안, 이미 지난 12:02 일정을 넣거나 켠다
                    String at = TimeUtil.toIso(now.plusSeconds(3));
                    if (change.equals("enable")) {
                        schedules.setEnabled(passed[0], true, at);
                    } else {
                        long id = schedule(SWITCH, ControlAction.ON, "12:02", null);
                        jdbc.update("UPDATE schedule_rule SET created_at = ? WHERE id = ?", at, id);
                    }
                    return null;
                })
                .when(control)
                .send(argThat(device -> device != null && device.id() == FAN), any());

        run(6);
        assertThat(state(FAN)).isEqualTo(DeviceState.OPEN);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
        run(10);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF); // 12:05 일정의 지속 시간대로 끝난다
    }

    @Test
    @DisplayName("느린 장비를 기다리는 동안 지운 닫힘 규칙 때문에 일정을 거절하지 않는다")
    void closingRuleDeletedDuringASlowTickDoesNotRefuseTheSchedule() throws Exception {
        long id = rule(SWITCH, ControlAction.OFF, TEMPERATURE_SENSOR, Operator.LT, 30);
        schedule(FAN, ControlAction.OPEN, "12:05", null);
        schedule(SWITCH, ControlAction.ON, "12:05", null);
        doAnswer(call -> {
                    rules.delete(id);
                    return null;
                })
                .when(control)
                .send(argThat(device -> device != null && device.id() == FAN), any());

        run(6);
        assertThat(state(FAN)).isEqualTo(DeviceState.OPEN);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
    }

    // -- 시계 고장 ----------------------------------------------------------------
    @Test
    @DisplayName("시계가 틀렸을 때 등록한 일정도 실행한다")
    void scheduleRegisteredUnderAWrongClockStillRuns() {
        pass(Duration.ofDays(30));
        schedule(SWITCH, ControlAction.ON, "12:05", null);
        pass(Duration.ofDays(-30));
        run(6);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
    }

    @Test
    @DisplayName("틀린 시계로 잡힌 종료 시각을 바로잡는다")
    void endTimeSetByAWrongClockIsCorrected() {
        pass(Duration.ofHours(9)); // 시계가 9시간 앞서 있었다
        schedule(SWITCH, ControlAction.ON, "21:05", 30);
        run(6);
        pass(Duration.ofHours(-9));
        run(29);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
        run(2);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
    }

    @Test
    @DisplayName("시계를 뒤로 맞춘 뒤에도 새 계측값을 쓴다")
    void newReadingCountsAfterTheClockIsSetBack() {
        run(25);
        pass(Duration.ofMinutes(-20));
        weather(true, 22.0);
        run(1);
        assertThat(state(LIGHT)).isEqualTo(DeviceState.CLOSED);
    }

    @Test
    @DisplayName("시계를 뒤로 맞춘 뒤에도 알람을 낸다")
    void alarmWorksAfterTheClockIsSetBack() {
        pass(Duration.ofDays(400));
        weather(false, 40.0);
        run(1);
        pass(Duration.ofDays(-399));
        run(5);
        assertThat(jdbc.queryForList("SELECT COUNT(*) FROM alarm GROUP BY threshold_id", Integer.class))
                .isNotEmpty()
                .allSatisfy(count -> assertThat(count - 1).isBetween(5, 6));
    }

    @Test
    @DisplayName("서머타임이 바뀌어도 지속 시간은 실제로 흐른 시간이다")
    void durationIsRealTimeWhenDaylightSavingChanges() {
        jdbc.update("UPDATE site SET timezone = 'America/New_York'");
        now = Instant.parse("2026-11-01T05:50:00Z"); // 01:50 EDT. 10분 뒤 01:00 EST 로 돌아간다
        schedule(SWITCH, ControlAction.ON, "01:55", 30);
        run(29);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.ON);
        run(8);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
        run(100);
        assertThat(switches(SWITCH)).isEqualTo(2); // 되풀이된 01:55 에 다시 실행하지 않는다
    }

    @Test
    @DisplayName("실행 중인 일정을 지워도 종료 동작은 실행한다")
    void deletingARunningScheduleStillEndsIt() {
        long scheduleId = schedule(SWITCH, ControlAction.ON, "12:05", 10);
        run(6);
        schedules.delete(scheduleId);
        run(10);
        assertThat(state(SWITCH)).isEqualTo(DeviceState.OFF);
        assertThat(timers.findAll(1)).isEmpty();
    }
}
