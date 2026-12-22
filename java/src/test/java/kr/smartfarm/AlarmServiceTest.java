package kr.smartfarm;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import kr.smartfarm.repository.AlarmRepository;
import kr.smartfarm.service.AlarmService;
import kr.smartfarm.util.TimeUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@DisplayName("알람 서비스")
class AlarmServiceTest extends AbstractIntegrationTest {

    @Autowired
    AlarmService alarmService;

    @Autowired
    AlarmRepository alarms;

    @Test
    @DisplayName("임계치를 넘으면 알람이 발생한다")
    void thresholdRaisesAlarm() {
        reading("H1_TEMP1", 26.0);

        var raised = alarmService.runOnce(null);
        assertThat(raised).extracting(AlarmService.RaisedAlarm::sensorName).containsExactly("온도1");
        assertThat(raised.get(0).level()).isEqualTo("warning");
        assertThat(alarms.countUnacknowledged(1)).isEqualTo(1);
    }

    @Test
    @DisplayName("쿨다운 동안에는 중복 알람을 만들지 않는다")
    void cooldownPreventsDuplicates() {
        reading("H1_TEMP1", 26.0);
        alarmService.runOnce(null);
        alarmService.runOnce(null);

        assertThat(alarms.findAlarms(1, 10, false)).hasSize(1);
    }

    @Test
    @DisplayName("정상 값이면 알람이 없다")
    void normalValueRaisesNothing() {
        reading("H1_TEMP1", 22.0);
        assertThat(alarmService.runOnce(null)).isEmpty();
    }

    @Test
    @DisplayName("알람을 일괄 확인 처리한다")
    void acknowledgeAll() {
        reading("H1_TEMP1", 40.0);
        alarmService.runOnce(null);
        assertThat(alarms.countUnacknowledged(1)).isGreaterThanOrEqualTo(1);

        alarms.acknowledgeAll(1, TimeUtil.toIso(Instant.now()));
        assertThat(alarms.countUnacknowledged(1)).isZero();
    }

    @Test
    @DisplayName("과거 계측값으로 알람 이력을 만든다")
    void backfillCreatesHistory() {
        Instant start = Instant.now().minus(Duration.ofHours(3));
        for (int index = 0; index < 6; index++) {
            reading("H1_TEMP1", 30.0, null, TimeUtil.toIso(start.plus(Duration.ofMinutes(30L * index))));
        }
        jdbc.update(
                "INSERT INTO sensor_reading (sensor_id, measured_at, value) VALUES (4, ?, 'ERR')",
                TimeUtil.toIso(start)); // 숫자가 아닌 값은 건너뛴다

        int created = alarmService.backfill(null);
        assertThat(created).isEqualTo(6); // 30분 간격 > 쿨다운 60초
        assertThat(alarms.findAlarms(1, 50, false)).hasSize(6);
    }
}
