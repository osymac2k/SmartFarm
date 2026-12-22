package kr.smartfarm.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 스마트팜 관제 서버(Python/Java 구현 공통) REST 응답 모델.
 *
 * 서버는 snake_case 로 응답하므로 [SerialName] 으로 매핑한다.
 */
@Serializable
data class DashboardDto(
    @SerialName("server_time") val serverTime: String? = null,
    @SerialName("local_time") val localTime: String? = null,
    val site: SiteDto? = null,
    val user: UserDto? = null,
    val status: StatusDto = StatusDto(),
    val weather: WeatherDto = WeatherDto(),
    val notices: List<NoticeDto> = emptyList(),
    val alarms: List<AlarmDto> = emptyList(),
    @SerialName("quick_controls") val quickControls: List<DeviceDto> = emptyList(),
    val devices: List<DeviceDto> = emptyList(),
    val sensors: SensorsDto = SensorsDto(),
    val automations: List<AutomationDto> = emptyList(),
    val schedules: List<ScheduleDto> = emptyList(),
    val logs: List<LogDto> = emptyList(),
    val summary: SummaryDto = SummaryDto(),
    val today: TodayDto = TodayDto(),
)

@Serializable
data class SiteDto(
    val id: Long = 0,
    val code: String = "",
    val name: String = "",
    val timezone: String = "Asia/Seoul",
    val houses: List<HouseDto> = emptyList(),
)

@Serializable
data class HouseDto(
    val id: Long = 0,
    val name: String = "",
    val crop: String? = null,
)

@Serializable
data class UserDto(
    val username: String = "",
    @SerialName("display_name") val displayName: String = "",
    val role: String? = null,
)

@Serializable
data class StatusDto(
    val state: String = "unknown",
    val label: String = "-",
    @SerialName("last_reading_at") val lastReadingAt: String? = null,
    @SerialName("server_label") val serverLabel: String = "-",
    @SerialName("stale_sensors") val staleSensors: List<String> = emptyList(),
    @SerialName("unacknowledged_alarms") val unacknowledgedAlarms: Int = 0,
)

@Serializable
data class HealthDto(
    val ok: Boolean = false,
    @SerialName("server_time") val serverTime: String? = null,
    val state: String = "unknown",
    val label: String = "-",
    @SerialName("last_reading_at") val lastReadingAt: String? = null,
    @SerialName("server_label") val serverLabel: String = "-",
    @SerialName("stale_sensors") val staleSensors: List<String> = emptyList(),
    @SerialName("unacknowledged_alarms") val unacknowledgedAlarms: Int = 0,
)

@Serializable
data class WeatherDto(
    val current: WeatherCurrentDto? = null,
    val forecast: List<ForecastDto> = emptyList(),
)

@Serializable
data class WeatherCurrentDto(
    @SerialName("observed_at") val observedAt: String? = null,
    val temperature: Double? = null,
    val humidity: Double? = null,
    val condition: String? = null,
    val precipitation: String? = null,
    @SerialName("wind_speed") val windSpeed: Double? = null,
    @SerialName("wind_dir") val windDir: String? = null,
)

@Serializable
data class ForecastDto(
    @SerialName("forecast_date") val forecastDate: String = "",
    val condition: String? = null,
    @SerialName("temp_min") val tempMin: Double? = null,
    @SerialName("temp_max") val tempMax: Double? = null,
    @SerialName("day_label") val dayLabel: String? = null,
)

@Serializable
data class NoticeDto(
    val id: Long = 0,
    val category: String = "공지",
    val title: String = "",
    val body: String? = null,
    @SerialName("published_at") val publishedAt: String? = null,
)

@Serializable
data class AlarmDto(
    val id: Long = 0,
    @SerialName("sensor_id") val sensorId: Long = 0,
    @SerialName("sensor_name") val sensorName: String = "",
    val level: String = "warning",
    @SerialName("level_label") val levelLabel: String = "알림",
    val value: Double? = null,
    val unit: String = "",
    val message: String = "",
    @SerialName("occurred_at") val occurredAt: String? = null,
    val acknowledged: Boolean = false,
)

@Serializable
data class DeviceDto(
    val id: Long = 0,
    val code: String = "",
    val name: String = "",
    @SerialName("device_type") val deviceType: String = "switch",
    @SerialName("control_kind") val controlKind: String = "onoff",
    val state: String = "unknown",
    @SerialName("state_label") val stateLabel: String = "-",
    val active: Boolean = false,
    @SerialName("house_id") val houseId: Long = 0,
    @SerialName("house_name") val houseName: String = "",
    @SerialName("is_quick") val isQuick: Boolean = false,
    @SerialName("updated_at") val updatedAt: String? = null,
) {
    /** 결과를 안내할 때 쓰는 이름. 동이 다르면 장비 이름이 같을 수 있다. */
    val fullName: String get() = "$houseName $name"

    /**
     * 화면에 보이는 상태의 반대로 바꾸는 동작.
     *
     * 서버의 현재 상태를 뒤집는 요청과 달리, 그사이 상태가 바뀌었거나 같은 요청이 두 번 전달돼도 결과가 같다.
     */
    val oppositeAction: String
        get() = if (controlKind == "openclose") {
            if (active) "close" else "open"
        } else {
            if (active) "off" else "on"
        }
}

@Serializable
data class SensorsDto(
    val external: List<SensorDto> = emptyList(),
    val internal: List<HouseSensorsDto> = emptyList(),
    val all: List<SensorDto> = emptyList(),
)

@Serializable
data class HouseSensorsDto(
    @SerialName("house_id") val houseId: Long = 0,
    @SerialName("house_name") val houseName: String = "",
    val crop: String? = null,
    val sensors: List<SensorDto> = emptyList(),
)

@Serializable
data class SensorDto(
    @SerialName("sensor_id") val sensorId: Long = 0,
    val code: String = "",
    val name: String = "",
    @SerialName("sensor_type") val sensorType: String = "",
    val scope: String = "internal",
    val unit: String = "",
    val value: Double? = null,
    @SerialName("state_text") val stateText: String? = null,
    val display: String = "-",
    val icon: String = "gauge",
    @SerialName("house_id") val houseId: Long? = null,
    @SerialName("house_name") val houseName: String? = null,
    @SerialName("measured_at") val measuredAt: String? = null,
)

@Serializable
data class AutomationDto(
    val id: Long = 0,
    val name: String = "",
    @SerialName("house_name") val houseName: String = "",
    @SerialName("device_name") val deviceName: String = "",
    @SerialName("condition_text") val conditionText: String = "",
    val action: String = "",
    @SerialName("action_label") val actionLabel: String = "",
    val enabled: Boolean = false,
    @SerialName("last_fired_at") val lastFiredAt: String? = null,
) {
    /** 결과를 안내할 때 쓰는 이름. 규칙 이름은 장비 이름과 같거나 서로 같은 경우가 많다. */
    val fullName: String get() = "${fullNameOf(houseName, deviceName, name)} 자동 제어($conditionText)"
}

@Serializable
data class ScheduleDto(
    val id: Long = 0,
    val name: String = "",
    @SerialName("house_name") val houseName: String = "",
    @SerialName("device_name") val deviceName: String = "",
    @SerialName("schedule_label") val scheduleLabel: String = "",
    @SerialName("schedule_type") val scheduleType: String = "daily",
    @SerialName("run_time") val runTime: String = "",
    val action: String = "",
    @SerialName("action_label") val actionLabel: String = "",
    val enabled: Boolean = false,
    @SerialName("next_run_at") val nextRunAt: String? = null,
) {
    /** 결과를 안내할 때 쓰는 이름. 일정 이름은 장비 이름과 같거나 서로 같은 경우가 많다. */
    val fullName: String get() = "${fullNameOf(houseName, deviceName, name)} 일정 제어($scheduleLabel)"
}

private fun fullNameOf(houseName: String, deviceName: String, name: String): String =
    listOf(houseName, deviceName, name).filter { it.isNotEmpty() }.distinct().joinToString(" ")

@Serializable
data class LogDto(
    val id: Long = 0,
    @SerialName("device_name") val deviceName: String = "",
    @SerialName("house_name") val houseName: String = "",
    val action: String = "",
    @SerialName("action_label") val actionLabel: String = "",
    val source: String = "system",
    @SerialName("source_label") val sourceLabel: String = "",
    val result: String = "success",
    val actor: String? = null,
    val message: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
)

@Serializable
data class SummaryDto(
    val houses: Int = 0,
    val sensors: Int = 0,
    val automations: Int = 0,
    val schedules: Int = 0,
    val devices: Int = 0,
)

@Serializable
data class TodayDto(
    @SerialName("avg_temperature") val avgTemperature: Double? = null,
    @SerialName("avg_humidity") val avgHumidity: Double? = null,
    @SerialName("temperature_trend") val temperatureTrend: String = "flat",
    @SerialName("humidity_trend") val humidityTrend: String = "flat",
    @SerialName("precipitation_label") val precipitationLabel: String = "-",
    @SerialName("solar_label") val solarLabel: String = "-",
)

@Serializable
data class ReadingsDto(
    val sensor: SensorMetaDto = SensorMetaDto(),
    val range: String = "24h",
    val start: String? = null,
    val stats: StatsDto = StatsDto(),
    val points: List<PointDto> = emptyList(),
)

@Serializable
data class SensorMetaDto(
    val id: Long = 0,
    val code: String = "",
    val name: String = "",
    @SerialName("sensor_type") val sensorType: String = "",
    val scope: String = "internal",
    val unit: String = "",
    @SerialName("value_kind") val valueKind: String = "numeric",
    @SerialName("house_name") val houseName: String? = null,
    val icon: String = "gauge",
)

@Serializable
data class StatsDto(
    val samples: Int = 0,
    @SerialName("avg_value") val avgValue: Double? = null,
    @SerialName("min_value") val minValue: Double? = null,
    @SerialName("max_value") val maxValue: Double? = null,
)

@Serializable
data class PointDto(
    @SerialName("measured_at") val measuredAt: String = "",
    val value: Double? = null,
)

@Serializable
data class ControlResultDto(
    @SerialName("device_id") val deviceId: Long = 0,
    @SerialName("device_name") val deviceName: String = "",
    val action: String = "",
    @SerialName("action_label") val actionLabel: String = "",
    @SerialName("prev_state") val prevState: String = "",
    @SerialName("prev_state_label") val prevStateLabel: String = "",
    @SerialName("next_state") val nextState: String = "",
    @SerialName("next_state_label") val nextStateLabel: String = "",
    val changed: Boolean = false,
    val result: String = "success",
    val message: String = "",
)

@Serializable
data class ControlRequest(
    val action: String,
    val force: Boolean = false,
)

@Serializable
data class LoginRequest(val username: String, val password: String)

@Serializable
data class LoginDto(
    val token: String = "",
    @SerialName("expires_at") val expiresAt: String? = null,
    val username: String = "",
    @SerialName("display_name") val displayName: String = "",
    val role: String? = null,
)

@Serializable
data class EnabledRequest(val enabled: Boolean)

@Serializable
data class EnabledResponse(val id: Long = 0, val enabled: Boolean = false)

@Serializable
data class AlarmsDto(
    val items: List<AlarmDto> = emptyList(),
    val unacknowledged: Int = 0,
)

@Serializable
data class LogsDto(val items: List<LogDto> = emptyList())

@Serializable
data class AcknowledgeAllDto(val acknowledged: Int = 0)

@Serializable
data class EngineTickDto(
    @SerialName("tick_at") val tickAt: String? = null,
    val readings: Int = 0,
    val alarms: List<RaisedAlarmDto> = emptyList(),
    val automation: List<FiredRuleDto> = emptyList(),
    val schedule: List<ExecutedScheduleDto> = emptyList(),
)

@Serializable
data class RaisedAlarmDto(
    @SerialName("sensor_name") val sensorName: String = "",
    @SerialName("level_label") val levelLabel: String = "",
    val message: String = "",
)

@Serializable
data class FiredRuleDto(
    @SerialName("rule_name") val ruleName: String? = null,
    @SerialName("device_name") val deviceName: String? = null,
    @SerialName("action_label") val actionLabel: String? = null,
    /** 실행하지 못한 이유. 실행했으면 null. */
    val error: String? = null,
)

@Serializable
data class ExecutedScheduleDto(
    @SerialName("schedule_name") val scheduleName: String? = null,
    @SerialName("device_name") val deviceName: String? = null,
    @SerialName("action_label") val actionLabel: String? = null,
    /** 실행하지 못한 이유. 실행했으면 null. */
    val error: String? = null,
)

@Serializable
data class ErrorDto(val detail: String? = null)
