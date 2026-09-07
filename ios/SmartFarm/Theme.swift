import SwiftUI

#if canImport(SmartFarmKit)
import SmartFarmKit
#endif

/// 웹 대시보드와 동일한 다크 팔레트.
extension Color {
    static let farmBackground = Color(red: 0.039, green: 0.055, blue: 0.078)   // #0A0E14
    static let farmElevated = Color(red: 0.063, green: 0.086, blue: 0.122)     // #10161F
    static let farmCard = Color(red: 0.071, green: 0.098, blue: 0.141)         // #121924
    static let farmLine = Color(red: 0.118, green: 0.157, blue: 0.212)         // #1E2836
    static let farmText = Color(red: 0.902, green: 0.929, blue: 0.961)         // #E6EDF5
    static let farmTextDim = Color(red: 0.561, green: 0.627, blue: 0.706)      // #8FA0B4
    static let farmTextFaint = Color(red: 0.392, green: 0.455, blue: 0.545)    // #64748B

    static let farmAccent = Color(red: 0.184, green: 0.831, blue: 0.655)       // #2FD4A7
    static let farmBlue = Color(red: 0.290, green: 0.616, blue: 0.973)         // #4A9DF8
    static let farmAmber = Color(red: 0.949, green: 0.757, blue: 0.306)        // #F2C14E
    static let farmRed = Color(red: 0.937, green: 0.357, blue: 0.357)          // #EF5B5B
    static let farmGreen = Color(red: 0.133, green: 0.773, blue: 0.369)        // #22C55E
    static let farmPurple = Color(red: 0.655, green: 0.545, blue: 0.980)       // #A78BFA

    /// 센서 유형별 강조색.
    static func sensor(_ sensorType: String) -> Color {
        switch sensorType {
        case "temperature": return .farmBlue
        case "soil_temperature": return .farmPurple
        case "humidity": return .farmAccent
        case "soil_moisture": return .farmBlue
        case "ec": return .farmGreen
        default: return .farmText
        }
    }

    /// 제어 동작별 색.
    static func action(_ action: String) -> Color {
        switch Formats.actionKind(action) {
        case "open": return .farmAccent
        case "close": return .farmBlue
        case "stop": return .farmAmber
        default: return .farmTextDim
        }
    }

    /// 알람 등급별 색.
    static func alarmLevel(_ level: String) -> Color {
        switch level {
        case "critical": return .farmRed
        case "info": return .farmBlue
        default: return .farmAmber
        }
    }

    /// 제어 주체별 색.
    static func source(_ source: String) -> Color {
        switch source {
        case "auto": return .farmAccent
        case "schedule": return .farmPurple
        case "manual": return .farmBlue
        default: return .farmTextDim
        }
    }

    /// 시스템 상태별 색.
    static func systemState(_ state: String) -> Color {
        switch state {
        case "normal": return .farmAccent
        case "stale": return .farmAmber
        default: return .farmRed
        }
    }
}

/// SF Symbols 이름 매핑.
enum Symbols {

    static func sensor(_ sensorType: String) -> String {
        switch sensorType {
        case "temperature", "soil_temperature": return "thermometer"
        case "humidity", "soil_moisture": return "drop.fill"
        case "rain": return "cloud.rain.fill"
        case "ec", "ph": return "bolt.fill"
        case "co2", "wind_speed": return "wind"
        case "wind_direction": return "location.north.fill"
        case "solar": return "sun.max.fill"
        default: return "gauge"
        }
    }

    static func device(_ deviceType: String) -> String {
        switch deviceType {
        case "light": return "lightbulb.fill"
        case "fan": return "fanblades.fill"
        case "alarm": return "bell.fill"
        case "pc": return "desktopcomputer"
        default: return "power"
        }
    }

    static func weather(_ condition: String?) -> String {
        switch condition {
        case "비", "눈": return "cloud.rain.fill"
        case "흐림", "구름많음": return "cloud.fill"
        default: return "sun.max.fill"
        }
    }
}
