package kr.smartfarm.service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import kr.smartfarm.config.SmartFarmProperties;
import kr.smartfarm.domain.ControlSource;
import kr.smartfarm.domain.Records.ScheduleRule;
import kr.smartfarm.domain.ScheduleType;
import kr.smartfarm.domain.Weekdays;
import kr.smartfarm.repository.ScheduleRepository;
import kr.smartfarm.util.TimeUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** 일정 제어 엔진 (시간 기반). */
@Service
public class ScheduleEngine {

    /** 서버 재기동 등으로 놓친 일정을 따라잡는 허용 범위(초). */
    public static final long CATCHUP_WINDOW_SEC = 3600;

    private static final Logger log = LoggerFactory.getLogger(ScheduleEngine.class);

    private final ScheduleRepository schedules;
    private final ControlService control;
    private final SmartFarmProperties properties;
    private final Clock clock;

    public ScheduleEngine(
            ScheduleRepository schedules,
            ControlService control,
            SmartFarmProperties properties,
            Clock clock) {
        this.schedules = schedules;
        this.control = control;
        this.properties = properties;
        this.clock = clock;
    }

    /** now 기준으로 가장 최근에 도래한 실행 시각(사업장 표준시). 없으면 null. */
    public static ZonedDateTime lastDueTime(ScheduleRule schedule, ZonedDateTime now) {
        LocalTime runTime = TimeUtil.parseHhMm(schedule.runTime());

        if (schedule.scheduleType() == ScheduleType.ONCE) {
            if (schedule.runDate() == null) {
                return null;
            }
            ZonedDateTime due = TimeUtil.parseDate(schedule.runDate()).atTime(runTime).atZone(now.getZone());
            return due.isAfter(now) ? null : due;
        }

        if (schedule.scheduleType() == ScheduleType.WEEKLY) {
            Set<DayOfWeek> allowed = Weekdays.parse(schedule.daysOfWeek());
            if (allowed.isEmpty()) {
                return null;
            }
            for (int offset = 0; offset <= 7; offset++) {
                LocalDate date = now.minusDays(offset).toLocalDate();
                ZonedDateTime due = date.atTime(runTime).atZone(now.getZone());
                if (!due.isAfter(now) && allowed.contains(due.getDayOfWeek())) {
                    return due;
                }
            }
            return null;
        }

        ZonedDateTime due = now.toLocalDate().atTime(runTime).atZone(now.getZone());
        return due.isAfter(now) ? due.minusDays(1) : due;
    }

    /** 다음 실행 예정 시각(사업장 표준시). */
    public static ZonedDateTime nextDueTime(ScheduleRule schedule, ZonedDateTime now) {
        LocalTime runTime = TimeUtil.parseHhMm(schedule.runTime());

        if (schedule.scheduleType() == ScheduleType.ONCE) {
            if (schedule.runDate() == null) {
                return null;
            }
            ZonedDateTime due = TimeUtil.parseDate(schedule.runDate()).atTime(runTime).atZone(now.getZone());
            return due.isAfter(now) ? due : null;
        }

        if (schedule.scheduleType() == ScheduleType.WEEKLY) {
            Set<DayOfWeek> allowed = Weekdays.parse(schedule.daysOfWeek());
            if (allowed.isEmpty()) {
                return null;
            }
            for (int offset = 0; offset <= 7; offset++) {
                LocalDate date = now.plusDays(offset).toLocalDate();
                ZonedDateTime due = date.atTime(runTime).atZone(now.getZone());
                if (due.isAfter(now) && allowed.contains(due.getDayOfWeek())) {
                    return due;
                }
            }
            return null;
        }

        ZonedDateTime due = now.toLocalDate().atTime(runTime).atZone(now.getZone());
        return due.isAfter(now) ? due : due.plusDays(1);
    }

    /** 화면 표시용 일정 문자열. 예) 매일 10:55 / 월,수,금 14:00 */
    public static String scheduleLabel(ScheduleRule schedule) {
        return switch (schedule.scheduleType()) {
            case WEEKLY -> "%s %s".formatted(Weekdays.label(schedule.daysOfWeek()), schedule.runTime()).strip();
            case ONCE -> "%s %s".formatted(schedule.runDate() == null ? "" : schedule.runDate(), schedule.runTime())
                    .strip();
            case DAILY -> "%s %s".formatted(schedule.scheduleType().label(), schedule.runTime());
        };
    }

    public ZonedDateTime localNow() {
        return TimeUtil.localNow(clock, properties.zone());
    }

    /** 실행해야 할 일정과 도래 시각 목록. */
    public List<DueSchedule> dueSchedules(ZonedDateTime now) {
        List<DueSchedule> due = new ArrayList<>();
        for (ScheduleRule schedule : schedules.findAll(properties.getSiteId(), true)) {
            ZonedDateTime dueAt = lastDueTime(schedule, now);
            if (dueAt == null) {
                continue;
            }
            if (Duration.between(dueAt, now).getSeconds() > CATCHUP_WINDOW_SEC) {
                continue;
            }
            Instant lastRun = TimeUtil.parseIso(schedule.lastRunAt());
            if (lastRun != null && !lastRun.isBefore(dueAt.toInstant())) {
                continue;
            }
            due.add(new DueSchedule(schedule, dueAt));
        }
        return due;
    }

    public List<ExecutedSchedule> runOnce(ZonedDateTime now) {
        ZonedDateTime moment = now != null ? now : localNow();
        String nowIso = TimeUtil.toIso(moment);
        List<ExecutedSchedule> executed = new ArrayList<>();

        for (DueSchedule due : dueSchedules(moment)) {
            ScheduleRule schedule = due.schedule();
            try {
                ControlResult result = control.execute(
                        schedule.deviceId(),
                        schedule.action(),
                        ControlSource.SCHEDULE,
                        null,
                        schedule.id(),
                        false,
                        nowIso);
                schedules.markRun(schedule.id(), nowIso);
                executed.add(new ExecutedSchedule(
                        schedule.id(),
                        schedule.name(),
                        schedule.deviceId(),
                        schedule.deviceName(),
                        schedule.action().code(),
                        schedule.action().label(),
                        due.dueAt().toString(),
                        result.changed(),
                        null));
            } catch (ControlException e) {
                log.warn("일정 제어 {} 실행 실패: {}", schedule.id(), e.getMessage());
                executed.add(new ExecutedSchedule(
                        schedule.id(),
                        schedule.name(),
                        schedule.deviceId(),
                        schedule.deviceName(),
                        null,
                        null,
                        due.dueAt().toString(),
                        false,
                        e.getMessage()));
            }
        }
        return executed;
    }

    public record DueSchedule(ScheduleRule schedule, ZonedDateTime dueAt) {
    }

    /** 일정 제어 실행 결과 1건. */
    public record ExecutedSchedule(
            long scheduleId,
            String scheduleName,
            long deviceId,
            String deviceName,
            String action,
            String actionLabel,
            String dueAt,
            boolean changed,
            String error) {
    }
}
