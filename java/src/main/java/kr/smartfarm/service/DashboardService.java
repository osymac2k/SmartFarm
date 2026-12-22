package kr.smartfarm.service;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import kr.smartfarm.config.SmartFarmProperties;
import kr.smartfarm.domain.Records.Alarm;
import kr.smartfarm.domain.Records.AutomationRule;
import kr.smartfarm.domain.Records.ControlLogEntry;
import kr.smartfarm.domain.Records.Device;
import kr.smartfarm.domain.Records.House;
import kr.smartfarm.domain.Records.ScheduleRule;
import kr.smartfarm.domain.Records.SensorValue;
import kr.smartfarm.domain.Records.SessionUser;
import kr.smartfarm.domain.Records.Site;
import kr.smartfarm.domain.Records.WeatherForecast;
import kr.smartfarm.domain.SensorScope;
import kr.smartfarm.domain.ValueKind;
import kr.smartfarm.repository.AlarmRepository;
import kr.smartfarm.repository.AutomationRepository;
import kr.smartfarm.repository.ControlLogRepository;
import kr.smartfarm.repository.DeviceRepository;
import kr.smartfarm.repository.NoticeRepository;
import kr.smartfarm.repository.ScheduleRepository;
import kr.smartfarm.repository.SensorRepository;
import kr.smartfarm.repository.SiteRepository;
import kr.smartfarm.repository.WeatherRepository;
import kr.smartfarm.util.NumberUtil;
import kr.smartfarm.util.TimeUtil;
import kr.smartfarm.web.Views.AlarmView;
import kr.smartfarm.web.Views.AutomationView;
import kr.smartfarm.web.Views.DashboardView;
import kr.smartfarm.web.Views.DeviceView;
import kr.smartfarm.web.Views.HouseSensorsView;
import kr.smartfarm.web.Views.LogView;
import kr.smartfarm.web.Views.ScheduleView;
import kr.smartfarm.web.Views.SensorView;
import kr.smartfarm.web.Views.SensorsView;
import kr.smartfarm.web.Views.SiteView;
import kr.smartfarm.web.Views.StatusView;
import kr.smartfarm.web.Views.SummaryView;
import kr.smartfarm.web.Views.TodayView;
import kr.smartfarm.web.Views.WeatherView;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** 대시보드 조회 서비스 - 화면 1장을 구성하는 데이터를 모아준다. */
@Service
public class DashboardService {

    private static final String[] FORECAST_DAY_LABELS = {"오늘", "내일", "모레"};

    private final SiteRepository sites;
    private final SensorRepository sensors;
    private final DeviceRepository devices;
    private final AutomationRepository automations;
    private final ScheduleRepository schedules;
    private final ControlLogRepository logs;
    private final AlarmRepository alarms;
    private final NoticeRepository notices;
    private final WeatherRepository weather;
    private final JdbcTemplate jdbc;
    private final SiteClock siteClock;
    private final SmartFarmProperties properties;
    private final Clock clock;

    public DashboardService(
            SiteRepository sites,
            SensorRepository sensors,
            DeviceRepository devices,
            AutomationRepository automations,
            ScheduleRepository schedules,
            ControlLogRepository logs,
            AlarmRepository alarms,
            NoticeRepository notices,
            WeatherRepository weather,
            JdbcTemplate jdbc,
            SiteClock siteClock,
            SmartFarmProperties properties,
            Clock clock) {
        this.sites = sites;
        this.sensors = sensors;
        this.devices = devices;
        this.automations = automations;
        this.schedules = schedules;
        this.logs = logs;
        this.alarms = alarms;
        this.notices = notices;
        this.weather = weather;
        this.jdbc = jdbc;
        this.siteClock = siteClock;
        this.properties = properties;
        this.clock = clock;
    }

    // -- 변환 ---------------------------------------------------------
    public static SensorView toView(SensorValue value) {
        var sensor = value.sensor();
        String display;
        if (sensor.valueKind() == ValueKind.STATE) {
            display = value.stateText() == null ? "-" : value.stateText();
        } else if (value.value() == null) {
            display = "-";
        } else {
            display = "%." + sensor.type().decimals() + "f%s";
            display = String.format(Locale.US, display, value.value(), sensor.unit() == null ? "" : sensor.unit());
        }
        return new SensorView(
                sensor.id(),
                sensor.code(),
                sensor.name(),
                sensor.type(),
                sensor.scope(),
                sensor.unit() == null ? "" : sensor.unit(),
                value.value(),
                value.stateText(),
                display,
                sensor.type().icon(),
                sensor.houseId(),
                sensor.houseName(),
                value.measuredAt());
    }

    public static DeviceView toView(Device device) {
        return new DeviceView(
                device.id(),
                device.code(),
                device.name(),
                device.deviceType(),
                device.controlKind(),
                device.state(),
                device.state().label(),
                device.state().active(),
                device.houseId(),
                device.houseName(),
                device.quick(),
                device.updatedAt());
    }

    public static AutomationView toView(AutomationRule rule) {
        return new AutomationView(
                rule.id(),
                rule.name(),
                rule.houseId(),
                rule.houseName(),
                rule.deviceId(),
                rule.deviceName(),
                AutomationEngine.conditionText(rule),
                rule.action(),
                rule.action().label(),
                rule.enabled(),
                rule.lastFiredAt(),
                rule.conditions());
    }

    public static ScheduleView toView(ScheduleRule schedule, ZonedDateTime now) {
        String nextRunAt;
        try {
            ZonedDateTime next = ScheduleEngine.nextDueTime(schedule, now);
            nextRunAt = next == null ? null : TimeUtil.toIso(next);
        } catch (DateTimeException | NumberFormatException e) { // 잘못 저장된 일정이 있어도 목록은 보여야 지울 수 있다
            nextRunAt = null;
        }
        return new ScheduleView(
                schedule.id(),
                schedule.name(),
                schedule.houseId(),
                schedule.houseName(),
                schedule.deviceId(),
                schedule.deviceName(),
                schedule.scheduleType(),
                schedule.runTime(),
                schedule.runDate(),
                schedule.daysOfWeek(),
                schedule.durationMin(),
                ScheduleEngine.scheduleLabel(schedule),
                schedule.action(),
                schedule.action().label(),
                schedule.enabled(),
                schedule.lastRunAt(),
                nextRunAt,
                schedule.sortOrder(),
                schedule.controlKind());
    }

    public static AlarmView toView(Alarm alarm) {
        return new AlarmView(
                alarm.id(),
                alarm.sensorId(),
                alarm.sensorName(),
                alarm.level(),
                alarm.level().label(),
                alarm.value(),
                alarm.unit() == null ? "" : alarm.unit(),
                alarm.message(),
                alarm.occurredAt(),
                alarm.acknowledgedAt() != null);
    }

    public static LogView toView(ControlLogEntry entry) {
        return new LogView(
                entry.id(),
                entry.deviceId(),
                entry.deviceName(),
                entry.houseName(),
                entry.action(),
                entry.action().label(),
                entry.source(),
                entry.source().label(),
                entry.result(),
                entry.actor(),
                entry.message(),
                entry.createdAt());
    }

    // -- 개별 섹션 ----------------------------------------------------
    public SensorsView sensors() {
        long siteId = properties.getSiteId();
        List<SensorView> all = sensors
                .findLatestValues(siteId, TimeUtil.nowUtc(clock), properties.staleLimit())
                .stream()
                .map(DashboardService::toView)
                .toList();
        List<SensorView> external = all.stream()
                .filter(view -> view.scope() == SensorScope.EXTERNAL)
                .toList();

        List<HouseSensorsView> internal = new ArrayList<>();
        for (House house : sites.findHouses(siteId)) {
            internal.add(new HouseSensorsView(
                    house.id(),
                    house.name(),
                    house.crop(),
                    all.stream()
                            .filter(view -> view.houseId() != null && view.houseId() == house.id())
                            .toList()));
        }
        return new SensorsView(external, internal, all);
    }

    public WeatherView weather() {
        long siteId = properties.getSiteId();
        String today = siteClock.now().toLocalDate().toString();
        List<WeatherForecast> forecast = new ArrayList<>();
        List<WeatherForecast> rows = weather.findForecast(siteId, today, 3);
        for (int index = 0; index < rows.size(); index++) {
            String label = index < FORECAST_DAY_LABELS.length
                    ? FORECAST_DAY_LABELS[index]
                    : rows.get(index).forecastDate();
            forecast.add(rows.get(index).withDayLabel(label));
        }
        return new WeatherView(weather.findCurrent(siteId).orElse(null), forecast);
    }

    /** 금일 요약 - 외부 기온/습도 평균, 강수, 일사량 (전일 대비 추세 포함). */
    public TodayView todaySummary() {
        ZonedDateTime now = siteClock.now();
        String todayStart = TimeUtil.toIso(TimeUtil.startOfDay(now));
        String yesterdayStart = TimeUtil.toIso(TimeUtil.startOfDay(now.minusDays(1)));

        Averages today = averages(todayStart, null);
        Averages yesterday = averages(yesterdayStart, todayStart);

        return new TodayView(
                today.avgTemperature(),
                today.avgHumidity(),
                trend(today.avgTemperature(), yesterday.avgTemperature()),
                trend(today.avgHumidity(), yesterday.avgHumidity()),
                today.rainTicks() > 0 ? "강수있음" : "강수없음",
                today.solarSum() > 0 ? "%sW/m²".formatted(NumberUtil.format(today.solarSum())) : "일사량없음");
    }

    private Averages averages(String start, String end) {
        StringBuilder sql = new StringBuilder(
                """
                SELECT ROUND(AVG(CASE WHEN s.sensor_type = 'temperature' THEN r.value END), 1) AS avg_temp,
                       ROUND(AVG(CASE WHEN s.sensor_type = 'humidity'    THEN r.value END), 1) AS avg_humidity,
                       ROUND(SUM(CASE WHEN s.sensor_type = 'rain'  THEN r.value ELSE 0 END), 1) AS rain_ticks,
                       ROUND(SUM(CASE WHEN s.sensor_type = 'solar' THEN r.value ELSE 0 END), 1) AS solar_sum
                  FROM sensor_reading r
                  JOIN sensor s ON s.id = r.sensor_id
                 WHERE s.site_id = ? AND s.scope = 'external' AND r.measured_at >= ? AND r.%s
                """
                        .formatted(SensorRepository.IS_NUMBER));
        List<Object> params = new ArrayList<>(List.of(properties.getSiteId(), start));
        if (end != null) {
            sql.append(" AND r.measured_at < ?");
            params.add(end);
        }
        return jdbc.queryForObject(
                sql.toString(),
                (rs, rowNum) -> {
                    Double avgTemp = (Double) rs.getObject("avg_temp");
                    Double avgHumidity = (Double) rs.getObject("avg_humidity");
                    double rainTicks = rs.getDouble("rain_ticks");
                    double solarSum = rs.getDouble("solar_sum");
                    return new Averages(avgTemp, avgHumidity, rainTicks, solarSum);
                },
                params.toArray());
    }

    private static String trend(Double current, Double previous) {
        if (current == null || previous == null) {
            return "flat";
        }
        if (current > previous + 0.05) {
            return "up";
        }
        if (current < previous - 0.05) {
            return "down";
        }
        return "flat";
    }

    public SummaryView counts() {
        long siteId = properties.getSiteId();
        return new SummaryView(
                sites.findHouses(siteId).size(),
                sensors.countActive(siteId),
                automations.count(siteId),
                schedules.count(siteId),
                devices.count(siteId));
    }

    /** 센서 수신 지연 여부로 시스템 상태를 판단한다. 센서가 하나라도 끊기면 정상이 아니다. */
    public StatusView health() {
        long siteId = properties.getSiteId();
        Instant now = TimeUtil.nowUtc(clock);
        List<SensorValue> latest = sensors.findLatestValues(siteId, now, properties.staleLimit());
        String newest = latest.stream()
                .map(SensorValue::measuredAt)
                .filter(measuredAt -> measuredAt != null && !measuredAt.isEmpty())
                .max(Comparator.naturalOrder())
                .orElse(null);
        List<String> staleSensors = latest.stream()
                .filter(value ->
                        !value.hasValue() || !TimeUtil.isWithin(value.measuredAt(), now, properties.staleLimit()))
                .map(value -> value.sensor().name())
                .toList();

        String state = "normal";
        String label = "정상";
        if (newest == null) {
            state = "unknown";
            label = "데이터없음";
        } else if (!staleSensors.isEmpty()) {
            state = "stale";
            label = "수신지연";
        }
        return new StatusView(state, label, newest, staleSensors, "정상", alarms.countUnacknowledged(siteId));
    }

    // -- 전체 페이로드 ------------------------------------------------
    public DashboardView snapshot(SessionUser user) {
        long siteId = properties.getSiteId();
        Site site = sites.findSite(siteId)
                .orElseThrow(() -> new NotFoundException("사업장을 찾을 수 없습니다: id=" + siteId));
        ZonedDateTime now = siteClock.now();
        String todayStart = TimeUtil.toIso(TimeUtil.startOfDay(now));

        return new DashboardView(
                TimeUtil.toIso(TimeUtil.nowUtc(clock)),
                TimeUtil.toLocalIso(now),
                new SiteView(site.id(), site.code(), site.name(), site.timezone(), sites.findHouses(siteId)),
                user,
                health(),
                weather(),
                notices.findAll(siteId, 8),
                alarms.findAlarms(siteId, 20, false).stream()
                        .map(DashboardService::toView)
                        .toList(),
                devices.findAll(siteId, true).stream().map(DashboardService::toView).toList(),
                devices.findAll(siteId, false).stream().map(DashboardService::toView).toList(),
                sensors(),
                automations.findAll(siteId, false).stream()
                        .map(DashboardService::toView)
                        .toList(),
                schedules.findAll(siteId, false).stream()
                        .map(schedule -> toView(schedule, now))
                        .toList(),
                logs.findRecent(siteId, 20, todayStart, null).stream()
                        .map(DashboardService::toView)
                        .toList(),
                counts(),
                todaySummary());
    }

    private record Averages(Double avgTemperature, Double avgHumidity, double rainTicks, double solarSum) {
    }
}
