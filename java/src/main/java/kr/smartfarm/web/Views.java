package kr.smartfarm.web;

import java.util.List;
import kr.smartfarm.domain.AlarmLevel;
import kr.smartfarm.domain.ControlAction;
import kr.smartfarm.domain.ControlKind;
import kr.smartfarm.domain.ControlSource;
import kr.smartfarm.domain.DeviceState;
import kr.smartfarm.domain.Records.AutomationCondition;
import kr.smartfarm.domain.Records.House;
import kr.smartfarm.domain.Records.Notice;
import kr.smartfarm.domain.Records.ReadingPoint;
import kr.smartfarm.domain.Records.ReadingStats;
import kr.smartfarm.domain.Records.SessionUser;
import kr.smartfarm.domain.Records.WeatherCurrent;
import kr.smartfarm.domain.Records.WeatherForecast;
import kr.smartfarm.domain.ScheduleType;
import kr.smartfarm.domain.SensorScope;
import kr.smartfarm.domain.SensorType;
import kr.smartfarm.domain.ValueKind;

/** 화면/API 응답 DTO 모음 (JSON 은 snake_case 로 직렬화된다). */
public final class Views {

    private Views() {
    }

    public record SensorView(
            long sensorId,
            String code,
            String name,
            SensorType sensorType,
            SensorScope scope,
            String unit,
            Double value,
            String stateText,
            String display,
            String icon,
            Long houseId,
            String houseName,
            String measuredAt) {
    }

    public record HouseSensorsView(long houseId, String houseName, String crop, List<SensorView> sensors) {
    }

    public record SensorsView(List<SensorView> external, List<HouseSensorsView> internal, List<SensorView> all) {
    }

    public record DeviceView(
            long id,
            String code,
            String name,
            String deviceType,
            ControlKind controlKind,
            DeviceState state,
            String stateLabel,
            boolean active,
            long houseId,
            String houseName,
            boolean isQuick,
            String updatedAt) {
    }

    public record AutomationView(
            long id,
            String name,
            long houseId,
            String houseName,
            long deviceId,
            String deviceName,
            String conditionText,
            ControlAction action,
            String actionLabel,
            boolean enabled,
            String lastFiredAt,
            List<AutomationCondition> conditions) {
    }

    public record ScheduleView(
            long id,
            String name,
            long houseId,
            String houseName,
            long deviceId,
            String deviceName,
            ScheduleType scheduleType,
            String runTime,
            String runDate,
            String daysOfWeek,
            Integer durationMin,
            String scheduleLabel,
            ControlAction action,
            String actionLabel,
            boolean enabled,
            String lastRunAt,
            String nextRunAt,
            int sortOrder,
            ControlKind controlKind) {
    }

    public record AlarmView(
            long id,
            long sensorId,
            String sensorName,
            AlarmLevel level,
            String levelLabel,
            Double value,
            String unit,
            String message,
            String occurredAt,
            boolean acknowledged) {
    }

    public record LogView(
            long id,
            long deviceId,
            String deviceName,
            String houseName,
            ControlAction action,
            String actionLabel,
            ControlSource source,
            String sourceLabel,
            String result,
            String actor,
            String message,
            String createdAt) {
    }

    public record WeatherView(WeatherCurrent current, List<WeatherForecast> forecast) {
    }

    public record StatusView(
            String state,
            String label,
            String lastReadingAt,
            List<String> staleSensors,
            String serverLabel,
            int unacknowledgedAlarms) {
    }

    public record SummaryView(int houses, int sensors, int automations, int schedules, int devices) {
    }

    public record TodayView(
            Double avgTemperature,
            Double avgHumidity,
            String temperatureTrend,
            String humidityTrend,
            String precipitationLabel,
            String solarLabel) {
    }

    public record SiteView(long id, String code, String name, String timezone, List<House> houses) {
    }

    public record LoginView(String token, String expiresAt, String username, String displayName, String role) {
    }

    public record DashboardView(
            String serverTime,
            String localTime,
            SiteView site,
            SessionUser user,
            StatusView status,
            WeatherView weather,
            List<Notice> notices,
            List<AlarmView> alarms,
            List<DeviceView> quickControls,
            List<DeviceView> devices,
            SensorsView sensors,
            List<AutomationView> automations,
            List<ScheduleView> schedules,
            List<LogView> logs,
            SummaryView summary,
            TodayView today) {
    }

    public record SensorMetaView(
            long id,
            String code,
            String name,
            SensorType sensorType,
            SensorScope scope,
            String unit,
            ValueKind valueKind,
            String houseName,
            String icon) {
    }

    public record ReadingsView(
            SensorMetaView sensor, String range, String start, ReadingStats stats, List<ReadingPoint> points) {
    }
}
