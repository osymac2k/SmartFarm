package kr.smartfarm.service;

import java.time.Clock;
import kr.smartfarm.domain.ControlAction;
import kr.smartfarm.domain.ControlKind;
import kr.smartfarm.domain.ControlSource;
import kr.smartfarm.domain.DeviceState;
import kr.smartfarm.domain.Records.Device;
import kr.smartfarm.repository.ControlLogRepository;
import kr.smartfarm.repository.DeviceRepository;
import kr.smartfarm.util.TimeUtil;
import org.springframework.stereotype.Service;

/**
 * 장비 제어 서비스.
 *
 * <p>모든 제어(수동/자동/일정)는 이 서비스를 통해 실행되고 control_log 에 기록된다.
 */
@Service
public class ControlService {

    private final DeviceRepository devices;
    private final ControlLogRepository logs;
    private final Clock clock;

    public ControlService(DeviceRepository devices, ControlLogRepository logs, Clock clock) {
        this.devices = devices;
        this.logs = logs;
        this.clock = clock;
    }

    public ControlResult execute(long deviceId, ControlAction action, ControlSource source, String actor) {
        return execute(deviceId, action, source, actor, null, false, null);
    }

    public ControlResult execute(
            long deviceId,
            ControlAction action,
            ControlSource source,
            String actor,
            Long ruleId,
            boolean force,
            String nowIso) {

        Device device = devices.findById(deviceId)
                .orElseThrow(() -> new ControlException("장비를 찾을 수 없습니다: id=" + deviceId));
        if (!device.active()) {
            throw new ControlException("비활성 장비입니다: " + device.name());
        }

        ControlKind kind = device.controlKind();
        if (!action.supportedBy(kind)) {
            throw new ControlException(kind == ControlKind.ONOFF
                    ? device.name() + " 은(는) 켜짐/꺼짐 제어만 지원합니다."
                    : device.name() + " 은(는) 열림/닫힘 제어만 지원합니다.");
        }

        String now = nowIso != null ? nowIso : TimeUtil.toIso(TimeUtil.nowUtc(clock));
        DeviceState prevState = device.state();
        DeviceState nextState = action.resolveState(kind);

        if (prevState == nextState && !force) {
            String message = "이미 %s 상태입니다.".formatted(nextState.label());
            long logId = logs.insertLog(
                    deviceId, action, source, now, ruleId, actor, prevState, nextState, "skipped", message);
            return ControlResult.of(
                    deviceId, device.name(), action, prevState, nextState, false, "skipped", message, logId);
        }

        devices.updateState(deviceId, nextState, now);
        String message = "%s %s".formatted(device.name(), action.label());
        long logId =
                logs.insertLog(deviceId, action, source, now, ruleId, actor, prevState, nextState, "success", message);
        return ControlResult.of(
                deviceId, device.name(), action, prevState, nextState, true, "success", message, logId);
    }

    /** 현재 상태의 반대로 전환한다(빠른 제어). */
    public ControlResult toggle(long deviceId, String actor) {
        Device device = devices.findById(deviceId)
                .orElseThrow(() -> new ControlException("장비를 찾을 수 없습니다: id=" + deviceId));
        ControlAction action = device.controlKind() == ControlKind.OPENCLOSE
                ? (device.state() == DeviceState.OPEN ? ControlAction.CLOSE : ControlAction.OPEN)
                : (device.state() == DeviceState.ON ? ControlAction.OFF : ControlAction.ON);
        return execute(deviceId, action, ControlSource.MANUAL, actor);
    }
}
