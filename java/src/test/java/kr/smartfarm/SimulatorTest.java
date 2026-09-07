package kr.smartfarm;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.List;
import java.util.Random;
import kr.smartfarm.config.SmartFarmProperties;
import kr.smartfarm.repository.WeatherRepository;
import kr.smartfarm.service.SensorSimulator;
import kr.smartfarm.service.WeatherSimulator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@DisplayName("센서/기상 시뮬레이터")
class SimulatorTest extends AbstractIntegrationTest {

    @Autowired
    SmartFarmProperties properties;

    @Autowired
    WeatherRepository weather;

    @Autowired
    Clock clock;

    private SensorSimulator simulator(long seed) {
        return new SensorSimulator(sensors, properties, clock, new Random(seed));
    }

    @Test
    @DisplayName("한 틱에 센서 수만큼 계측값을 만든다")
    void tickWritesOneReadingPerSensor() {
        assertThat(simulator(7).tick(null)).isEqualTo(8);
        assertThat(sensors.findLatestValues(1)).allMatch(value -> value.value() != null);
    }

    @Test
    @DisplayName("계측값이 센서 상·하한을 벗어나지 않는다")
    void valuesStayInsideSensorLimits() {
        SensorSimulator simulator = simulator(3);
        for (int index = 0; index < 20; index++) {
            simulator.tick(null);
        }

        List<Boolean> results = jdbc.query(
                """
                SELECT MIN(r.value) >= s.min_value AND MAX(r.value) <= s.max_value AS ok
                  FROM sensor_reading r JOIN sensor s ON s.id = r.sensor_id
                 GROUP BY s.id
                """,
                (rs, rowNum) -> rs.getBoolean("ok"));
        assertThat(results).isNotEmpty().allMatch(Boolean::booleanValue);
    }

    @Test
    @DisplayName("감우 상태는 한 번 바뀌면 얼마간 유지된다")
    void rainStateIsSticky() {
        SensorSimulator simulator = simulator(1);
        boolean[] states = new boolean[50];
        for (int index = 0; index < states.length; index++) {
            states[index] = simulator.advanceRain();
        }

        int flips = 0;
        for (int index = 1; index < states.length; index++) {
            if (states[index] != states[index - 1]) {
                flips++;
            }
        }
        assertThat(flips).isLessThan(15);
    }

    @Test
    @DisplayName("비가 오면 감우 센서에 상태 문자열이 기록된다")
    void rainReadingHasStateText() {
        SensorSimulator simulator = new SensorSimulator(sensors, properties, clock, new Random() {
            @Override
            public double nextDouble() {
                return 1.0; // 상태 전환 없음
            }

            @Override
            public double nextDouble(double origin, double bound) {
                return 0.0;
            }
        });
        simulator.setRaining(true);
        simulator.tick(null);

        var rain = sensors.findLatestValues(1).stream()
                .filter(value -> value.sensor().code().equals("EXT_RAIN"))
                .findFirst()
                .orElseThrow();
        assertThat(rain.stateText()).isEqualTo("비내림");
    }

    @Test
    @DisplayName("과거 데이터 생성 개수가 맞는다")
    void backfillFillsRequestedWindow() {
        int count = simulator(5).backfill(2, 30);

        assertThat(count).isEqualTo(8 * 5); // 0,30,60,90,120분 × 센서 8개
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sensor_reading", Integer.class))
                .isEqualTo(count);
    }

    @Test
    @DisplayName("강우 시 기상정보가 비로 갱신된다")
    void weatherTickReflectsRain() {
        new WeatherSimulator(weather, properties, clock, new Random(2)).tick(true);

        var current = weather.findCurrent(1).orElseThrow();
        assertThat(current.condition()).isEqualTo("비");
        assertThat(current.precipitation()).endsWith("mm");
        assertThat(weather.findForecast(1, "0000-01-01", 5)).hasSize(3);
    }
}
