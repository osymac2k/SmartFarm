package kr.smartfarm;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import kr.smartfarm.domain.DeviceState;
import kr.smartfarm.domain.Records.AutomationRule;
import kr.smartfarm.repository.AutomationRepository;
import kr.smartfarm.repository.DeviceRepository;
import kr.smartfarm.service.AutomationEngine;
import kr.smartfarm.util.NumberUtil;
import kr.smartfarm.util.TimeUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@DisplayName("자동 제어 엔진")
class AutomationEngineTest extends AbstractIntegrationTest {

    @Autowired
    AutomationEngine engine;

    @Autowired
    AutomationRepository rules;

    @Autowired
    DeviceRepository devices;

    private AutomationRule rule(long id) {
        return rules.findById(id).orElseThrow();
    }

    @Test
    @DisplayName("조건 문자열이 화면 표기와 같다")
    void conditionTextMatchesDisplay() {
        assertThat(AutomationEngine.conditionText(rule(1))).isEqualTo("감우 = 비안옴 | 온도1 > 30");
        assertThat(AutomationEngine.conditionText(rule(2))).isEqualTo("온도1 < 10");
        assertThat(Stream.of(30.0, -0.5, 12.3456789, 0.00001, 1500123.5, 0.0).map(NumberUtil::format))
                .containsExactly("30", "-0.5", "12.3457", "1e-05", "1.50012e+06", "0"); // Python 의 :g 와 같다
    }

    @Test
    @DisplayName("OR 규칙은 조건 하나만 충족해도 참")
    void orRuleFiresWhenOneConditionHolds() {
        reading("EXT_RAIN", 0.0, "비안옴", null);
        reading("H1_TEMP1", 12.0);

        assertThat(AutomationEngine.evaluateRule(rule(1), latest())).isTrue();
    }

    @Test
    @DisplayName("AND 규칙은 모든 조건을 충족해야 참")
    void andRuleRequiresAllConditions() {
        reading("H1_TEMP1", 12.0);
        assertThat(AutomationEngine.evaluateRule(rule(2), latest())).isFalse();

        reading("H1_TEMP1", 8.0);
        assertThat(AutomationEngine.evaluateRule(rule(2), latest())).isTrue();
    }

    @Test
    @DisplayName("계측값이 없으면 발화하지 않는다")
    void ruleWithoutReadingDoesNotFire() {
        assertThat(AutomationEngine.evaluateRule(rule(2), latest())).isFalse();
    }

    @Test
    @DisplayName("값이 없어 정할 수 없는 규칙은 참도 거짓도 아니다")
    void missingValueMakesRuleUnknown() {
        reading("H1_TEMP1", 22.0); // 규칙 1: 감우 = 비안옴 | 온도1 > 30 (감우 값 없음)
        assertThat(AutomationEngine.ruleState(rule(1), latest())).isNull();
        jdbc.update("UPDATE automation_rule SET logic_op = 'AND' WHERE id = 1");
        assertThat(AutomationEngine.ruleState(rule(1), latest())).isFalse();

        reading("H1_TEMP1", 33.0);
        assertThat(AutomationEngine.ruleState(rule(1), latest())).isNull();
        jdbc.update("UPDATE automation_rule SET logic_op = 'OR' WHERE id = 1");
        assertThat(AutomationEngine.ruleState(rule(1), latest())).isTrue();
    }

    @Test
    @DisplayName("센서 값이 끊긴 동안에는 충족 기록을 지우지 않는다")
    void unknownStateKeepsHandledRule() {
        reading("H1_TEMP1", 33.0);
        engine.runOnce(null);
        jdbc.update("DELETE FROM sensor_reading");
        engine.runOnce(null);
        assertThat(rule(5).conditionTrueAt()).isNotNull();

        reading("H1_TEMP1", 22.0);
        engine.runOnce(null);
        assertThat(rule(5).conditionTrueAt()).isNull();
    }

    @Test
    @DisplayName("감우 상태 조건이 문자열로 비교된다")
    void stateConditionMatchesRain() {
        reading("EXT_RAIN", 1.0, "비내림", null);
        reading("H1_TEMP1", 22.0);
        var latest = latest();

        assertThat(AutomationEngine.evaluateRule(rule(3), latest)).isTrue();
        assertThat(AutomationEngine.evaluateRule(rule(1), latest)).isFalse();
    }

    @Test
    @DisplayName("규칙을 실행하고 쿨다운을 지킨다")
    void engineExecutesAndRespectsCooldown() {
        reading("EXT_RAIN", 0.0, "비안옴", null);
        reading("H1_TEMP1", 33.0);

        var fired = engine.runOnce(null);
        assertThat(fired).extracting(AutomationEngine.FiredRule::ruleId).contains(1L);
        assertThat(devices.findById(1).orElseThrow().state()).isEqualTo(DeviceState.OPEN);

        // 같은 상태에서 재실행하면 추가 제어가 없다
        assertThat(engine.runOnce(null)).isEmpty();

        // 조건이 풀렸다가 다시 충족돼도 쿨다운 안에는 동작하지 않는다
        jdbc.update("UPDATE device SET state = 'closed' WHERE id = 1");
        rules.setCondition(List.of(1L), null, false);
        assertThat(engine.runOnce(null)).noneMatch(item -> item.ruleId() == 1L);

        // 쿨다운이 지나면 다시 동작한다
        rules.markFired(1, TimeUtil.toIso(Instant.now().minus(Duration.ofHours(1))));
        assertThat(engine.runOnce(null)).anyMatch(item -> item.ruleId() == 1L);
    }

    @Test
    @DisplayName("사용하지 않는 규칙은 무시한다")
    void disabledRuleIsIgnored() {
        reading("EXT_RAIN", 0.0, "비안옴", null);
        reading("H1_TEMP1", 33.0);
        rules.findAll(1, false).forEach(rule -> rules.setEnabled(rule.id(), false));

        assertThat(engine.runOnce(null)).isEmpty();
    }
}
