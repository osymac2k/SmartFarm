package kr.smartfarm.domain;

import java.util.List;

/** 도메인 레코드 모음 (DB 행을 그대로 표현한다). */
public final class Records {

    private Records() {
    }

    public record Site(long id, String code, String name, String timezone, Double latitude, Double longitude) {
    }

    public record House(long id, long siteId, String name, String crop, int sortOrder) {
    }

    public record AppUser(long id, String username, String displayName, String passwordHash, String role) {
    }

    public record Sensor(
            long id,
            long siteId,
            Long houseId,
            String code,
            String name,
            SensorType type,
            SensorScope scope,
            String unit,
            ValueKind valueKind,
            Double minValue,
            Double maxValue,
            int sortOrder,
            String houseName) {
    }

    /** 센서 + 최신 계측값. */
    public record SensorValue(Sensor sensor, Double value, String stateText, String measuredAt) {

        public boolean hasValue() {
            return value != null;
        }
    }

    public record ReadingPoint(String measuredAt, Double value, Double minValue, Double maxValue, Integer samples) {
    }

    public record ReadingStats(int samples, Double avgValue, Double minValue, Double maxValue) {
    }

    public record Device(
            long id,
            long houseId,
            String code,
            String name,
            String deviceType,
            ControlKind controlKind,
            DeviceState state,
            int level,
            boolean quick,
            int sortOrder,
            boolean active,
            String updatedAt,
            String houseName) {
    }

    public record AutomationCondition(
            long id,
            long ruleId,
            long sensorId,
            Operator operator,
            Double valueNum,
            String valueText,
            int seq,
            String sensorName,
            String unit,
            ValueKind valueKind) {
    }

    public record AutomationRule(
            long id,
            long houseId,
            long deviceId,
            String name,
            ControlAction action,
            LogicOp logicOp,
            int cooldownSec,
            boolean enabled,
            String lastFiredAt,
            int sortOrder,
            String houseName,
            String deviceName,
            ControlKind controlKind,
            DeviceState deviceState,
            List<AutomationCondition> conditions) {

        public AutomationRule withConditions(List<AutomationCondition> newConditions) {
            return new AutomationRule(
                    id, houseId, deviceId, name, action, logicOp, cooldownSec, enabled, lastFiredAt,
                    sortOrder, houseName, deviceName, controlKind, deviceState, newConditions);
        }
    }

    public record ScheduleRule(
            long id,
            long houseId,
            long deviceId,
            String name,
            ControlAction action,
            ScheduleType scheduleType,
            String runTime,
            String runDate,
            String daysOfWeek,
            Integer durationMin,
            boolean enabled,
            String lastRunAt,
            int sortOrder,
            String houseName,
            String deviceName,
            ControlKind controlKind) {
    }

    public record ControlLogEntry(
            long id,
            long deviceId,
            String deviceName,
            String houseName,
            ControlAction action,
            ControlSource source,
            Long ruleId,
            String actor,
            String prevState,
            String nextState,
            String result,
            String message,
            String createdAt) {
    }

    public record AlarmThreshold(
            long id,
            long sensorId,
            AlarmLevel level,
            Operator operator,
            double valueNum,
            String message,
            boolean enabled,
            String sensorName,
            String unit,
            Long houseId) {
    }

    public record Alarm(
            long id,
            long sensorId,
            String sensorName,
            AlarmLevel level,
            Double value,
            String unit,
            String message,
            String occurredAt,
            String acknowledgedAt,
            String houseName) {
    }

    public record Notice(long id, String category, String title, String body, String publishedAt, boolean isPinned) {
    }

    public record WeatherCurrent(
            String observedAt,
            Double temperature,
            Double humidity,
            String condition,
            String precipitation,
            Double windSpeed,
            String windDir) {
    }

    public record WeatherForecast(String forecastDate, String condition, Double tempMin, Double tempMax, String dayLabel) {

        public WeatherForecast withDayLabel(String label) {
            return new WeatherForecast(forecastDate, condition, tempMin, tempMax, label);
        }
    }
}
