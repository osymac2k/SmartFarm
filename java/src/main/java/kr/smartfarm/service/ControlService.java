package kr.smartfarm.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import kr.smartfarm.config.SmartFarmProperties;
import kr.smartfarm.domain.ControlAction;
import kr.smartfarm.domain.ControlKind;
import kr.smartfarm.domain.ControlSource;
import kr.smartfarm.domain.DeviceState;
import kr.smartfarm.domain.Records.Device;
import kr.smartfarm.domain.Records.DeviceTimer;
import kr.smartfarm.domain.Records.ScheduleRule;
import kr.smartfarm.repository.AutomationRepository;
import kr.smartfarm.repository.ControlLogRepository;
import kr.smartfarm.repository.DeviceRepository;
import kr.smartfarm.repository.TimerRepository;
import kr.smartfarm.util.TimeUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 장비 제어 서비스.
 *
 * <p>모든 제어(수동/자동/일정)는 이 서비스를 통해 실행되고 control_log 에 기록된다.
 */
@Service
public class ControlService {

    private static final Logger log = LoggerFactory.getLogger(ControlService.class);

    /** 장비별 자물쇠. */
    private static final Map<Long, ReentrantLock> DEVICE_LOCKS = new ConcurrentHashMap<>();

    private final DeviceRepository devices;
    private final ControlLogRepository logs;
    private final AutomationRepository rules;
    private final TimerRepository timers;
    private final TransactionTemplate transaction;
    private final SmartFarmProperties properties;
    private final Clock clock;

    public ControlService(
            DeviceRepository devices,
            ControlLogRepository logs,
            AutomationRepository rules,
            TimerRepository timers,
            TransactionTemplate transaction,
            SmartFarmProperties properties,
            Clock clock) {
        this.devices = devices;
        this.logs = logs;
        this.rules = rules;
        this.timers = timers;
        this.transaction = transaction;
        this.properties = properties;
        this.clock = clock;
    }

    public static void ensureSupported(Device device, ControlAction action) {
        if (!action.supportedBy(device.controlKind())) {
            throw new ControlException(device.controlKind() == ControlKind.ONOFF
                    ? device.name() + " 은(는) 켜짐/꺼짐 제어만 지원합니다."
                    : device.name() + " 은(는) 열림/닫힘 제어만 지원합니다.");
        }
    }

    /**
     * 한 장비의 명령을 들어온 차례대로 하나씩 처리하기 위한 자물쇠. try 문에서 잡고, 벗어나면 풀린다.
     *
     * <p>응답이 느린 장비에 명령이 겹치면, 먼저 보낸 명령이 끝나기 전의 상태를 보고 잘못 판단하게 된다.
     * {@code synchronized} 는 나중에 기다린 쪽을 먼저 들여보내, 마지막에 누른 '닫기'보다 앞선 '열기'가 늦게
     * 실행될 수 있어 쓰지 않는다.
     */
    public static Held exclusive(long deviceId) {
        ReentrantLock lock = DEVICE_LOCKS.computeIfAbsent(deviceId, id -> new ReentrantLock(true));
        Held held = lock::unlock;
        lock.lock();
        return held;
    }

    /** 잡고 있는 장비 자물쇠. */
    public interface Held extends AutoCloseable {

        @Override
        void close();
    }

    /**
     * 실제 장비에 명령을 보낸다. 설비를 연동할 때 드라이버 호출을 넣는 곳이다.
     *
     * <p>전달하지 못하면 예외를 던진다. 그러면 상태를 바꾸지 않고 실패로 기록한다.
     */
    public void send(Device device, ControlAction action) throws Exception {
    }

    public ControlResult execute(long deviceId, ControlAction action, ControlSource source, String actor) {
        return execute(deviceId, action, source, actor, null, false, null, null);
    }

    /** 장비를 제어한다. schedule 은 일정의 시작 동작일 때만 넘긴다(지속 시간의 종료를 예약한다). */
    public ControlResult execute(
            long deviceId,
            ControlAction action,
            ControlSource source,
            String actor,
            Long ruleId,
            boolean force,
            String nowIso,
            ScheduleRule schedule) {

        try (Held held = exclusive(deviceId)) {
            Device device = devices.findById(deviceId)
                    .orElseThrow(() -> new ControlException("장비를 찾을 수 없습니다: id=" + deviceId));
            if (!device.active()) {
                throw new ControlException("비활성 장비입니다: " + device.name());
            }

            ensureSupported(device, action);

            Instant now = nowIso != null ? TimeUtil.parseIso(nowIso) : TimeUtil.nowUtc(clock);
            String at = TimeUtil.toIso(now);
            DeviceState prevState = device.state();
            DeviceState nextState = action.resolveState(device.controlKind());
            List<Long> metRules = rules.findMetRuleIds(deviceId);
            boolean changed = prevState != nextState || force;
            String result = changed ? "success" : "skipped";
            String message = changed
                    ? "%s %s".formatted(device.name(), action.label())
                    : "이미 %s 상태입니다.".formatted(nextState.label());
            if (changed) {
                deliver(device, action, source, actor, ruleId, now);
            }

            Long logId = transaction.execute(status -> {
                yieldAutomation(device, source, nextState, now, metRules);
                updateTimers(device, nextState.active(), now, schedule);
                if (changed) {
                    devices.updateState(deviceId, nextState, at);
                }
                return logs.insertLog(
                        deviceId, action, source, at, ruleId, actor, prevState, nextState, result, message);
            });
            return ControlResult.of(
                    deviceId, device.name(), action, prevState, nextState, changed, result, message, logId);
        }
    }

    private void deliver(
            Device device, ControlAction action, ControlSource source, String actor, Long ruleId, Instant now) {
        try {
            send(device, action);
        } catch (Throwable e) { // 드라이버의 네이티브 라이브러리가 없을 때처럼 Error 로 실패하는 경우도 있다
            String message = device.name() + " 장비가 응답하지 않아 제어하지 못했습니다.";
            String nowIso = TimeUtil.toIso(now);
            String hourAgo = TimeUtil.toIso(now.minus(Duration.ofHours(1)));
            if (!logs.isRepeatedFailure(device.id(), action, source, message, hourAgo, nowIso)) {
                log.error("{} ({})", message, action.code(), e);
                logs.insertLog(
                        device.id(), action, source, nowIso, ruleId, actor, device.state(), null, "failed", message);
            }
            throw new DeviceException(message, e);
        }
    }

    /** 사람이나 일정이 내린 명령을, 그때 이미 충족돼 있던 조건(metRules)이 되돌리지 않게 한다. */
    private void yieldAutomation(
            Device device, ControlSource source, DeviceState nextState, Instant now, List<Long> metRules) {
        if (device.state().active() != nextState.active()) {
            rules.endCommand(device.id());
        }
        if (source == ControlSource.MANUAL || source == ControlSource.SCHEDULE) {
            rules.yieldToCommand(metRules, TimeUtil.toIso(now.plus(properties.manualHold())));
        }
    }

    /**
     * 이 제어에 맞춰 종료 예약을 정리한다.
     *
     * <ul>
     *   <li>켜면 '다시 켜기'가 필요 없어진다. '끄기'는 남기되, 종료 시각이 없는 일정이 켰다면 지운다.</li>
     *   <li>끄면 진행 중이던 실행도 끝난 것이다. 일정이 잠시 끈 것이라면 원래의 '끄기'도 남겨 둔다.
     *       그 시각이 먼저 오면 '다시 켜기'까지 지워져, 끝났어야 할 실행이 되살아나지 않는다.</li>
     *   <li>이미 꺼져 있던 장비는 일정이 끈 것이 아니므로 다시 켜지 않는다.</li>
     * </ul>
     */
    private void updateTimers(Device device, boolean activates, Instant now, ScheduleRule schedule) {
        long deviceId = device.id();
        Integer minutes = schedule == null ? null : schedule.runMinutes();
        DeviceTimer pending = timers.find(deviceId, !activates).orElse(null);
        if (activates) {
            timers.clear(deviceId, true);
            if (schedule != null && minutes == null) {
                timers.clear(deviceId, false);
            }
        } else if (minutes == null || !(device.state().active() || pending != null)) {
            timers.clearAll(deviceId);
            return;
        }
        if (minutes == null) {
            return;
        }

        // 겹치는 실행은 가장 늦은 종료 시각 하나만 남긴다
        String dueAt = TimeUtil.toIso(now.plus(Duration.ofMinutes(minutes)));
        if (pending == null || pending.dueAt().compareTo(dueAt) < 0) {
            timers.set(deviceId, !activates, schedule.action().opposite(), dueAt, minutes, schedule.id());
        }
    }

    /** 현재 상태의 반대로 전환한다(빠른 제어). */
    public ControlResult toggle(long deviceId, String actor) {
        try (Held held = exclusive(deviceId)) {
            Device device = devices.findById(deviceId)
                    .orElseThrow(() -> new ControlException("장비를 찾을 수 없습니다: id=" + deviceId));
            ControlAction action = device.controlKind() == ControlKind.OPENCLOSE
                    ? (device.state() == DeviceState.OPEN ? ControlAction.CLOSE : ControlAction.OPEN)
                    : (device.state() == DeviceState.ON ? ControlAction.OFF : ControlAction.ON);
            return execute(deviceId, action, ControlSource.MANUAL, actor);
        }
    }
}
