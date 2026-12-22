package kr.smartfarm.service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import kr.smartfarm.config.SmartFarmProperties;
import kr.smartfarm.domain.Records.Sensor;
import kr.smartfarm.domain.RainState;
import kr.smartfarm.domain.SensorScope;
import kr.smartfarm.domain.ValueKind;
import kr.smartfarm.repository.SensorRepository;
import kr.smartfarm.util.TimeUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 센서 시뮬레이터.
 *
 * <p>실제 설비(PLC, LoRa 게이트웨이 등) 연동 전 개발·데모용으로 현실적인 일주기 패턴의 계측값을 생성한다.
 */
@Service
public class SensorSimulator {

    /** 강우는 한번 시작되면 얼마간 지속된다(틱마다 무작위로 뒤집히지 않도록). */
    public static final double RAIN_START_PROBABILITY = 0.02;
    public static final double RAIN_STOP_PROBABILITY = 0.20;

    private final SensorRepository sensors;
    private final SmartFarmProperties properties;
    private final SiteClock siteClock;
    private final Random random;

    private boolean raining;

    @Autowired
    public SensorSimulator(SensorRepository sensors, SmartFarmProperties properties, SiteClock siteClock) {
        this(sensors, properties, siteClock, new Random());
    }

    public SensorSimulator(
            SensorRepository sensors, SmartFarmProperties properties, SiteClock siteClock, Random random) {
        this.sensors = sensors;
        this.properties = properties;
        this.siteClock = siteClock;
        this.random = random;
    }

    public boolean isRaining() {
        return raining;
    }

    public void setRaining(boolean raining) {
        this.raining = raining;
    }

    public boolean advanceRain() {
        double threshold = raining ? RAIN_STOP_PROBABILITY : RAIN_START_PROBABILITY;
        if (random.nextDouble() < threshold) {
            raining = !raining;
        }
        return raining;
    }

    /** 0(새벽) ~ 1(오후 3시) 사이의 일주기 계수. */
    public static double diurnal(double hourOfDay) {
        double normalized = Math.max(0.0, Math.min(1.0, (hourOfDay - 4.0) / 16.0));
        return Math.sin(Math.PI * normalized);
    }

    /** 센서 유형별 기준값 (사업장 표준시 기준 일주기 반영). */
    public static double baseValue(Sensor sensor, ZonedDateTime moment, double phase) {
        double hour = moment.getHour() + moment.getMinute() / 60.0;
        double day = diurnal(hour);
        boolean external = sensor.scope() == SensorScope.EXTERNAL;

        return switch (sensor.type()) {
            case TEMPERATURE -> (external ? 24.0 : 22.0) + (external ? 6.5 : 5.0) * day + phase;
            case HUMIDITY -> (external ? 62.0 : 58.0) - 18.0 * day + phase;
            case SOIL_TEMPERATURE -> 25.0 + 3.0 * day + phase * 0.4;
            case SOIL_MOISTURE -> 86.0 - 4.0 * day + phase * 0.5;
            case EC -> 1.80 + 0.15 * day + phase * 0.05;
            case PH -> 6.3 + 0.1 * day;
            case CO2 -> 620.0 - 120.0 * day;
            case SOLAR -> Math.max(0.0, 780.0 * day);
            case WIND_SPEED -> 2.5 + 2.5 * day;
            case RAIN, WIND_DIRECTION -> 0.0;
        };
    }

    public static double clamp(Sensor sensor, double value) {
        double result = value;
        if (sensor.minValue() != null) {
            result = Math.max(sensor.minValue(), result);
        }
        if (sensor.maxValue() != null) {
            result = Math.min(sensor.maxValue(), result);
        }
        return result;
    }

    /** 현재 시각 기준 계측값 1세트를 생성한다. */
    public int tick(Instant moment) {
        Instant at = moment != null ? moment : siteClock.now().toInstant();
        ZonedDateTime local = at.atZone(siteClock.zone());
        String measuredAt = TimeUtil.toIso(at);
        boolean wet = advanceRain();

        List<Object[]> rows = new ArrayList<>();
        for (Sensor sensor : sensors.findAll(properties.getSiteId())) {
            if (isStateSensor(sensor)) {
                double value = wet ? 1.0 : 0.0;
                rows.add(new Object[] {sensor.id(), measuredAt, value, RainState.of(value)});
                continue;
            }
            double noise = random.nextDouble(-0.35, 0.35);
            double value = round(clamp(sensor, baseValue(sensor, local, 0.0) + noise));
            rows.add(new Object[] {sensor.id(), measuredAt, value, null});
        }
        sensors.insertReadings(rows);
        return rows.size();
    }

    /** 차트용 과거 데이터를 생성한다. */
    public int backfill(int hours, int stepMinutes) {
        List<Sensor> all = sensors.findAll(properties.getSiteId());
        Map<Long, Double> phases = new HashMap<>();
        for (Sensor sensor : all) {
            phases.put(sensor.id(), random.nextDouble(-0.8, 0.8));
        }

        ZoneId zone = siteClock.zone();
        Instant end = siteClock.now().toInstant();
        Instant moment = end.minusSeconds((long) hours * 3600);
        List<Object[]> rows = new ArrayList<>();

        while (!moment.isAfter(end)) {
            ZonedDateTime local = moment.atZone(zone);
            String measuredAt = TimeUtil.toIso(moment);
            boolean wet = advanceRain();
            for (Sensor sensor : all) {
                if (isStateSensor(sensor)) {
                    double value = wet ? 1.0 : 0.0;
                    rows.add(new Object[] {sensor.id(), measuredAt, value, RainState.of(value)});
                    continue;
                }
                double noise = random.nextDouble(-0.3, 0.3);
                double value = round(clamp(sensor, baseValue(sensor, local, phases.get(sensor.id())) + noise));
                rows.add(new Object[] {sensor.id(), measuredAt, value, null});
            }
            moment = moment.plusSeconds((long) stepMinutes * 60);
        }

        sensors.insertReadings(rows);
        return rows.size();
    }

    private static boolean isStateSensor(Sensor sensor) {
        return sensor.valueKind() == ValueKind.STATE || sensor.type() == kr.smartfarm.domain.SensorType.RAIN;
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
