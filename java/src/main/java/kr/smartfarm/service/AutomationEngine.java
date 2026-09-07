package kr.smartfarm.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import kr.smartfarm.config.SmartFarmProperties;
import kr.smartfarm.domain.ControlSource;
import kr.smartfarm.domain.DeviceState;
import kr.smartfarm.domain.LogicOp;
import kr.smartfarm.domain.Records.AutomationCondition;
import kr.smartfarm.domain.Records.AutomationRule;
import kr.smartfarm.domain.Records.SensorValue;
import kr.smartfarm.domain.ValueKind;
import kr.smartfarm.repository.AutomationRepository;
import kr.smartfarm.repository.SensorRepository;
import kr.smartfarm.util.TimeUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** 자동 제어 엔진 (조건 기반). */
@Service
public class AutomationEngine {

    private static final Logger log = LoggerFactory.getLogger(AutomationEngine.class);

    private final AutomationRepository rules;
    private final SensorRepository sensors;
    private final ControlService control;
    private final SmartFarmProperties properties;
    private final Clock clock;

    public AutomationEngine(
            AutomationRepository rules,
            SensorRepository sensors,
            ControlService control,
            SmartFarmProperties properties,
            Clock clock) {
        this.rules = rules;
        this.sensors = sensors;
        this.control = control;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * 조건 1건 평가.
     *
     * @return 계측값이 없거나 판정할 수 없으면 null
     */
    public static Boolean evaluateCondition(AutomationCondition condition, Map<Long, SensorValue> latest) {
        SensorValue reading = latest.get(condition.sensorId());
        if (reading == null || !reading.hasValue()) {
            return null;
        }

        boolean textComparison = condition.valueKind() == ValueKind.STATE || condition.valueText() != null;
        if (textComparison) {
            if (!condition.operator().supportsText() || reading.stateText() == null) {
                return null;
            }
            String expected = condition.valueText() != null
                    ? condition.valueText()
                    : String.valueOf(condition.valueNum());
            return condition.operator().test(reading.stateText(), expected);
        }

        if (condition.valueNum() == null) {
            return null;
        }
        return condition.operator().test(reading.value(), condition.valueNum());
    }

    /** 규칙의 조건들을 logic_op 로 결합해 평가한다. */
    public static boolean evaluateRule(AutomationRule rule, Map<Long, SensorValue> latest) {
        List<AutomationCondition> conditions = rule.conditions();
        if (conditions.isEmpty()) {
            return false;
        }
        if (rule.logicOp() == LogicOp.OR) {
            for (AutomationCondition condition : conditions) {
                if (Boolean.TRUE.equals(evaluateCondition(condition, latest))) {
                    return true;
                }
            }
            return false;
        }
        for (AutomationCondition condition : conditions) {
            // 판정 불가(null)도 불충족으로 본다.
            if (!Boolean.TRUE.equals(evaluateCondition(condition, latest))) {
                return false;
            }
        }
        return true;
    }

    /** 조건을 화면 표시용 문자열로 만든다. 예) 감우 = 비안옴 | 온도1 &gt; 30 */
    public static String conditionText(AutomationRule rule) {
        List<String> parts = new ArrayList<>();
        for (AutomationCondition condition : rule.conditions()) {
            String value;
            if (condition.valueText() != null && !condition.valueText().isBlank()) {
                value = condition.valueText();
            } else if (condition.valueNum() != null) {
                value = formatNumber(condition.valueNum());
            } else {
                value = "";
            }
            parts.add("%s %s %s".formatted(condition.sensorName(), condition.operator().symbol(), value).strip());
        }
        return String.join(rule.logicOp().joiner(), parts);
    }

    private static String formatNumber(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    /** 활성 규칙을 모두 평가하고 필요한 제어를 실행한다. */
    public List<FiredRule> runOnce(String nowIso) {
        String now = nowIso != null ? nowIso : TimeUtil.toIso(TimeUtil.nowUtc(clock));
        Instant moment = TimeUtil.parseIso(now);
        long siteId = properties.getSiteId();
        Map<Long, SensorValue> latest = sensors.latestValueMap(siteId);
        List<FiredRule> fired = new ArrayList<>();

        for (AutomationRule rule : rules.findAll(siteId, true)) {
            if (!evaluateRule(rule, latest)) {
                continue;
            }

            Instant lastFired = TimeUtil.parseIso(rule.lastFiredAt());
            if (lastFired != null
                    && Duration.between(lastFired, moment).getSeconds() < rule.cooldownSec()) {
                continue;
            }

            DeviceState target = rule.action().resolveState(rule.controlKind());
            if (rule.deviceState() == target) {
                continue;
            }

            try {
                ControlResult result = control.execute(
                        rule.deviceId(), rule.action(), ControlSource.AUTO, null, rule.id(), false, now);
                rules.markFired(rule.id(), now);
                fired.add(new FiredRule(
                        rule.id(),
                        rule.name(),
                        rule.deviceId(),
                        rule.deviceName(),
                        rule.action().code(),
                        rule.action().label(),
                        result.changed(),
                        null));
            } catch (ControlException e) {
                log.warn("자동 제어 규칙 {} 실행 실패: {}", rule.id(), e.getMessage());
                fired.add(new FiredRule(
                        rule.id(), rule.name(), rule.deviceId(), rule.deviceName(), null, null, false, e.getMessage()));
            }
        }
        return fired;
    }

    /** 자동 제어 실행 결과 1건. */
    public record FiredRule(
            long ruleId,
            String ruleName,
            long deviceId,
            String deviceName,
            String action,
            String actionLabel,
            boolean changed,
            String error) {
    }
}
