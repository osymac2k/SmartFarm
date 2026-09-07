package kr.smartfarm.core.format

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 화면 표기 포맷.
 *
 * 서버는 UTC ISO-8601 로 응답하고, 표시할 때 사업장 표준시로 바꾼다.
 */
object Formats {

    val DEFAULT_ZONE: ZoneId = ZoneId.of("Asia/Seoul")

    private val CLOCK = DateTimeFormatter.ofPattern("yyyy. MM. dd. (E) HH:mm:ss", Locale.KOREAN)
    private val SHORT = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.KOREAN)
    private val HOUR_MINUTE = DateTimeFormatter.ofPattern("HH:mm", Locale.KOREAN)
    private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.KOREAN)

    fun zoneOf(timezone: String?): ZoneId =
        runCatching { ZoneId.of(timezone) }.getOrDefault(DEFAULT_ZONE)

    fun parse(iso: String?): ZonedDateTime? {
        if (iso.isNullOrBlank()) return null
        return runCatching { Instant.parse(iso.trim()).atZone(DEFAULT_ZONE) }
            .recoverCatching { ZonedDateTime.parse(iso.trim()) }
            .recoverCatching { LocalDate.parse(iso.trim()).atStartOfDay(DEFAULT_ZONE) }
            .getOrNull()
    }

    /** 예) 2026. 09. 06. (일) 17:12:50 */
    fun clock(iso: String?, zone: ZoneId = DEFAULT_ZONE): String = format(iso, zone, CLOCK)

    /** 예) 09-06 16:25 */
    fun shortStamp(iso: String?, zone: ZoneId = DEFAULT_ZONE): String = format(iso, zone, SHORT)

    /** 예) 17:12 */
    fun hourMinute(iso: String?, zone: ZoneId = DEFAULT_ZONE): String = format(iso, zone, HOUR_MINUTE)

    /** 예) 2026-08-04 */
    fun date(iso: String?, zone: ZoneId = DEFAULT_ZONE): String = format(iso, zone, DATE)

    private fun format(iso: String?, zone: ZoneId, formatter: DateTimeFormatter): String =
        parse(iso)?.withZoneSameInstant(zone)?.format(formatter) ?: "-"

    /** 금일 요약의 전일 대비 추세 기호. */
    fun trendSymbol(trend: String?): String = when (trend) {
        "up" -> "↑"
        "down" -> "↓"
        else -> ""
    }

    /** 센서 값 표기. 서버가 display 를 주면 그대로 쓰고, 없으면 단위를 붙여 만든다. */
    fun sensorValue(display: String?, value: Double?, unit: String?, decimals: Int = 1): String {
        if (!display.isNullOrBlank() && display != "-") return display
        if (value == null) return "-"
        return String.format(Locale.US, "%.${decimals}f%s", value, unit.orEmpty())
    }

    /** 열림/켜짐 계열 상태인지. 빠른 제어 카드 강조에 사용한다. */
    fun isActiveState(state: String?): Boolean = state == "open" || state == "on"

    /** 자동/일정 제어 목록의 동작 색 구분용 키. */
    fun actionKind(action: String?): String = when (action) {
        "open", "on" -> "open"
        "close", "off" -> "close"
        "stop" -> "stop"
        else -> "none"
    }
}
