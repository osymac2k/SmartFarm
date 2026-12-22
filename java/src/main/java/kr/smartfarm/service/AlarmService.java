package kr.smartfarm.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import kr.smartfarm.config.SmartFarmProperties;
import kr.smartfarm.domain.Records.AlarmThreshold;
import kr.smartfarm.domain.Records.ReadingPoint;
import kr.smartfarm.domain.Records.SensorValue;
import kr.smartfarm.repository.AlarmRepository;
import kr.smartfarm.repository.SensorRepository;
import kr.smartfarm.util.NumberUtil;
import kr.smartfarm.util.TimeUtil;
import org.springframework.stereotype.Service;

/** 알람 평가 서비스 (임계치 위반 감지). */
@Service
public class AlarmService {

    /** 동일 임계치 재알람 최소 간격(초). */
    public static final long COOLDOWN_SEC = 60;

    private final AlarmRepository alarms;
    private final SensorRepository sensors;
    private final SmartFarmProperties properties;
    private final Clock clock;

    public AlarmService(
            AlarmRepository alarms, SensorRepository sensors, SmartFarmProperties properties, Clock clock) {
        this.alarms = alarms;
        this.sensors = sensors;
        this.properties = properties;
        this.clock = clock;
    }

    public List<RaisedAlarm> runOnce(String nowIso) {
        String now = nowIso != null ? nowIso : TimeUtil.toIso(TimeUtil.nowUtc(clock));
        Instant moment = TimeUtil.parseIso(now);
        long siteId = properties.getSiteId();
        Map<Long, SensorValue> latest = sensors.freshValueMap(siteId, moment, properties.staleLimit());
        List<RaisedAlarm> raised = new ArrayList<>();

        for (AlarmThreshold threshold : alarms.findThresholds(siteId, true)) {
            SensorValue reading = latest.get(threshold.sensorId());
            if (reading == null || !reading.hasValue()) {
                continue;
            }
            if (!threshold.operator().test(reading.value(), threshold.valueNum())) {
                continue;
            }

            Instant lastAt = alarms.findLastOccurrence(threshold.id())
                    .map(TimeUtil::parseIso)
                    .orElse(null);
            if (lastAt != null && Duration.between(lastAt, moment).abs().getSeconds() < COOLDOWN_SEC) {
                continue;
            }

            String message = messageFor(threshold, reading.value());
            long alarmId = alarms.insertAlarm(
                    threshold.sensorId(), threshold.id(), threshold.level(), reading.value(), message, now);
            raised.add(new RaisedAlarm(
                    alarmId,
                    threshold.sensorId(),
                    threshold.sensorName(),
                    threshold.level().code(),
                    threshold.level().label(),
                    reading.value(),
                    message));
        }
        return raised;
    }

    /** 과거 계측값을 훑어 알람 이력을 만든다(시드/데모용). */
    public int backfill(String startIso) {
        long siteId = properties.getSiteId();
        String start = startIso != null
                ? startIso
                : TimeUtil.toIso(TimeUtil.nowUtc(clock).minus(Duration.ofHours(24)));
        int created = 0;

        for (AlarmThreshold threshold : alarms.findThresholds(siteId, true)) {
            List<ReadingPoint> violations = sensors.findViolations(
                    threshold.sensorId(), start, threshold.operator().symbol(), threshold.valueNum());
            Instant lastAt = null;
            for (ReadingPoint point : violations) {
                Instant occurred = TimeUtil.parseIso(point.measuredAt());
                if (occurred == null) {
                    continue;
                }
                if (lastAt != null && Duration.between(lastAt, occurred).getSeconds() < COOLDOWN_SEC) {
                    continue;
                }
                alarms.insertAlarm(
                        threshold.sensorId(),
                        threshold.id(),
                        threshold.level(),
                        point.value(),
                        messageFor(threshold, point.value()),
                        point.measuredAt());
                lastAt = occurred;
                created++;
            }
        }
        return created;
    }

    private static String messageFor(AlarmThreshold threshold, double value) {
        if (threshold.message() != null && !threshold.message().isBlank()) {
            return threshold.message();
        }
        String unit = threshold.unit() == null ? "" : threshold.unit();
        return "%s %s%s".formatted(threshold.sensorName(), NumberUtil.format(value), unit);
    }

    /** 발생한 알람 1건. */
    public record RaisedAlarm(
            long alarmId,
            long sensorId,
            String sensorName,
            String level,
            String levelLabel,
            Double value,
            String message) {
    }
}
