package kr.smartfarm;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import kr.smartfarm.domain.DeviceState;
import kr.smartfarm.repository.DeviceRepository;
import kr.smartfarm.repository.ScheduleRepository;
import kr.smartfarm.service.ScheduleEngine;
import kr.smartfarm.util.TimeUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@DisplayName("일정 제어 엔진")
class ScheduleEngineTest extends AbstractIntegrationTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    ScheduleEngine engine;

    @Autowired
    ScheduleRepository schedules;

    @Autowired
    DeviceRepository devices;

    private static ZonedDateTime local(int year, int month, int day, int hour, int minute) {
        return ZonedDateTime.of(year, month, day, hour, minute, 0, 0, SEOUL);
    }

    @Test
    @DisplayName("매일 일정은 실행 시각 전이면 전날이 마지막 도래 시각")
    void dailyLastDueUsesYesterdayBeforeRunTime() {
        var schedule = schedules.findById(1).orElseThrow(); // 매일 10:55

        assertThat(ScheduleEngine.lastDueTime(schedule, local(2026, 9, 6, 11, 0)))
                .isEqualTo(local(2026, 9, 6, 10, 55));
        assertThat(ScheduleEngine.lastDueTime(schedule, local(2026, 9, 6, 9, 0)))
                .isEqualTo(local(2026, 9, 5, 10, 55));
    }

    @Test
    @DisplayName("요일 일정은 지정 요일에만 도래한다")
    void weeklyOnlyMatchesConfiguredDays() {
        var schedule = schedules.findById(15).orElseThrow(); // 월,수,금 14:00

        ZonedDateTime monday = local(2026, 9, 7, 15, 0);
        assertThat(monday.getDayOfWeek().getValue()).isEqualTo(1);
        assertThat(ScheduleEngine.lastDueTime(schedule, monday)).isEqualTo(local(2026, 9, 7, 14, 0));

        ZonedDateTime tuesday = local(2026, 9, 8, 15, 0);
        assertThat(ScheduleEngine.lastDueTime(schedule, tuesday)).isEqualTo(local(2026, 9, 7, 14, 0));
    }

    @Test
    @DisplayName("다음 실행 시각은 항상 미래")
    void nextDueTimeIsInTheFuture() {
        var schedule = schedules.findById(1).orElseThrow();
        assertThat(ScheduleEngine.nextDueTime(schedule, local(2026, 9, 6, 11, 0)))
                .isEqualTo(local(2026, 9, 7, 10, 55));
    }

    @Test
    @DisplayName("서머타임이 시작돼 건너뛴 시각의 일정도 다음 날 제 시각에 실행한다")
    void nextDueTimeAfterASkippedHour() {
        jdbc.update("UPDATE schedule_rule SET run_time = '02:02' WHERE id = 1");
        var schedule = schedules.findById(1).orElseThrow();
        ZonedDateTime now = Instant.parse("2026-03-08T07:14:00Z").atZone(ZoneId.of("America/New_York")); // 03:14 EDT

        assertThat(ScheduleEngine.nextDueTime(schedule, now).toLocalDateTime())
                .isEqualTo(LocalDateTime.of(2026, 3, 9, 2, 2));
    }

    @Test
    @DisplayName("일정 표기 문자열")
    void scheduleLabel() {
        assertThat(ScheduleEngine.scheduleLabel(schedules.findById(1).orElseThrow()))
                .isEqualTo("매일 10:55");
        assertThat(ScheduleEngine.scheduleLabel(schedules.findById(15).orElseThrow()))
                .isEqualTo("월,수,금 14:00");
    }

    @Test
    @DisplayName("도래한 일정을 한 번만 실행한다")
    void runsDueScheduleOnce() {
        ZonedDateTime now = local(2026, 9, 6, 10, 56); // 조명 닫힘(10:55) 직후
        devices.updateState(1, DeviceState.OPEN, TimeUtil.toIso(now.minusHours(2)));

        var executed = engine.runOnce(now);
        assertThat(executed).anyMatch(item -> item.scheduleId() == 1L);
        assertThat(devices.findById(1).orElseThrow().state()).isEqualTo(DeviceState.CLOSED);

        assertThat(engine.runOnce(now)).noneMatch(item -> item.scheduleId() == 1L);
    }

    @Test
    @DisplayName("따라잡기 허용 범위를 넘긴 일정은 실행하지 않는다")
    void staleScheduleIsNotCaughtUp() {
        ZonedDateTime now = local(2026, 9, 6, 13, 55); // 10:55 로부터 3시간 경과

        assertThat(engine.dueSchedules(now))
                .noneMatch(due -> due.schedule().id() == 1L);
    }

    @Test
    @DisplayName("사용하지 않는 일정은 건너뛴다")
    void disabledScheduleIsSkipped() {
        schedules.setEnabled(1, false, "2026-09-06T00:00:00Z");

        assertThat(engine.runOnce(local(2026, 9, 6, 10, 56)))
                .noneMatch(item -> item.scheduleId() == 1L);
    }
}
