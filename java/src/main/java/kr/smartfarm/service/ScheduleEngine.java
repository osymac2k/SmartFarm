package kr.smartfarm.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import kr.smartfarm.config.SmartFarmProperties;
import kr.smartfarm.domain.ControlAction;
import kr.smartfarm.domain.ControlSource;
import kr.smartfarm.domain.Records.AutomationRule;
import kr.smartfarm.domain.Records.DeviceTimer;
import kr.smartfarm.domain.Records.ScheduleRule;
import kr.smartfarm.domain.ScheduleType;
import kr.smartfarm.domain.Weekdays;
import kr.smartfarm.repository.ControlLogRepository;
import kr.smartfarm.repository.ScheduleRepository;
import kr.smartfarm.repository.TimerRepository;
import kr.smartfarm.util.TimeUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 일정 제어 엔진 (시간 기반). */
@Service
public class ScheduleEngine {

    /** 서버 재기동 등으로 놓친 일정을 따라잡는 허용 범위(초). */
    public static final long CATCHUP_WINDOW_SEC = 3600;

    private static final Logger log = LoggerFactory.getLogger(ScheduleEngine.class);

    private final ScheduleRepository schedules;
    private final TimerRepository timers;
    private final ControlLogRepository logs;
    private final ControlService control;
    private final AutomationEngine automation;
    private final TransactionTemplate transaction;
    private final SmartFarmProperties properties;

    /** 이미 기록한 잘못된 일정. 주기마다 같은 경고를 남기지 않는다. */
    private final Set<Long> reported = ConcurrentHashMap.newKeySet();

    public ScheduleEngine(
            ScheduleRepository schedules,
            TimerRepository timers,
            ControlLogRepository logs,
            ControlService control,
            AutomationEngine automation,
            TransactionTemplate transaction,
            SmartFarmProperties properties) {
        this.schedules = schedules;
        this.timers = timers;
        this.logs = logs;
        this.control = control;
        this.automation = automation;
        this.transaction = transaction;
        this.properties = properties;
    }

    /** now 기준으로 가장 최근에 도래한 실행 시각(사업장 표준시). 없으면 null. */
    public static ZonedDateTime lastDueTime(ScheduleRule schedule, ZonedDateTime now) {
        LocalDateTime local = now.toLocalDateTime();
        return runTimes(schedule, local.toLocalDate(), -1)
                .filter(at -> !at.isAfter(local))
                .findFirst()
                .map(at -> at.atZone(now.getZone()))
                .orElse(null);
    }

    /** 다음 실행 예정 시각(사업장 표준시). */
    public static ZonedDateTime nextDueTime(ScheduleRule schedule, ZonedDateTime now) {
        LocalDateTime local = now.toLocalDateTime();
        return runTimes(schedule, local.toLocalDate(), 1)
                .filter(at -> at.isAfter(local))
                .findFirst()
                .map(at -> at.atZone(now.getZone()))
                .orElse(null);
    }

    /**
     * today 부터 하루씩 미래(1) 또는 과거(-1)로 가며 찾은 실행 시각. 1회 일정은 정해진 시각 하나.
     *
     * <p>표준시를 붙이지 않은 시각으로 센다. 서머타임으로 건너뛴 시각이 다른 날의 실행 시각까지 바꾸지 않는다.
     */
    private static Stream<LocalDateTime> runTimes(ScheduleRule schedule, LocalDate today, int direction) {
        LocalTime runTime = TimeUtil.parseHhMm(schedule.runTime());
        if (schedule.scheduleType() == ScheduleType.ONCE) {
            return schedule.runDate() == null || schedule.runDate().isEmpty()
                    ? Stream.empty()
                    : Stream.of(TimeUtil.parseDate(schedule.runDate()).atTime(runTime));
        }
        Set<DayOfWeek> days = schedule.scheduleType() == ScheduleType.WEEKLY
                ? Weekdays.parse(schedule.daysOfWeek())
                : EnumSet.allOf(DayOfWeek.class);
        return IntStream.rangeClosed(0, 7)
                .mapToObj(offset -> today.plusDays(direction * offset))
                .filter(date -> days.contains(date.getDayOfWeek()))
                .map(date -> date.atTime(runTime));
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

    /** 실행할 일정과 그 실행 시각. */
    public List<DueSchedule> dueSchedules(ZonedDateTime nowLocal) {
        Instant now = nowLocal.toInstant();
        List<DueSchedule> dueList = new ArrayList<>();
        for (ScheduleRule schedule : schedules.findAll(properties.getSiteId(), true)) {
            ZonedDateTime dueLocal;
            try {
                dueLocal = lastDueTime(schedule, nowLocal);
            } catch (RuntimeException e) { // 잘못 저장된 일정 하나가 다른 일정을 막지 않게 한다
                if (reported.add(schedule.id())) {
                    log.warn("일정 {} 의 시각을 해석할 수 없어 건너뜁니다: {}", schedule.id(), e.getMessage());
                }
                continue;
            }
            if (dueLocal == null) {
                continue;
            }
            Instant due = dueLocal.toInstant();
            if (due.isAfter(now) || isTooLate(due, now)) {
                continue;
            }
            Instant lastRun = TimeUtil.parseIso(schedule.lastRunAt());
            // 시계가 틀렸던 동안 기록된 먼 미래 시각은 실행한 것으로 치지 않는다
            if (lastRun != null
                    && !lastRun.isBefore(due)
                    && !lastRun.isAfter(now.plusSeconds(CATCHUP_WINDOW_SEC))) {
                continue;
            }
            if (isBeforeActivation(schedule, due, now)) { // 등록하거나 다시 켜기 전에 지난 시각이다
                continue;
            }
            dueList.add(new DueSchedule(schedule, due));
        }
        return dueList;
    }

    /** 도래한 시작 동작을 먼저, 그다음 지속 시간이 끝난 종료 동작을 장비별로 처리한다. */
    public List<ExecutedSchedule> runOnce(ZonedDateTime nowLocal) {
        Instant now = nowLocal.toInstant();
        List<ExecutedSchedule> executed = new ArrayList<>();

        // 앞선 장비의 응답을 기다리는 동안 사람이 장비나 일정을 바꿨을 수 있으므로, 장비 차례가 되면 다시 읽는다
        fixFarTimers(now);
        dueStarts(nowLocal).forEach((deviceId, jobs) -> isolated(
                jobs.get(jobs.size() - 1),
                executed,
                () -> start(
                        dueStarts(nowLocal).getOrDefault(deviceId, List.of()),
                        automation.closingRules().get(deviceId),
                        now,
                        executed)));
        dueTimers(now).forEach((deviceId, job) -> isolated(
                job,
                executed,
                () -> finish(
                        dueTimers(now).get(deviceId), automation.closingRules().get(deviceId), now, executed)));
        return executed;
    }

    private Map<Long, List<Job>> dueStarts(ZonedDateTime nowLocal) {
        Map<Long, List<Job>> starts = new LinkedHashMap<>();
        for (DueSchedule due : dueSchedules(nowLocal)) {
            starts.computeIfAbsent(due.schedule().deviceId(), id -> new ArrayList<>())
                    .add(Job.start(due.schedule(), due.dueAt()));
        }
        return starts;
    }

    /** 한 장비에 도래한 시작 동작을 처리한다. 여러 일정이 밀려 있어도 장비는 한 번만 움직인다. */
    private void start(List<Job> jobs, AutomationRule rule, Instant now, List<ExecutedSchedule> executed) {
        String nowIso = TimeUtil.toIso(now);
        List<Job> allowed = new ArrayList<>();
        for (Job job : jobs.stream().sorted(Comparator.comparing(Job::at).thenComparing(Job::scheduleId)).toList()) {
            if (rule != null && job.activates()) {
                schedules.markRun(job.scheduleId(), nowIso);
                executed.add(reject(job, closedBy(rule), now));
            } else {
                allowed.add(job);
            }
        }
        if (allowed.isEmpty()) {
            return;
        }

        Job chosen = longestOfLast(allowed);
        try {
            executed.add(chosen.describe(execute(chosen, now).changed(), null));
        } catch (DeviceException e) { // 실행한 것으로 치지 않고 다음 주기에 다시 시도한다
            executed.add(chosen.describe(false, e.getMessage()));
            return;
        } catch (ControlException e) {
            executed.add(reject(chosen, e.getMessage(), now));
        }
        transaction.executeWithoutResult(status -> {
            for (Job job : allowed) {
                schedules.markRun(job.scheduleId(), nowIso);
                if (job != chosen) {
                    insertLog(job, "skipped", "같은 때 실행된 '%s' 일정을 따릅니다.".formatted(chosen.scheduleName()), now);
                }
            }
        });
    }

    /** 마지막 동작과 같은 방향으로 이어진 일정 중 가장 오래 유지하는 것. */
    private static Job longestOfLast(List<Job> jobs) {
        Job chosen = jobs.get(jobs.size() - 1);
        for (int i = jobs.size() - 2; i >= 0 && jobs.get(i).activates() == chosen.activates(); i--) {
            if (jobs.get(i).lastsLongerThan(chosen)) {
                chosen = jobs.get(i);
            }
        }
        return chosen;
    }

    /** 지속 시간이 끝난 장비를 되돌린다. 끄고 닫는 종료는 아무리 늦어도 실행한다. */
    private void finish(Job job, AutomationRule rule, Instant now, List<ExecutedSchedule> executed) {
        if (job == null) {
            return;
        }
        String reason;
        if (job.activates() && rule != null) {
            reason = closedBy(rule);
        } else if (job.activates() && isTooLate(job.at(), now)) {
            reason = "정해진 시각이 1시간 넘게 지나 실행하지 않았습니다.";
        } else {
            try {
                executed.add(job.describe(execute(job, now).changed(), null));
                return;
            } catch (DeviceException e) { // 예약이 남아 있으므로 다음 주기에 다시 시도한다
                executed.add(job.describe(false, e.getMessage()));
                return;
            } catch (ControlException e) {
                reason = e.getMessage();
            }
        }
        timers.clearAll(job.deviceId());
        executed.add(reject(job, reason, now));
    }

    /** 시각이 된 종료 예약. 끄기와 다시 켜기가 함께 밀려 있으면 끄기만 한다. */
    private Map<Long, Job> dueTimers(Instant now) {
        Map<Long, Job> due = new LinkedHashMap<>();
        for (DeviceTimer timer : timers.findAll(properties.getSiteId())) { // 장비별로 끄기가 먼저 나온다
            Job job = Job.end(timer);
            if (!job.at().isAfter(now)) {
                due.putIfAbsent(job.deviceId(), job);
            }
        }
        return due;
    }

    /** 시계가 틀렸던 동안 잡힌 예약이 정한 지속 시간보다 오래 남아 있지 않게 한다. */
    private void fixFarTimers(Instant now) {
        for (DeviceTimer timer : timers.findAll(properties.getSiteId())) {
            String latest = TimeUtil.toIso(now.plus(Duration.ofMinutes(timer.durationMin())));
            if (TimeUtil.parseIso(timer.dueAt()) == null || timer.dueAt().compareTo(latest) > 0) {
                timers.move(timer.deviceId(), timer.activates(), latest);
            }
        }
    }

    private ControlResult execute(Job job, Instant now) {
        return control.execute(
                job.deviceId(),
                job.action(),
                ControlSource.SCHEDULE,
                null,
                job.scheduleId(),
                false,
                TimeUtil.toIso(now),
                job.schedule());
    }

    /** 장비 하나를 처리한다. 오류가 나도 다른 장비의 제어를 막지 않는다. */
    private static void isolated(Job job, List<ExecutedSchedule> executed, Runnable run) {
        try (ControlService.Held held = ControlService.exclusive(job.deviceId())) {
            run.run();
        } catch (Throwable e) {
            log.error("장비 {} 의 일정 처리 실패", job.deviceId(), e);
            executed.add(job.describe(false, "처리 중 오류가 발생했습니다."));
        }
    }

    private ExecutedSchedule reject(Job job, String reason, Instant now) {
        insertLog(job, "failed", reason, now);
        return job.describe(false, reason);
    }

    private void insertLog(Job job, String result, String message, Instant now) {
        logs.insertLog(
                job.deviceId(),
                job.action(),
                ControlSource.SCHEDULE,
                TimeUtil.toIso(now),
                job.scheduleId(),
                null,
                null,
                null,
                result,
                message);
    }

    private static String closedBy(AutomationRule rule) {
        return "자동 제어 조건(%s)이 충족되어 실행하지 않았습니다.".formatted(AutomationEngine.conditionText(rule));
    }

    private static boolean isTooLate(Instant due, Instant now) {
        return Duration.between(due, now).compareTo(Duration.ofSeconds(CATCHUP_WINDOW_SEC)) > 0;
    }

    /**
     * 마지막으로 등록하거나 다시 켜기 전의 시각인지. 시계가 틀렸던 동안 기록된 먼 미래 시각은 무시한다.
     *
     * <p>now 는 주기가 시작된 시각이라, 느린 장비를 기다리는 동안 다시 켠 일정의 시각은 now 보다 조금 늦다.
     */
    private static boolean isBeforeActivation(ScheduleRule schedule, Instant due, Instant now) {
        Instant latest = now.plusSeconds(CATCHUP_WINDOW_SEC);
        return Stream.of(schedule.createdAt(), schedule.armedAt())
                .map(TimeUtil::parseIso)
                .anyMatch(moment -> moment != null && !moment.isAfter(latest) && due.isBefore(moment));
    }

    public record DueSchedule(ScheduleRule schedule, Instant dueAt) {
    }

    /** 도래한 일정의 시작 동작 또는 지속 시간이 끝난 뒤의 종료 동작. schedule 은 시작 동작일 때만 있다. */
    private record Job(
            long deviceId,
            String deviceName,
            Long scheduleId,
            String scheduleName,
            ControlAction action,
            boolean activates,
            Instant at,
            ScheduleRule schedule) {

        static Job start(ScheduleRule schedule, Instant due) {
            return new Job(
                    schedule.deviceId(),
                    schedule.deviceName(),
                    schedule.id(),
                    schedule.name(),
                    schedule.action(),
                    schedule.action().activates(schedule.controlKind()),
                    due,
                    schedule);
        }

        static Job end(DeviceTimer timer) {
            return new Job(
                    timer.deviceId(),
                    timer.deviceName(),
                    timer.scheduleId(),
                    timer.scheduleName() == null ? "삭제된 일정" : timer.scheduleName(),
                    timer.action(),
                    timer.activates(),
                    TimeUtil.parseIso(timer.dueAt()),
                    null);
        }

        /** 지속 시간이 없는 일정이 가장 오래 유지된다. */
        boolean lastsLongerThan(Job other) {
            Integer minutes = schedule.runMinutes();
            Integer otherMinutes = other.schedule.runMinutes();
            return otherMinutes != null && (minutes == null || minutes > otherMinutes);
        }

        ExecutedSchedule describe(boolean changed, String error) {
            return new ExecutedSchedule(
                    scheduleId,
                    scheduleName,
                    deviceId,
                    deviceName,
                    action.code(),
                    action.label(),
                    TimeUtil.toIso(at),
                    schedule == null,
                    changed,
                    error);
        }
    }

    /** 일정 제어 실행 결과 1건. 삭제된 일정이면 scheduleId 가 null, error 는 실행하지 못했을 때만 있다. */
    public record ExecutedSchedule(
            Long scheduleId,
            String scheduleName,
            long deviceId,
            String deviceName,
            String action,
            String actionLabel,
            String dueAt,
            boolean isEnd,
            boolean changed,
            @JsonInclude(JsonInclude.Include.NON_NULL) String error) {
    }
}
