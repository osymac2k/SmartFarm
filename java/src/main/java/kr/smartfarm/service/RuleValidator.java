package kr.smartfarm.service;

import java.time.DateTimeException;
import kr.smartfarm.domain.ControlAction;
import kr.smartfarm.domain.RainState;
import kr.smartfarm.domain.Records.Device;
import kr.smartfarm.domain.Records.Sensor;
import kr.smartfarm.domain.ScheduleType;
import kr.smartfarm.domain.ValueKind;
import kr.smartfarm.repository.DeviceRepository;
import kr.smartfarm.repository.SensorRepository;
import kr.smartfarm.repository.SiteRepository;
import kr.smartfarm.util.TimeUtil;
import kr.smartfarm.web.Requests.AutomationRequest;
import kr.smartfarm.web.Requests.ConditionRequest;
import kr.smartfarm.web.Requests.ScheduleRequest;
import org.springframework.stereotype.Service;

/**
 * 자동·일정 제어 등록 검증.
 *
 * <p>잘못된 규칙은 저장하기 전에 거부한다. 저장된 뒤에 발견되면 이미 장비를 움직였을 수 있다.
 */
@Service
public class RuleValidator {

    private static final String RAIN_STATES = RainState.DRY + " / " + RainState.RAINING;

    private final SiteRepository sites;
    private final DeviceRepository devices;
    private final SensorRepository sensors;

    public RuleValidator(SiteRepository sites, DeviceRepository devices, SensorRepository sensors) {
        this.sites = sites;
        this.devices = devices;
        this.sensors = sensors;
    }

    public void checkAutomation(AutomationRequest request) {
        checkTarget(request.houseId(), request.deviceId(), request.action());
        request.conditions().forEach(this::checkCondition);
    }

    public void checkSchedule(ScheduleRequest request) {
        checkRunDate(request.runDate());
        checkTarget(request.houseId(), request.deviceId(), request.action());
        if (request.typeOrDefault() == ScheduleType.WEEKLY && request.daysOfWeek() == null) {
            throw new ControlException("요일 일정은 days_of_week 가 필요합니다.");
        }
        if (request.typeOrDefault() == ScheduleType.ONCE && request.runDate() == null) {
            throw new ControlException("1회 일정은 run_date 가 필요합니다.");
        }
        if (request.durationMin() != null && request.action().opposite() == null) {
            throw new ControlException("정지 동작에는 지속 시간(duration_min)을 지정할 수 없습니다.");
        }
    }

    /** 2026-02-30 처럼 형식만 맞는 날짜를 걸러낸다. */
    private static void checkRunDate(String runDate) {
        if (runDate == null) {
            return;
        }
        try {
            TimeUtil.parseDate(runDate);
        } catch (DateTimeException e) {
            throw new ControlException("run_date: 달력에 없는 날짜입니다.");
        }
    }

    private void checkTarget(long houseId, long deviceId, ControlAction action) {
        if (sites.findHouse(houseId).isEmpty()) {
            throw new ControlException("동을 찾을 수 없습니다: " + houseId);
        }
        Device device =
                devices.findById(deviceId).orElseThrow(() -> new ControlException("장비를 찾을 수 없습니다."));
        if (device.houseId() != houseId) {
            throw new ControlException(device.name() + " 은(는) 다른 동의 장비입니다.");
        }
        ControlService.ensureSupported(device, action);
    }

    private void checkCondition(ConditionRequest condition) {
        Sensor sensor = sensors.findById(condition.sensorId())
                .orElseThrow(() -> new ControlException("센서를 찾을 수 없습니다: " + condition.sensorId()));
        String text = condition.valueText();
        Double number = condition.valueNum();

        if (number != null && !Double.isFinite(number)) { // 1e999 는 무한대로, "NaN" 은 NaN 으로 해석된다
            throw new ControlException(sensor.name() + " 조건의 value_num 은 유한한 숫자여야 합니다.");
        }
        if (sensor.valueKind() == ValueKind.STATE) {
            if (!condition.operator().supportsText()) {
                throw new ControlException(sensor.name() + " 조건은 = 또는 != 만 사용할 수 있습니다.");
            }
            if (text != null && !text.equals(RainState.DRY) && !text.equals(RainState.RAINING)) {
                throw new ControlException("%s 조건 값은 %s 중 하나여야 합니다.".formatted(sensor.name(), RAIN_STATES));
            }
            if (text == null && (number == null || (number != 0 && number != 1))) {
                throw new ControlException("%s 조건에는 value_text(%s) 또는 value_num(0/1)이 필요합니다."
                        .formatted(sensor.name(), RAIN_STATES));
            }
            return;
        }
        if (text != null) {
            throw new ControlException(sensor.name() + " 조건에는 value_text 를 쓸 수 없습니다. value_num 을 사용하세요.");
        }
        if (number == null) {
            throw new ControlException(sensor.name() + " 조건에는 value_num 이 필요합니다.");
        }
    }
}
