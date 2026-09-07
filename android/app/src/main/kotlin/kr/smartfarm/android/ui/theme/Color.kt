package kr.smartfarm.android.ui.theme

import androidx.compose.ui.graphics.Color

// 웹 대시보드와 동일한 팔레트
val Background = Color(0xFF0A0E14)
val Elevated = Color(0xFF10161F)
val CardSurface = Color(0xFF121924)
val CardSurfaceHigh = Color(0xFF16202C)
val Line = Color(0xFF1E2836)
val TextPrimary = Color(0xFFE6EDF5)
val TextDim = Color(0xFF8FA0B4)
val TextFaint = Color(0xFF64748B)

val Accent = Color(0xFF2FD4A7)
val AccentSoft = Color(0x242FD4A7)
val Blue = Color(0xFF4A9DF8)
val Amber = Color(0xFFF2C14E)
val Red = Color(0xFFEF5B5B)
val Green = Color(0xFF22C55E)
val Purple = Color(0xFFA78BFA)

/** 센서 유형별 강조색(웹 화면과 동일). */
fun sensorColor(sensorType: String): Color = when (sensorType) {
    "temperature" -> Blue
    "soil_temperature" -> Purple
    "humidity" -> Accent
    "soil_moisture" -> Blue
    "ec" -> Green
    else -> TextPrimary
}

/** 제어 동작별 색. */
fun actionColor(action: String): Color = when (action) {
    "open", "on" -> Accent
    "close", "off" -> Blue
    "stop" -> Amber
    else -> TextDim
}

/** 알람 등급별 색. */
fun levelColor(level: String): Color = when (level) {
    "critical" -> Red
    "info" -> Blue
    else -> Amber
}

/** 제어 주체별 색. */
fun sourceColor(source: String): Color = when (source) {
    "auto" -> Accent
    "schedule" -> Purple
    "manual" -> Blue
    else -> TextDim
}
