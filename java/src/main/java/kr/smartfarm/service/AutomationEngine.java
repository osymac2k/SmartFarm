package kr.smartfarm.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import kr.smartfarm.config.SmartFarmProperties;
import kr.smartfarm.domain.ControlSource;
import kr.smartfarm.domain.LogicOp;
import kr.smartfarm.domain.Records.AutomationCondition;
import kr.smartfarm.domain.Records.AutomationRule;
import kr.smartfarm.domain.Records.SensorValue;
import kr.smartfarm.repository.AutomationRepository;
import kr.smartfarm.repository.SensorRepository;
import kr.smartfarm.util.NumberUtil;
import kr.smartfarm.util.TimeUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 조건이 새로 충족될 때 장비를 제어한다.
 *
 * <ul>
 *   <li>조건이 충족돼 있는 동안 사람이나 일정이 장비를 제어했다면, 그 명령을 되돌리지 않는다.</li>
 *   <li>같은 장비에 반대되는 규칙이 동시에 충족되면 닫힘·꺼짐·정지가 우선한다.
 *       밀려난 규칙은 상황이 끝나면 다시 동작한다.</li>
 *   <li>오래된 계측값으로는 판단하지 않는다. 다만 닫힘 조건이 충족된 채로 센서가 끊기면,
 *       풀렸다는 확인이 있을 때까지 장비를 열지 않는다.</li>
 * </ul>
 */
@Service
public class AutomationEngine {

    private static final Logger log = LoggerFactory.getLogger(AutomationEngine.class);

    private final AutomationRepository rules;
    private final SensorRepository sensors;
    private final ControlService control;
    private final TransactionTemplate transaction;
    private final SmartFarmProperties properties;
    private final Clock clock;

    /** 이미 기록한 지원하지 않는 규칙. 주기마다 같은 경고를 남기지 않는다. */
    private final Set<Long> reported = ConcurrentHashMap.newKeySet();

    public AutomationEngine(
            AutomationRepository rules,
            SensorRepository sensors,
            ControlService control,
            TransactionTemplate transaction,
            SmartFarmProperties properties,
            Clock clock) {
        this.rules = rules;
        this.sensors = sensors;
        this.control = control;
        this.transaction = transaction;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * 조건 1건 평가.
     *
     * @return 쓸 수 있는 계측값이 없으면 null(판정 불가)
     */
    public static Boolean evaluateCondition(AutomationCondition condition, Map<Long, SensorValue> latest) {
        SensorValue reading = latest.get(condition.sensorId());
        if (reading == null || !reading.hasValue()) {
            return null;
        }

        if (condition.valueText() != null && !condition.valueText().isEmpty()) {
            if (!condition.operator().supportsText() || reading.stateText() == null) {
                return null;
            }
            return condition.operator().test(reading.stateText(), condition.valueText());
        }

        if (condition.valueNum() == null) {
            return null;
        }
        return condition.operator().test(reading.value(), condition.valueNum());
    }

    /**
     * 규칙의 조건들을 logic_op 로 결합한다.
     *
     * @return 값이 없어 참/거짓을 정할 수 없으면 null
     */
    public static Boolean ruleState(AutomationRule rule, Map<Long, SensorValue> latest) {
        if (rule.conditions().isEmpty()) {
            return false;
        }
        boolean decisive = rule.logicOp() == LogicOp.OR; // OR 은 참 하나, AND 는 거짓 하나로 결정된다
        boolean unknown = false;
        for (AutomationCondition condition : rule.conditions()) {
            Boolean result = evaluateCondition(condition, latest);
            if (result == null) {
                unknown = true;
            } else if (result == decisive) {
                return decisive;
            }
        }
        return unknown ? null : Boolean.valueOf(!decisive);
    }

    /** 규칙이 확실히 충족됐는지. */
    public static boolean evaluateRule(AutomationRule rule, Map<Long, SensorValue> latest) {
        return Boolean.TRUE.equals(ruleState(rule, latest));
    }

    /** 조건을 화면 표시용 문자열로 만든다. 예) 감우 = 비안옴 | 온도1 &gt; 30 */
    public static String conditionText(AutomationRule rule) {
        List<String> parts = new ArrayList<>();
        for (AutomationCondition condition : rule.conditions()) {
            String value;
            if (condition.valueText() != null && !condition.valueText().isEmpty()) {
                value = condition.valueText();
            } else if (condition.valueNum() != null) {
                value = NumberUtil.format(condition.valueNum());
            } else {
                value = "";
            }
            parts.add("%s %s %s".formatted(condition.sensorName(), condition.operator().symbol(), value).strip());
        }
        return String.join(rule.logicOp().joiner(), parts);
    }

    /** 규칙을 평가하고 필요한 제어를 실행한다. */
    public List<FiredRule> runOnce(String nowIso) {
        String now = nowIso != null ? nowIso : TimeUtil.toIso(TimeUtil.nowUtc(clock));
        observe(now);
        return act(now);
    }

    /**
     * 조건을 평가해 충족 상태를 기록한다.
     *
     * <p>같은 주기의 일정 제어가 이 결과를 보고 판단하므로, 장비가 한 주기에 두 번 움직이지 않는다.
     */
    public void observe(String nowIso) {
        Instant now = TimeUtil.parseIso(nowIso);
        Map<Long, SensorValue> latest =
                sensors.freshValueMap(properties.getSiteId(), now, properties.staleLimit());
        List<Long> unmet = new ArrayList<>();
        List<Long> met = new ArrayList<>();
        List<Long> handled = new ArrayList<>();
        transaction.executeWithoutResult(status -> { // 읽고 쓰는 사이에 들어온 수동 제어의 표시를 지우지 않게 한다
            for (AutomationRule rule : activeRules()) {
                Boolean state = ruleState(rule, latest);
                if (Boolean.TRUE.equals(state)) {
                    // 서버나 센서가 오래 멈췄다면 새로 충족된 것으로 본다
                    boolean seenRecently = TimeUtil.isWithin(rule.conditionTrueAt(), now, properties.staleLimit());
                    (rule.conditionHandled() && seenRecently ? handled : met).add(rule.id());
                } else if (Boolean.FALSE.equals(state) && rule.conditionTrueAt() != null) {
                    unmet.add(rule.id());
                }
            }
            rules.setCondition(unmet, null, false);
            rules.setCondition(met, nowIso, false);
            rules.setCondition(handled, nowIso, true);
        });
    }

    /** 이번 주기에 충족이 확인된 규칙을 실행한다. */
    public List<FiredRule> act(String nowIso) {
        Instant now = TimeUtil.parseIso(nowIso);
        Map<Long, AutomationRule> closing = closingRules();
        List<FiredRule> fired = new ArrayList<>();
        Set<Long> unresponsive = new HashSet<>();
        for (AutomationRule listed : activeRules()) {
            long deviceId = listed.deviceId();
            if (unresponsive.contains(deviceId) || !isReady(listed, now, nowIso, closing)) {
                continue;
            }
            try (ControlService.Held held = ControlService.exclusive(deviceId)) {
                // 앞선 장비의 응답을 기다리는 동안 사람이 장비나 규칙을 바꿨을 수 있다
                AutomationRule rule = rules.findById(listed.id()).orElse(null);
                if (rule == null || !isReady(rule, now, nowIso, closing)) {
                    continue;
                }
                try {
                    ControlResult result = control.execute(
                            deviceId, rule.action(), ControlSource.AUTO, null, rule.id(), false, nowIso, null);
                    rules.markFired(rule.id(), nowIso);
                    fired.add(new FiredRule(
                            rule.id(),
                            rule.name(),
                            deviceId,
                            rule.deviceName(),
                            rule.action().code(),
                            rule.action().label(),
                            result.changed(),
                            null));
                } catch (DeviceException e) { // 다음 주기에 다시 시도한다
                    unresponsive.add(deviceId);
                    fired.add(FiredRule.failed(rule, e.getMessage()));
                } catch (ControlException e) { // 설정 오류는 다시 시도해도 같다
                    rules.setCondition(List.of(rule.id()), nowIso, true);
                    fired.add(FiredRule.failed(rule, e.getMessage()));
                } catch (Throwable e) { // 한 규칙의 오류가 다른 장비의 제어를 막지 않게 한다
                    log.error("자동 제어 {} 처리 실패", rule.id(), e);
                    fired.add(FiredRule.failed(rule, "처리 중 오류가 발생했습니다."));
                }
            }
        }
        return fired;
    }

    /**
     * 닫힘·꺼짐·정지 조건 때문에 지금 열거나 켜면 안 되는 장비와 그 규칙.
     *
     * <p>조건이 충족됐거나, 충족된 채로 센서가 끊겨 풀렸는지 알 수 없는 규칙이다.
     */
    public Map<Long, AutomationRule> closingRules() {
        Map<Long, AutomationRule> closing = new HashMap<>();
        for (AutomationRule rule : activeRules()) {
            if (rule.conditionTrueAt() != null && !activates(rule)) {
                closing.put(rule.deviceId(), rule);
            }
        }
        return closing;
    }

    private List<AutomationRule> activeRules() {
        List<AutomationRule> active = new ArrayList<>();
        for (AutomationRule rule : rules.findAll(properties.getSiteId(), true)) {
            if (rule.action().supportedBy(rule.controlKind())) {
                active.add(rule);
            } else if (reported.add(rule.id())) { // 이전 버전이 검증 없이 저장한 규칙
                log.warn("자동 제어 {}: 장비가 지원하지 않는 동작이라 무시합니다.", rule.id());
            }
        }
        return active;
    }

    private static boolean activates(AutomationRule rule) {
        return rule.action().activates(rule.controlKind());
    }

    /** 이번 주기에 조건이 충족됐고, 장비를 움직여야 하는 규칙인지. */
    private boolean isReady(AutomationRule rule, Instant now, String nowIso, Map<Long, AutomationRule> closing) {
        if (!nowIso.equals(rule.conditionTrueAt()) || rule.conditionHandled() || isWaiting(rule, now)) {
            return false;
        }
        if (activates(rule) == rule.deviceState().active()) {
            return false;
        }
        // 여는 규칙은 닫힘 조건에 밀린다. 풀리면 그때 동작한다
        return !(activates(rule) && closing.containsKey(rule.deviceId()));
    }

    /** 쿨다운이나 수동 제어 유지 시간이 남았는지. 시계가 틀렸던 동안 기록된 먼 미래 시각은 무시한다. */
    private boolean isWaiting(AutomationRule rule, Instant now) {
        Instant lastFired = TimeUtil.parseIso(rule.lastFiredAt());
        if (lastFired != null
                && Duration.between(lastFired, now).abs().compareTo(Duration.ofSeconds(rule.cooldownSec())) < 0) {
            return true;
        }
        Instant holdUntil = TimeUtil.parseIso(rule.holdUntil());
        return holdUntil != null && now.isBefore(holdUntil) && !holdUntil.isAfter(now.plus(properties.manualHold()));
    }

    /** 자동 제어 실행 결과 1건. 실행하지 못했으면 규칙과 error 만 있다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FiredRule(
            long ruleId,
            String ruleName,
            Long deviceId,
            String deviceName,
            String action,
            String actionLabel,
            Boolean changed,
            String error) {

        static FiredRule failed(AutomationRule rule, String error) {
            return new FiredRule(rule.id(), rule.name(), null, null, null, null, null, error);
        }
    }
}
